"""Verify the shipped APK and run the complete device suite inside the disposable LerNetReview33 emulator."""
from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import re
import runpy
import subprocess
import uuid

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "scripts"
review = runpy.run_path(str(SCRIPT / "studio-review.py"))
packager = runpy.run_path(str(SCRIPT / "package-studio.py"))
require = packager["require"]
digest = review["file_hash"]
APP = packager["APP_ID"]
RUNNER = "androidx.test.runner.AndroidJUnitRunner"
GUEST = "LerNetReview33"
TESTS = (
    "app.lernet.engine.AndroidLoopbackTest", "app.lernet.engine.BoostLoopbackTest",
    "app.lernet.engine.ExpertLoopbackTest", "app.lernet.ui.home.IdleLibraryTest",
    "app.lernet.subscription.SubscriptionDeviceTest", "app.lernet.engine.DnsLoopbackTest",
    "app.lernet.LibraryStorageDeviceTest",
)

# These frames come from the dashboard connected to the native engine in the isolated guest.
CAPTURES = {
    "live": ("Пульт увидел 120 ответов", "Через VPN эмулятора прошли 120 соединений с локальным стендом. Плашка открывает статистику папки."),
    "report": ("Почему у доменов пока нет замеров", "Видно, сколько соединений получило данные. Все 120 ответили. Повода для отдельной проверки через резерв пока нет."),
    "recent": ("Какие домены отвечали", "На виртуальном телефоне явно открыли список за 90 секунд. "
               "Через Германию отвечал healthy.example. Имя тестовое, сервер находится в эмуляторе. "
               "До открытия и после закрытия отчёта это имя скрыто. Просмотр не запустил дополнительных запросов."),
    "interrupted": ("Прервалась передача показаний", "В тесте отключён источник показаний. Сам VPN продолжает работать."),
    "gap": ("Что было известно до перерыва", "40 ответов из 40 получены до разрыва наблюдения. Пока данных нет, приложение не добавляет мнимые сбои."),
    "resumed": ("После восстановления появился один ответ", "Во время перерыва открылось ещё одно соединение. Счётчик вырос с 40 до 41. Первые 40 повторно не засчитаны."),
    "untrusted": ("Два сбоя и проверка резерва", "У video.example две попытки без ответа. У основного выхода истекло время проверки, у запасного не прошла проверка сертификата."),
    "refused": ("Почему кассета осталась на месте", "Запасной выход не подтвердил доступность сайта. LerNET не переключил на него новые соединения."),
    "waiting": ("Сеть пропала", "Тест передал контроллеру событие потери сети. Когда связь вернётся, наблюдение начнётся заново."),
    "filtered": ("Ответ пришёл через порт 8443", "После восстановления сети кассета ответила на порту 8443. В статистике видно, почему счётчик TCP на порту 443 остался на нуле."),
    "history": ("Показания после остановки VPN", "Отключили VPN, открыли статистику с пульта и перешли к графику. Видно 120 ответов и две попытки без ответа. Туннель остался выключен."),
}


QUICK_CAPTURES = {
    "selected": (
        "Кассета выбрана одним касанием",
        "В открытой панели обновили режим, сохранив тот же список кассет. После касания «Резерв» закрыли панель "
        "и заново прочитали настройки с диска. Выбор сохранился. Подключение не запускали.",
    ),
    "search": (
        "Поиск поверх пульта",
        "Ввели «Осн» в быстром поиске. Системная кнопка «Назад» вернула список и сохранила выбор «Резерв».",
    ),
}


def device_gallery():
    for key, (title, tip) in CAPTURES.items():
        yield "boost-acceptance", f"controller-boost-{key}.png", title, tip
    for key, (title, tip) in QUICK_CAPTURES.items():
        yield "quick-acceptance", f"quick-{key}.png", title, tip
    yield ("folder-acceptance", "folder-overview.png", "Пульт после смены выхода",
           "Источник остался папкой «База». Первое пользовательское соединение после смены уже получило ответ через резерв.")
    yield ("folder-acceptance", "folder-replaced.png", "Резерв ответил, кассета сменилась",
           "Два локальных выхода в Android. После повторной ошибки у первого LerNET проверил резерв по HTTPS. "
           "До ответа на пульте и в памяти устройства оставалась Германия. После ответа новое соединение через VPN "
           "приняли Нидерланды. Это названия тестовых кассет. Все серверы находятся в эмуляторе.")
    yield ("trace-acceptance", "trace-local-v4.png", "Сеть узла по IPv4",
           "Вставили трассу. На карте выбран первый узел. Название сети и дату прочитали из справочника внутри APK.")
    yield ("trace-acceptance", "trace-local-v6.png", "Сеть узла по IPv6",
           "Коснулись узла 3. Сеть и время ответа сменились. Второй переход остался без ответа.")
    yield ("trace-acceptance", "trace-local-samples.png", "Два адреса в одной строке трассы",
           "На третьем шаге ответили два адреса. Между ними была попытка без ответа. Указаны все замеры строки.")


