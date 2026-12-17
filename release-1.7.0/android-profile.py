"""Import a harmless local fixture via the installed release's UI or confirm it is still selected."""
import os
import shlex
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

if sys.argv[1] == "tape":
    def radio_count(n):
        def locate(rows):
            if not named("radio.example")(rows):
                return None
            return next((row for row in rows if re.fullmatch(r"\d+ / "+str(n),row.get("text",""))),None)
        row=find(locate, f"selected radio.example within {n} entries")
        return int(row["text"].split()[0])
    find(named("Первый конфиг"),"empty library")
    tap(find(named("Лента связи"),"connection history on first run",scroll=True))
    find(named("ДЕМО  /  БЕЗ СЕТИ"),"offline tape")
    start=radio_count(48)
    tap(find(named("Только этот адрес"),"focus selected address",scroll=True))
    first=radio_count(9)
    tap(find(named("Вперёд на одно соединение"),"advance one record"))
    assert radio_count(9)==first+1
    print(f"Signed APK tape: {start}/48 -> {first}/9 -> {first+1}/9 with radio.example selected")
    tap(find(named("Назад"),"close tape"))
    adb("shell","input","swipe","500","650","500","1670","300")
    find(named("Первый конфиг"),"return to empty library")
elif sys.argv[1] == "import":
    # Seed the installed public client through its first-run link slot and import preview.
    find(named("Первый конфиг"), "First profile")
    tap(field(0))
    link = os.environ.get("LERNET_TEST_PROFILE","vless://11111111-1111-4111-8111-111111111111@192.0.2.42:443")
    for cursor in range(0,len(link),26):
        adb("shell","input text "+shlex.quote(link[cursor:cursor+26]))
    find(lambda rows: next((r for r in rows if r.get("text")==link), None), "complete input URI")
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
elif sys.argv[1] == "site":
    output = Path(os.environ["RUNNER_TEMP"]) / "installed-screens"
    adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "1")
    adb("shell", "wm", "size", "720x1600")
    try:
        def keyboard_state():
            display = adb("shell", "dumpsys", "window", "displays")
            method = adb("shell", "dumpsys", "input_method")
            locations = [line.strip() for line in display.splitlines() if re.search(
                r'InsetsSource.*\b(?:mType|type)=(?:ITYPE_)?ime\b', line, re.I)]
            actual = next((value for line in locations if (value := re.search(
                r'\b(?:mVisible|visible)=(true|false)\b', line, re.I))), None)
            report = [line.strip() for line in method.splitlines() if re.search(r'\b(?:mInputShown|mIsInputViewShown)=', line)]
            return (actual.group(1).lower() == 'true' if actual else None), locations + report

        def await_keyboard(visible, label):
            timeline = []
            deadline = time.monotonic() + 2.5
            while time.monotonic() < deadline:
                opened, notes = keyboard_state()
                timeline.append((opened, notes))
                if opened is visible:
                    break
                time.sleep(.15)
            (output / (label + '.txt')).write_text(repr(timeline), encoding='utf-8')
            print(f"{label}: {timeline[-1]}")
            assert opened is visible, f"Keyboard window visibility failed to reach {visible} during {label}"

        tap(find(named("Проверка сайта"), "site instrument on the main console"))
        find(named("Выберите сайт"), "the empty address instrument")
        find(named("Введите домен или вставьте ссылку."), "the entry hint without a connection history")
        assert field(0).get("focused") != "true", "The site instrument stole input focus"
        await_keyboard(False, "android-ime-at-open")

        def capture(label):
            png = subprocess.check_output(["adb", "exec-out", "screencap", "-p"], timeout=20)
            assert png.startswith(b"\x89PNG"), label
            (output / (label + ".png")).write_bytes(png)

        capture("android-site-empty-339dp")
        tap(field(0))
        adb("shell", "input", "text", "media.example")
        assert field(0).get("focused") == "true", "The address input did not accept focus"
        await_keyboard(True, "android-ime-during-input")
        capture("android-site-input-339dp")
        tap(find(named("Использовать адрес"), "the address key with the IME open"))
        def compact_offline(rows):
            if named("Выходы замера")(rows) or named("Проверить сайт")(rows):
                return None
            return named("Для нового замера нужен активный сеанс VPN.")(rows)

        find(compact_offline, "the offline result without unavailable controls")
        assert field(0).get("focused") != "true", "The address key kept input focus"
        try:
            await_keyboard(False, "android-ime-after-confirm")
        finally:
            capture("android-site-offline-339dp")
        tap(find(named("Назад"), "return from the site instrument"))
        find(named("Проверка сайта"), "return to the console")
        print("Signed Android ARM64 opened the instrument, accepted an address and restored the console on a 339 dp window.")
        print("Signed Android ARM64 displayed the IME for input and restored the full viewport after applying the address.")
    finally:
        adb("shell", "wm", "size", "1080x2340")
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

    # Give the board room to move horizontally, then compare its resting position
    # after a gesture shorter than the former branch-switch threshold.
    tap(find(named("Вся плата"), "fit the whole board"))
    for _ in range(2):
        tap(find(named("Команды схемы"), "board commands"))
        tap(find(named("Масштаб и положение"), "camera commands"))
        tap(find(named("Увеличить схему"), "board zoom in"))

    def card_bounds():
        row = find(lambda rows: next((item for item in rows
                   if item.get("content-desc", "").casefold().startswith("иначе.")), None), "the default rule at higher zoom")
        return bounds(row)

    zoomed = card_bounds()
    for direction in (-1, 1):
        left, top, right, bottom = card_bounds()
        x, y = (left + right) // 2, (top + bottom) // 2
        adb("shell", "input", "swipe", str(x), str(y), str(x + 76 * direction), str(y), "350")
        panned = card_bounds()
        offset = max(abs(panned[0] - zoomed[0]), abs(panned[2] - zoomed[2]))
        if offset > 12:
            break
    assert 12 < offset <= 82, (zoomed, panned)
    time.sleep(.35)
    assert card_bounds() == panned, "The board moved after release"
    frame("android-board-free-pan.png")
    print(f"Signed Android ARM64 board panned by {offset}px and kept the same position after release.")
