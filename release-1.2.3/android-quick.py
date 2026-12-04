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
            visible = [part.strip() for key in ("text", "content-desc")
                       for part in n.get(key, "").splitlines()]
            if any(label in visible for label in labels): return n
        if scroll: adb("shell","input","swipe","530","1810","530","640","260")
        time.sleep(.45)
    raise RuntimeError(f"Missing {labels}. Visible labels: {[n.get('text') or n.get('content-desc') for n in last if n.get('text') or n.get('content-desc')][:35]}")
def tap(n):
    x1,y1,x2,y2 = map(int,re.findall(r"\d+",n["bounds"]))
    adb("shell","input","tap",str((x1+x2)//2),str((y1+y2)//2))

def vpn_tab():
    # Target the workspace footer, even when the settings panel has keyboard focus.
    for _ in range(8):
        rows = [n for n in nodes() if n.get("package") == pkg]
        def exact(node, label):
            return any(label == part.strip() for key in ("text","content-desc")
                       for part in node.get(key,"").splitlines())
        def mid_y(node):
            left, top, right, bottom = map(int, re.findall(r"\d+",node["bounds"]))
            return (top+bottom)//2
        network = next((n for n in reversed(rows) if exact(n,"Сеть")), None)
        if network:
            tab = next((n for n in rows if exact(n,"Подключение") and abs(mid_y(n)-mid_y(network)) < 45), None)
            if tab:
                tap(tab)
                return
        time.sleep(.5)
    raise RuntimeError("The installed footer did not expose its VPN tab.")
def screen(name):
    data = subprocess.check_output(["adb","exec-out","screencap","-p"],timeout=12)
    assert data.startswith(b"\x89PNG")
    (out/(name+".png")).write_bytes(data)
def start():
    adb("shell","am","start","-W","-f","0x10008000","-n",pkg+"/app.lernet.MainActivity")
def stop(): adb("shell","am","force-stop",pkg,check=False)

def notification_action():
    # Android can defer a new foreground service notification. Only operate on the
    # LerNET card in the shade, where Android System may have several other cards.
    deadline = time.monotonic() + 55
    expanded_at = 0.
    refreshed_at = 0.
    labels = []
    while time.monotonic() < deadline:
        rows = nodes()
        def titles(n):
            return [n.get(k, "").strip().casefold() for k in ("text", "content-desc")]
        labels = [s for row in rows for s in titles(row) if s]
        action = next((row for row in rows if "статус и конфиги" in titles(row)), None)
        if action:
            return action
        title = next((row for row in rows if any(s.startswith("lernet ·") for s in titles(row))), None)
        if not title:
            title = next((row for row in rows if "lernet" in titles(row)), None)
        now = time.monotonic()
        if title and now-expanded_at > 5:
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", title["bounds"]))
            near = []
            for row in rows:
                marker = (row.get("resource-id", "") + " " + row.get("content-desc", "")).casefold()
                if not any(k in marker for k in ("expand", "разверн")):
                    continue
                a, b, c, d = map(int, re.findall(r"\d+", row["bounds"]))
                distance = abs((b+d-y1-y2)/2)
                if c > x1 and d > b and distance < 190:
                    near.append((distance, row))
            if near:
                tap(min(near, key=lambda candidate: candidate[0])[1])
            else:
                # Expand this specific collapsed card with Android's one-finger drag.
                x, y = (x1+x2)//2, (y1+y2)//2
                adb("shell","input","swipe",str(x),str(y),str(x),str(y+285),"450")
            expanded_at = now
        elif not title and now-refreshed_at > 10:
            adb("shell","cmd","statusbar","collapse")
            time.sleep(.45)
            adb("shell","cmd","statusbar","expand-notifications")
            refreshed_at = now
        time.sleep(.8)
    screen("android-system-notification-unavailable")
    print("Visible notification shade labels:", labels, flush=True)
    raise RuntimeError("The Android notification shade did not expose LerNET's configuration action.")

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
    tap(find(["Программы через VPN"],pkg,scroll=True,tries=11))
    find(["Показать системные"],pkg)
    screen("android-installed-app-selection")
    adb("shell","input","keyevent","KEYCODE_BACK")
    tap(find(["Системная интеграция"],pkg,scroll=True,tries=11))
    toggle=find(["Поверх экрана: beta"],pkg,scroll=True,tries=11)
    tap(toggle)
    vpn_tab()
    tap(find(["Подключить","Включить VPN"],pkg,tries=6))
    time.sleep(.5)
    for row in nodes():
        if row.get("package") in ("com.android.vpndialogs","com.android.permissioncontroller") and row.get("text") in ("OK","ОК","Разрешить","Allow"):
            tap(row)
    adb("shell","input","keyevent","KEYCODE_HOME")
    adb("shell","cmd","statusbar","expand-notifications")
    change = notification_action()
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
            find(["Конфиги VPN"],pkg)
            find(["Конфиг или папка"],pkg)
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
except Exception:
    screen("android-system-check-failure")
    (out / "android-system-check-window.txt").write_text(
        "\n".join(f"{n.get('package')} {n.get('bounds')} {n.get('text')} {n.get('content-desc')}" for n in nodes()))
    raise
finally:
    stop()