def collect_captures(adb, work, token, gallery=None):
    require(re.fullmatch(r"[a-f0-9]{32}", token), "Invalid capture directory")
    frames = []
    for group, name, title, tip in (device_gallery() if gallery is None else gallery):
        remote = f"/sdcard/Android/data/{APP}/cache/{group}/{token}/{name}"
        local = work / name
        require(not local.exists() and not local.is_symlink(), "Use a fresh capture directory")
        checksum = adb("shell", "sha256sum", remote).split()
        require(len(checksum) == 2 and checksum[1] == remote, "Missing dashboard capture")
        adb("pull", remote, local)
        width, height, stamp = review["info"](review["checked_file"](local, work))
        require(stamp == checksum[0] and width > 0 and height > 0, "Dashboard capture changed")
        frames.append(dict(file=name, sha256=stamp, title=title, tip=tip))
    return frames


def verified_captures(index, audit):
    gallery = list(device_gallery())
    if entry := audit.get("boost_session"):
        gallery.extend(session_gallery(entry["pace"]))
    proof = audit.get("captures", {})
    submitted = index["frames"]
    expected = {name: (title, tip) for _, name, title, tip in gallery}
    if set(proof) != set(expected) or len(submitted) != len(expected):
        return False
    seen = set()
    for item in submitted:
        name = item["file"]
        if (name in seen or name not in expected or proof[name] != item["sha256"] or
                expected[name] != (item.get("title"), item.get("tip"))):
            return False
        seen.add(name)
    return True


def expected_tests():
    base = ROOT / "app/src/androidTest/java"
    expected = set()
    for path in base.rglob("*Test.kt"):
        body = path.read_text(encoding="utf-8")
        name = path.relative_to(base).with_suffix("").as_posix().replace("/", ".")
        require(name in TESTS and f"class {path.stem} " in body, "Review the new instrumentation class " + name)
        methods = re.findall(r"@Test\s+fun\s+(\w+)\s*\(", body)
        require(methods and len(methods) == body.count("@Test"), "Review the device tests in " + name)
        expected.update((name, method) for method in methods)
    require(set(TESTS) == {name for name, _ in expected}, "Missing device suite")
    return expected


def checked_guest(adb):
    # Nothing is installed until the emulator, architecture and named AVD all agree.
    name = adb("emu", "avd", "name").splitlines()
    require(name and name[0].strip() == GUEST, "Expected the dedicated " + GUEST + " AVD")
    require(adb("shell", "getprop", "ro.kernel.qemu") == "1", "Expected an Android emulator")
    require(adb("shell", "getprop", "ro.hardware") in ("ranchu", "goldfish"), "Wrong virtual hardware")
    require(adb("shell", "getprop", "ro.product.cpu.abi") == "x86_64", "Expected x86_64")
    require(adb("shell", "getprop", "ro.build.version.sdk") == "33", "Expected Android API 33")
    require(adb("shell", "getprop", "sys.boot_completed") == "1", "Wait for the guest to finish booting")


def installed_digest(adb, package):
    require(package in (APP, APP + ".test"), "Not a Studio package")
    result = adb("shell", "pm", "path", package)
    match = re.fullmatch(r"package:(/data/app/[A-Za-z0-9_~/=.@+-]+/base\.apk)", result)
    require(match and ".." not in match[1].split("/"), "Expected one base APK in the guest")
    value = adb("shell", "sha256sum", match[1]).split()
    require(len(value) == 2 and value[1] == match[1] and re.fullmatch("[0-9a-f]{64}", value[0]),
            "Cannot identify the installed package")
    return value[0]

SESSION_TEST = ("app.lernet.engine.BoostLoopbackTest",
                "controllerAndDashboardObserveRealTunRepliesAndRejectAnUntrustedReserve")