elif sys.argv[1] == "trace":
    output = Path(os.environ["RUNNER_TEMP"]) / "installed-screens"

    def trace_key(label):
        return find(named(label), label)

    def trace_frame(name):
        png = subprocess.check_output(["adb", "exec-out", "screencap", "-p"], timeout=20)
        assert png.startswith(b"\x89PNG"), name
        (output / name).write_bytes(png)

    tap(trace_key("Диагностика"))
    # The preceding board check nudged a module in the disposable fixture.
    tap(trace_key("Выйти без сохранения"))
    tap(trace_key("Трасса"))
    tap(trace_key("От выхода VPN"))
    tap(trace_key("Вставить трассу"))
    tap(field(0))
    for i, row in enumerate(("1%s84.200.69.80%s24%sms", "2%s*%s*%s*", "3%s8.8.8.8%s72%sms", "4%s1.1.1.1%s92%sms")):
        if i:
            adb("shell", "input", "keyevent", "KEYCODE_ENTER")
        adb("shell", f"input text '{row}'")
    hide_keyboard()
    tap(trace_key("Открыть карту"))

    def map_omits_timeout(nodes):
        position = named("01 / 03")(nodes)
        if position is None:
            return None
        assert not named("Узел 2. Без ответа")(nodes), "An unanswered hop is exposed on the map by default"
        return position

    find(map_omits_timeout, "three located points, skipping the unanswered hop")
    trace_frame("android-trace-route.png")
    tap(trace_key("Воспроизвести"))
    # A capture in the same vsync as input may still be the unpressed first frame.
    started = time.monotonic()
    for seq, target in enumerate((0.24, 0.62, 0.99), 1):
        time.sleep(max(0, target - (time.monotonic() - started)))
        print("Capture", seq, "at", round(time.monotonic() - started, 3), "s")
        trace_frame("android-trace-playing-%d.png" % seq)
    find(named("03 / 03"), "replay reaches the final located hop")
    trace_frame("android-trace-end.png")
    disclosure = find(named("Все переходы измерения"), "raw measurement disclosure", scroll=True)
    tap(disclosure)
    timeout = find(named("Узел 2. Без ответа"), "original timeout in raw observations", scroll=True)
    tap(timeout)
    trace_frame("android-trace-observation.png")
    print("Signed Android ARM64 route replay reached its destination and kept the timeout in the raw measurement.")
elif sys.argv[1] == "boost":
    folder_name = "BoostQA"
    tap(find(named("Конфиги"), "library key"))
    tap(find(named("Создать"), "library add menu"))
    tap(find(named("Новая папка"), "new folder command"))
    tap(field(0))
    adb("shell", "input", "text", folder_name)
    hide_keyboard()
    tap(find(named("Создать"), "commit the new folder"))

    def folder_menu(nodes):
        title = named(folder_name)(nodes)
        if title is None:
            return None
        _, top, _, bottom = map(int, re.findall(r"\d+", title["bounds"]))
        for node in nodes:
            if node.get("content-desc") == f"Действия с папкой {folder_name}":
                _, first, _, last = map(int, re.findall(r"\d+", node["bounds"]))
                if abs((first + last) - (top + bottom)) < 100:
                    return node
        return None

    tap(find(folder_menu, "actions at the new folder"))
    tap(find(named("Boost"), "Boost entry in the folder menu", scroll=True))
    find(named(f"Boost · {folder_name}"), "folder Boost settings")
    tap(find(named("Смена выхода по сервисам"), "Boost switch"))
    find(named("Смена выходного IP"), "warning before activating Boost")
    output = Path(os.environ["RUNNER_TEMP"]) / "installed-screens" / "android-boost-warning.png"
    output.write_bytes(subprocess.check_output(["adb", "exec-out", "screencap", "-p"], timeout=20))
    tap(find(named("Включить Boost"), "confirm Boost with no manual sites"))
    find(named("Домены определяются автоматически"), "automatic mode without manually added sites", scroll=True)
    (output.parent / "android-boost-auto.png").write_bytes(
        subprocess.check_output(["adb", "exec-out", "screencap", "-p"], timeout=20))
    tap(find(named("Сохранить"), "save automatic Boost without sites"))
    tap(find(folder_menu, "reopen actions on the saved folder"))
    tap(find(named("Boost"), "reopen Boost from the folder", scroll=True))
    find(named("Домены определяются автоматически"), "saved automatic mode after reopening", scroll=True)
    tap(find(named("Назад"), "close Boost settings"))
    find(folder_menu, "return to the folder in the library")
    print("Signed Android ARM64 saved automatic Boost without a single manually added site and reopened it enabled.")
else:
    raise ValueError("Expected import, check, mechanism, network, board, trace or boost")
