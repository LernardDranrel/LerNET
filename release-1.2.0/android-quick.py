"""Exercise the Android system surfaces on the disposable guest and save actual screen images."""
import os
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

pkg = "app.lernet"
out = Path(os.environ["RUNNER_TEMP"])/"installed-screens"
out.mkdir(exist_ok=True)
def adb(*args, check=True):
    p = subprocess.run(["adb",*args],capture_output=True,timeout=22,check=check)
    return p.stdout.decode(errors="replace")
def nodes():
    adb("shell","uiautomator","dump","/sdcard/lernet-quick.xml",check=False)
    try: return [n.attrib for n in ET.fromstring(adb("exec-out","cat","/sdcard/lernet-quick.xml")).iter("node")]
    except ET.ParseError: return []
def find(labels, package=None, scroll=False, tries=5):
    last=[]
    for i in range(tries):
        last=[n for n in nodes() if not package or n.get("package")==package]
        for n in last:
            if any(label in (n.get("text"), n.get("content-desc")) for label in labels): return n
        if scroll: adb("shell","input","swipe","530","1810","530","640","260")
        time.sleep(.45)
    raise RuntimeError(f"Missing {labels}. Visible labels: {[n.get('text') or n.get('content-desc') for n in last if n.get('text') or n.get('content-desc')][:35]}")
def tap(n):
    x1,y1,x2,y2 = map(int,re.findall(r"\d+",n["bounds"]))
    adb("shell","input","tap",str((x1+x2)//2),str((y1+y2)//2))
def screen(name):
    data = subprocess.check_output(["adb","exec-out","screencap","-p"],timeout=12)
    assert data.startswith(b"\x89PNG")
    (out/(name+".png")).write_bytes(data)
def start():
    adb("shell","am","start","-W","-f","0x10008000","-n",pkg+"/app.lernet.MainActivity")
def stop(): adb("shell","am","force-stop",pkg,check=False)

def edge_point():
    # UI Automator usually dumps the focused launcher only. Inspect visible application
    # overlays from WindowManager, then tap their measured bounds like a user would.
    windows = adb("shell", "dumpsys", "window", "windows")
    for window in re.split(r"(?m)(?=^\s*Window #\d+ Window\{)", windows):
        if not re.search(r"ty=(?:APPLICATION_OVERLAY|2038)\b", window):
            continue
        if not re.search(r"\bpackage=app\.lernet\b", window) or "mHasSurface=true" not in window:
            continue
        frame = re.search(r"\b(?:frame|mFrame)=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", window)
        if frame:
            x1, y1, x2, y2 = map(int, frame.groups())
            if 0 <= x1 < x2 <= 250 and 35 <= y2-y1 <= 300:
                return (x1+x2)//2, (y1+y2)//2
    return None

try:
    adb("shell","pm","grant",pkg,"android.permission.POST_NOTIFICATIONS",check=False)
    adb("shell","cmd","appops","set",pkg,"SYSTEM_ALERT_WINDOW","allow")
    adb("shell","cmd","appops","set",pkg,"ACTIVATE_VPN","allow",check=False)
    start()
    tap(find(["Настройки"],pkg))
    toggle=find(["Поверх экрана: beta"],pkg,scroll=True,tries=11)
    tap(toggle)
    adb("shell","input","keyevent","KEYCODE_BACK")
    tap(find(["Подключить","Включить VPN","Нажмите, чтобы подключить"],pkg,tries=6))
    time.sleep(.5)
    for row in nodes():
        if row.get("package") in ("com.android.vpndialogs","com.android.permissioncontroller") and row.get("text") in ("OK","ОК","Разрешить","Allow"):
            tap(row)
    adb("shell","input","keyevent","KEYCODE_HOME")
    adb("shell","cmd","statusbar","expand-notifications")
    for i in range(4):
        try:
            change=find(["Сменить конфиг"],tries=1)
            break
        except RuntimeError:
            expand=next((x for x in nodes() if "expand" in x.get("resource-id","").lower() and x.get("clickable")=="true"),None)
            if expand: tap(expand)
            time.sleep(.5)
    else: raise RuntimeError("System UI did not expose the configuration action")
    screen("android-system-notification")
    tap(change)
    find(["Конфиг или папка"],pkg,tries=6)
    screen("android-system-quick-panel")
    print("System notification opened the installed quick configuration picker.",flush=True)
    adb("shell","input","keyevent","KEYCODE_HOME")
    adb("shell", "cmd", "statusbar", "collapse")
    for i in range(65):
        point = edge_point()
        if point:
            screen("android-system-edge")
            print(f"Android reports a visible LerNET overlay at {point}.", flush=True)
            adb("shell", "input", "tap", str(point[0]), str(point[1]))
            find(["Сменить конфиг"],pkg)
            screen("android-system-edge-status")
            print("Connection loss displayed the edge marker; tapping it opened the installed status panel.",flush=True)
            break
        time.sleep(.65)
    else:
        screen("android-edge-search")
        # A shell only has access to this disposable guest and its single test profile.
        windows = adb("shell", "dumpsys", "window", "windows")
        for line in windows.splitlines():
            if any(k in line for k in ("Window #", "APPLICATION_OVERLAY", "appop=SYSTEM_ALERT_WINDOW", "Frames:", "frame=", "mFrame=", "mCurrentFocus", "mHasSurface=")):
                print(line.strip())
        raise RuntimeError("The Android window manager did not report a visible LerNET edge marker.")
finally:
    stop()