def session_gallery(pace):
    require(pace in ("short", "two-hours"), "Unexpected Boost session")
    count = 120 if pace == "two-hours" else 12
    title = "Два часа с папкой «База»" if pace == "two-hours" else "Короткие соединения"
    tip = ("Каждую минуту в течение двух часов" if pace == "two-hours" else "Раз в две секунды")
    yield ("boost-acceptance", "boost-session-live.png", title,
           f"{tip} клиент обращался к локальному стенду через VPN и сразу после ответа закрывал соединение.")
    yield ("boost-acceptance", "boost-session-report.png", f"Ответили все {count}",
           "В статистике видны ответы. Проверок через резерв не было, поскольку не было сбоев.")
    yield ("boost-acceptance", "boost-session-history.png", "Та же серия на суточном графике",
           f"Все {count} ответов попали в историю. Шкала показывает время, за которое у приложения есть данные.")
    yield ("boost-acceptance", "boost-session-minutes.png", "Последний час по минутам",
           "На графике коснулись последнего столбца. В раскрытой минуте виден выход. "
           "Итог сверху относится к одному столбцу.")


def session_ticks(log, stamp, pace):
    """Match the test, timing, monotonic counts and lack of fallback probes before accepting a session."""
    require(pace in ("short", "two-hours") and digest(review["checked_file"](log, log.parent)) == stamp,
            "Unexpected or changed Boost session")
    text = log.read_text(encoding="utf-8-sig")
    event = re.compile(r"^INSTRUMENTATION_STATUS: boostTick=(\d+,\d+,\d+,\d+,\d+)\nINSTRUMENTATION_STATUS_CODE: 2\n", re.M)
    matches = list(event.finditer(text))
    require(review["android_results"](event.sub("", text)) == [(*SESSION_TEST, "passed")], "Wrong Boost session test")
    count, step = (120, 60_000) if pace == "two-hours" else (12, 2_000)
    require(len(matches) == count + 1 and
            text.index("INSTRUMENTATION_STATUS_CODE: 1\n") < matches[0].start() and
            matches[-1].end() <= text.index("INSTRUMENTATION_STATUS_CODE: 0\n"), "Incomplete Boost session")
    rows = []
    for pos, match in enumerate(matches):
        tick, elapsed, seen, replied, probes = map(int, match[1].split(","))
        current = min(pos + 1, count)
        require(tick == (0 if pos == count else current) and seen == replied == current and probes == 0,
                "Unexpected Boost counters")
        require((not rows or elapsed > rows[-1][1]) and step * pos - 10 <= elapsed < step * pos + 60_000,
                "Unexpected Boost schedule")
        rows.append((tick, elapsed, seen, replied, probes))
    return rows


def session(adb, launch, work, pace, hashes):
    checked_guest(adb)
    require(all(installed_digest(adb, name) == value for name, value in hashes.items()), "Installation changed")
    log = work / "boost-session.log"
    token = uuid.uuid4().hex
    print("Checking short-lived Boost traffic:", pace, flush=True)
    with log.open("xb") as output:
        subprocess.run([*launch, "shell", "am", "instrument", "-w", "-r", "-e", "isolatedTun", GUEST,
                        "-e", "evidenceRun", token, "-e", "boostSession", pace, "-e", "class", "#".join(SESSION_TEST),
                        APP + ".test/" + RUNNER], stdout=output, stderr=subprocess.STDOUT,
                       timeout=7_800 if pace == "two-hours" else 480, check=True)
    checked_guest(adb)
    require(all(installed_digest(adb, name) == value for name, value in hashes.items()), "Installation changed")
    stamp = digest(log)
    rows = session_ticks(log, stamp, pace)
    frames = collect_captures(adb, work, token, session_gallery(pace))
    print("Boost, elapsed ms, observed, replied, probes:", *rows[-1][1:], flush=True)
    return frames, dict(pace=pace, log_sha256=stamp)


