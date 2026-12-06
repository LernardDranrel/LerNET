"""Import a harmless local fixture via the installed release's UI or confirm it is still selected."""
import re
import subprocess
import sys
import time
from xml.etree import ElementTree

NAME = "LerNetUpgradeCheck"
def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=20).decode(errors="replace")

def find(select, description, scroll=False):
    last = []
    for attempt in range(12):
        adb("shell","uiautomator","dump","/sdcard/lernet-ui.xml")
        tree = ElementTree.fromstring(adb("exec-out","cat","/sdcard/lernet-ui.xml"))
        nodes = [row.attrib for row in tree.iter("node") if row.get("package") == sys.argv[2]]
        last = [row.get("text") or row.get("content-desc") for row in nodes]
        if any(label and label.startswith("Доступен LerNET ") for label in last):
            later = named("Позже")(nodes)
            if later:
                print("Deferred the previous client's public update offer to seed its profile.")
                tap(later)
                continue
        if sys.argv[1] == "check" and "Прошлый сеанс LerNET оборвался" in last:
            close = named("Закрыть")(nodes)
            if close:
                print("Acknowledged the interrupted-session dialog after the deliberate force-stop.")
                tap(close)
                continue
        match = select(nodes)
        if match:
            return match
        if scroll and attempt % 2 == 1:
            adb("shell","input","swipe","520","1670","520","650","300")
        time.sleep(.3)
    raise RuntimeError(f"Could not find {description}. Visible app labels: {[s for s in last if s]}")

def named(name):
    return lambda nodes: next((row for row in nodes if name in (row.get("text"),row.get("content-desc"))), None)

def tap(row):
    x1,y1,x2,y2 = map(int,re.findall(r"\d+",row["bounds"]))
    adb("shell","input","tap",str((x1+x2)//2),str((y1+y2)//2))

def field(index):
    def pick(nodes):
        fields = [r for r in nodes if r.get("class") == "android.widget.EditText"]
        return fields[index] if len(fields) > index else None
    return find(pick, f"import field {index + 1}")

def hide_keyboard():
    keyboard = adb("shell","dumpsys","input_method")
    if "mInputShown=true" in keyboard or "mIsInputViewShown=true" in keyboard:
        adb("shell","input","keyevent","KEYCODE_BACK")

if sys.argv[1] == "import":
    # Seed the released 1.2.2 using its first-run link slot and import preview.
    find(named("Первый конфиг"), "First profile")
    tap(field(0))
    adb("shell","input","text","vless://11111111-1111-4111-8111-111111111111@192.0.2.42:443")
    hide_keyboard()
    tap(find(named("Проверить"), "Preview the profile", scroll=True))
    find(named("Импорт"), "Import preview")
    tap(field(0))
    adb("shell","input","keycombination","KEYCODE_CTRL_LEFT","KEYCODE_A")
    adb("shell","input","text",NAME)
    hide_keyboard()
    tap(find(named("Сохранить"), "Save config", scroll=True))
    find(lambda rows: named("Добавлено")(rows) or named("К правилам")(rows) or
         next((r for r in rows if "Сохранено конфигов" in r.get("text","")), None), "import confirmation")
elif sys.argv[1] == "check":
    find(lambda rows: next((r for r in rows if NAME in r.get("text","") or NAME in r.get("content-desc","")), None),
         "the persisted selected profile")
elif sys.argv[1] == "network":
    tap(find(named("Диагностика"), "Diagnostics on the upgraded console"))
    tap(find(named("Сеть устройства"), "Device network report"))
    find(lambda rows: next((r for r in rows if any(word in r.get("text", "").lower() for word in
        ("снимок", "снимка", "сеть устройства", "анализ сети", "интерфейс"))), None),
        "network report in the signed app")
else:
    raise ValueError("Expected import, check or network")
