"""Import a harmless local fixture via the installed release's UI or confirm it is still selected."""
import os
from pathlib import Path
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
        try:
            adb("shell","uiautomator","dump","/sdcard/lernet-ui.xml")
            tree = ElementTree.fromstring(adb("exec-out","cat","/sdcard/lernet-ui.xml"))
        except (subprocess.SubprocessError, ElementTree.ParseError):
            time.sleep(.4)
            continue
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

def selected_key(name):
    def find_key(nodes):
        label = named(name)(nodes)
        if label is None:
            return None
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", label["bounds"]))
        for node in nodes:
            if node.get("selected") == "true":
                left, top, right, bottom = map(int, re.findall(r"\d+", node["bounds"]))
                if left <= x1 <= x2 <= right and top <= y1 <= y2 <= bottom:
                    return node
        return None
    return find_key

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
    # Seed the installed public client through its first-run link slot and import preview.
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
    tap(find(named("Анализ сети"), "Device network report"))
    find(named("Выводы"), "network report chapters in the signed app")
elif sys.argv[1] == "mechanism":
    output = Path(os.environ["RUNNER_TEMP"]) / "installed-screens"
    tap(find(named("Разрез гнезда"), "cassette mechanism entry point"))
    find(named("Разрез механизма"), "mechanism dialog in the signed app")
    find(named("В сборе"), "assembled view")
    assembled = subprocess.check_output(["adb", "exec-out", "screencap", "-p"], timeout=20)
    (output / "android-mechanism-assembled.png").write_bytes(assembled)
    tap(find(named("Разрез"), "explode the cassette mechanism"))
    time.sleep(.65)
    find(selected_key("Разрез"), "latched cutaway control")
    exploded = subprocess.check_output(["adb", "exec-out", "screencap", "-p"], timeout=20)
    assert assembled.startswith(b"\x89PNG") and exploded.startswith(b"\x89PNG") and assembled != exploded
    (output / "android-mechanism-cutaway.png").write_bytes(exploded)
    tap(find(named("Закрыть"), "return from the mechanism"))
    find(named("Разрез гнезда"), "console after closing the mechanism")
elif sys.argv[1] == "board":
    output = Path(os.environ["RUNNER_TEMP"]) / "installed-screens"
    tap(find(named("Схема"), "routing on the upgraded console"))
    find(named("Команды схемы"), "route board toolbar")
    find(named("Весь трафик"), "board input above the focused short branch")

    def parts(rows):
        card = next((row for row in rows if row.get("content-desc", "").casefold().startswith("иначе.")), None)
        lane = next((row for row in rows if row.get("content-desc", "").casefold().startswith("вписать ветку «иначе")), None)
        return (card, lane) if card is not None and lane is not None else None

    def bounds(row):
        return tuple(map(int, re.findall(r"\d+", row["bounds"])))

    def position():
        card, lane = find(parts, "the default rule and its branch frame")
        x, y, _, _ = bounds(card)
        left, top, _, _ = bounds(lane)
        return x - left, y - top

    def frame(name):
        png = subprocess.check_output(["adb", "exec-out", "screencap", "-p"], timeout=20)
        assert png.startswith(b"\x89PNG")
        (output / name).write_bytes(png)

    frame("android-board-input.png")
    before = position()
    card, _ = find(parts, "the module to swipe across")
    l, t, r, b = bounds(card)
    x, y = l + (r - l) // 3, (t + b) // 2
    end = x + (r - l) // 3
    assert end - x > 80, (l, t, r, b)
    adb("shell", f"input motionevent DOWN {x} {y}; sleep 0.7; "
        f"input motionevent MOVE {x + (end - x) // 2} {y}; "
        f"input motionevent MOVE {end} {y}; input motionevent UP {end} {y}")
    time.sleep(.5)
    after_swipe = position()
    assert all(abs(a - b) <= 2 for a, b in zip(before, after_swipe)), (before, after_swipe)
    card, _ = find(parts, "the unchanged module")
    tap(card)
    tap(find(named("Действия с блоком"), "the contextual module commands"))
    tap(find(named("Положение на плате"), "the explicit position controls"))
    tap(find(named("Сдвинуть вправо"), "the right position key"))
    time.sleep(.5)
    moved = position()
    frame("android-board-controls.png")
    assert moved[0] - after_swipe[0] > 3 and abs(moved[1] - after_swipe[1]) <= 2, (after_swipe, moved)
    print(f"Signed Android ARM64 board: {before} → {after_swipe} after a held swipe; right key → {moved}.")
else:
    raise ValueError("Expected import, check, mechanism, network or board")
