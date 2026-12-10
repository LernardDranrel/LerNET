"""Observe both releases on the ARM translation layer of the Google x86 emulator."""
from pathlib import Path
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

def adb(*args):
    return subprocess.check_output(["adb",*args],timeout=18).decode(errors="replace")

def observe():
    assert "x86_64" in adb("shell","getprop","ro.product.cpu.abi")
    p="app.lernet"
    adb("shell","input","keyevent","KEYCODE_WAKEUP")
    adb("shell","wm","dismiss-keyguard")
    adb("shell","am","force-stop",p)
    adb("logcat","-b","crash","-c")
    adb("shell","am","start","-W","-n",p+"/app.lernet.MainActivity")
    end=time.monotonic()+40
    while time.monotonic()<end:
        crash=adb("logcat","-b","crash","-d")
        if re.search(r"Fatal signal 4 \(SIGILL\).*?\(app\.lernet\)",crash):
            return "SIGILL"
        try:
            adb("shell","uiautomator","dump","/sdcard/lernet-abi.xml")
            rows=ET.fromstring(adb("exec-out","cat","/sdcard/lernet-abi.xml")).iter("node")
            if any(r.get("package")==p and "Первый конфиг" in (r.get("text"),r.get("content-desc")) for r in rows):
                return "opened"
        except (ET.ParseError,subprocess.SubprocessError):pass
        time.sleep(.5)
    raise RuntimeError("The Android translation host provided neither an app window nor a crash report")

case=sys.argv[1]
result=observe()
path=Path(os.environ["RUNNER_TEMP"])/"translation-baseline.txt"
if case=="1.5.0":path.write_text(result)
else:assert result=="opened" or path.read_text()==result, "The new APK regressed on the translation host"
print("Google x86_64 ARM translation:", case, result, flush=True)