def check(args):
    require(re.fullmatch(r"\d+\.\d+\.\d+-studio\.\d+", args.version), "Expected N.N.N-studio.N")
    require(re.fullmatch(r"emulator-\d{4,5}", args.serial) and 1 <= args.port <= 65535, "Expected an emulator serial")
    expected = expected_tests()
    packages = args.packages.resolve(strict=True)
    work = args.work.resolve()
    require(not work.is_relative_to(packages) and not work.exists(), "Use a fresh working directory")
    apk = packages / f"LerNET-Android-{args.version}.apk"
    release_hash = review["verified_packages"](packages, args.version)[apk.name]
    require(digest(packager["verify_android"](args.version)) == release_hash, "Rebuild the candidate from this checkout")
    test = ROOT / "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
    sdk = Path(os.environ["ANDROID_HOME"])
    tools = sdk / "build-tools/36.0.0"
    command = packager["command"]
    metadata = command(tools / "aapt2.exe", "dump", "badging", test)
    manifest = command(tools / "aapt2.exe", "dump", "xmltree", test, "--file", "AndroidManifest.xml")
    require(f"name='{APP}.test'" in metadata.splitlines()[0] and f'="{RUNNER}"' in manifest and
            re.search(r'android:targetPackage\([^)]+\)="' + re.escape(APP) + '"', manifest), "Wrong instrumentation APK")

    def cert(path):
        result = command(Path(os.environ["JAVA_HOME"]) / "bin/java.exe", "-jar", tools / "lib/apksigner.jar",
                         "verify", "--print-certs", path)
        signers = re.findall(r"^Signer #1 certificate SHA-256 digest: ([0-9a-f]{64})", result, re.M | re.I)
        require(len(signers) == 1, "Invalid APK signature")
        return signers[0]

    require(cert(apk) == cert(test), "Application and instrumentation signatures differ")
    executable = (args.adb or sdk / "platform-tools/adb.exe").resolve(strict=True)
    require(executable.name.lower() == "adb.exe" and executable.is_file(), "Use the SDK platform-tools adb.exe")
    launch = [executable, "-P", str(args.port), "-s", args.serial]

    def adb(*parts):
        proc = subprocess.run([*launch, *parts], encoding="utf-8", capture_output=True, timeout=120, check=True)
        return proc.stdout.strip()

    checked_guest(adb)
    work.mkdir(parents=True, exist_ok=False)
    hashes = {APP: release_hash, APP + ".test": digest(test)}
    for package, path in ((APP, apk), (APP + ".test", test)):
        require(digest(path) == hashes[package], "APK changed")
        require("Success" in adb("install", "-r", "-t", path).splitlines(), "Installation failed")
        require(installed_digest(adb, package) == hashes[package], "Installed APK mismatch")
    print("Both installed APKs match. Confirm the VPN prompt only in the test emulator if it appears.", flush=True)
    log = work / "instrumentation.log"
    token = uuid.uuid4().hex
    with log.open("xb") as output:
        subprocess.run([*launch, "shell", "am", "instrument", "-w", "-r", "-e", "isolatedTun", GUEST,
                        "-e", "evidenceRun", token, "-e", "class", ",".join(TESTS), APP + ".test/" + RUNNER],
                       stdout=output, stderr=subprocess.STDOUT, timeout=900, check=True)
    checked_guest(adb)
    require(all(installed_digest(adb, name) == value for name, value in hashes.items()), "Installation changed during test")
    stamp = digest(log)
    results = review["installed_tests"](log, stamp)
    require({(suite, method) for suite, method, _ in results} == expected, "Not all device tests ran")
    frames = collect_captures(adb, work, token)
    receipt = None
    if args.boost_session:
        extra, receipt = session(adb, launch, work, args.boost_session, hashes)
        frames.extend(extra)
    device = dict(installed_sha256=release_hash, instrumentation_sha256=stamp, frames=frames)
    audit = dict(version=args.version, installed_sha256=release_hash, runner_sha256=hashes[APP + ".test"],
                 instrumentation_sha256=stamp, abi="x86_64", api=33, tests=len(results),
                 captures={row["file"]: row["sha256"] for row in frames})
    if receipt:
        audit["boost_session"] = receipt
    (work / "android-run.json").write_text(json.dumps(audit, indent=2), encoding="utf-8")
    (work / "device.json").write_text(json.dumps(device, indent=2, ensure_ascii=False), encoding="utf-8")
    print(len(results), "device tests passed on APK", release_hash)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("version")
    parser.add_argument("--packages", required=True, type=Path)
    parser.add_argument("--work", required=True, type=Path)
    parser.add_argument("--adb", type=Path, help="Optional adb.exe if platform-tools are in another SDK")
    parser.add_argument("--port", type=int, default=5055)
    parser.add_argument("--serial", default="emulator-5590")
    parser.add_argument("--boost-session", choices=("short", "two-hours"),
                        help="After the regular suite, observe short connections in the same guest in real time")
    check(parser.parse_args())
