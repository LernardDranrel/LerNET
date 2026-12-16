"""Small, offline falsification tests for the Studio evidence. No JDK or devices required."""
import base64
import csv
import hashlib
import json
from pathlib import Path
import runpy
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

SCRIPTS = Path(__file__).resolve().parents[1]
review = runpy.run_path(str(SCRIPTS / "studio-review.py"))
windows = runpy.run_path(str(SCRIPTS / "verify-studio-windows.py"))
android = runpy.run_path(str(SCRIPTS / "verify-studio-android.py"))
VERSION = "1.7.0-studio.1"
PNG = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")
digest = review["file_hash"]


class InventoryTest(unittest.TestCase):
    def test_control_wrappers_and_declared_candidates_are_distinct_from_coordinators_and_labels(self):
        inventory = runpy.run_path(str(SCRIPTS / "ui-inventory.py"))
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp).resolve()
            source = root / "desktop-app/src/main/kotlin/test/Panel.kt"
            source.parent.mkdir(parents=True)
            source.write_text(
                """package test
@Composable
private fun TrialDialog() {
    val switch = remember { QuickSwitch(scope) }
    Text("InstrumentSearch()")
    // InstrumentField()
    QuickSearchInput(search, only, choose, Modifier)
    BoostInventoryDialog(setup, close)
    WorkspaceExportDialog(contents, close, choose)
    BoostMinuteReport(reading, close)
}
@Composable fun Panel() = TrialDialog()
""",
                encoding="utf-8",
            )
            with patch.dict(inventory["index"].__globals__, ROOT=root):
                rows, _, fields = inventory["index"]()
        self.assertEqual(["QuickSearchInput", "BoostInventoryDialog", "WorkspaceExportDialog", "BoostMinuteReport"],
                         [field[3] for field in fields])
        pending = list(inventory["candidates"](rows))
        self.assertEqual(["TrialDialog"], [row[2] for row in pending])


class CallTraceTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name).resolve()
        self.trace = runpy.run_path(str(SCRIPTS / "ui-trace.py"))
        scan = self.trace["INDEX"]
        for function, key in [(self.trace["verify"], "PROJECT"), (scan["tables"], "ROOT")]:
            replace = patch.dict(function.__globals__, {key: self.root})
            replace.start()
            self.addCleanup(replace.stop)
        self.src = self.root / "core-ui/src/main/java/app/lernet/ui/controls/Panel.kt"
        self.src.parent.mkdir(parents=True)
        self.src.write_text("""package app.lernet.ui.controls
@Composable fun Panel() {
    QuickSearchInput(search, only, choose, Modifier)
    InstrumentField(draft, type)
    InstrumentKey(confirm)
}
""", encoding="utf-8")
        desktop = self.root / "desktop-app/src/main/kotlin/test/Window.kt"
        desktop.parent.mkdir(parents=True)
        desktop.write_text("""package test
@Composable fun Setup() {
    InstrumentKey(save)
}
""", encoding="utf-8")
        self.out = self.root / "trace"
        scan["export"](self.out)
        self.trace["map_sites"](self.out)
        keys = json.loads((self.out / "keys.json").read_text(encoding="utf-8"))
        self.field = next(i for i, t in enumerate(keys) if t[-1] == "InstrumentField")
        self.search = next(i for i, t in enumerate(keys) if t[-1] == "QuickSearchInput")
        self.desktop = next(i for i, t in enumerate(keys) if t[0].startswith("desktop-app/"))
        for platform, target in [("Windows", self.field), ("Android", self.search)]:
            (self.out / platform).mkdir()
            (self.out / platform / "1.tsv").write_text(f"{target}\t2\n", encoding="utf-8")
        (self.out / "Android/2.tsv").write_text(f"{self.field}\t1\n", encoding="utf-8")
        with patch("builtins.print"):
            self.trace["report"](self.out)

    def verify(self):
        return self.trace["verify"](self.out)

    def test_counts_a_shared_call_on_either_platform_once(self):
        summary = self.verify()
        self.assertEqual({"total": 2, "reached": 2}, summary["fields"])
        self.assertEqual({"total": 2, "reached": 0}, summary["key"])

    def test_rejects_an_omitted_screen_and_a_change_in_test_code(self):
        extra = self.src.with_name("New.kt")
        extra.write_text("package app.lernet.ui.controls\n@Composable fun New() { Panel() }\n", encoding="utf-8")
        with self.assertRaisesRegex(SystemExit, "controls.csv"):
            self.verify()
        extra.unlink()
        test = self.root / "app/src/test/java/Check.kt"
        test.parent.mkdir(parents=True)
        test.write_text("fun test() = Unit\n", encoding="utf-8")
        with self.assertRaisesRegex(SystemExit, "test sources"):
            self.verify()

    def test_rejects_dropped_rows_and_modified_call_positions(self):
        for name in ("fields.csv", "controls.csv", "navigation.csv", "candidates.csv", "visits.csv", "review.csv",
                     "keys.json", "sites.tsv"):
            with self.subTest(name=name):
                file = self.out / name
                before = file.read_bytes()
                file.write_bytes(b"".join(before.splitlines(keepends=True)[:-1]))
                with self.assertRaises(SystemExit):
                    self.verify()
                file.write_bytes(before)

    def test_rejects_moved_hits_invalid_marks_and_foreign_positions(self):
        old = f"{self.search}\t2\n"
        for record in [f"{self.field}\t2\n", old + old, old + "-1\t2\n", old + "999\t2\n",
                       old + f"{self.desktop}\t2\n", old + "invalid", "0\t3\n" + old, "error\tmapping\n"]:
            with self.subTest(record=record):
                (self.out / "Android/1.tsv").write_text(record, encoding="utf-8")
                with self.assertRaises(SystemExit):
                    self.verify()

class EvidenceTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name).resolve()
        self.packages = self.root / "packages"
        self.packages.mkdir()
        self.apk = self.packages / f"LerNET-Android-{VERSION}.apk"
        self.apk.write_bytes(b"fixture")
        self.zip = self.packages / f"LerNET-Windows-{VERSION}.zip"
        with ZipFile(self.zip, "x") as archive:
            archive.writestr("LerNET/app/test.jar", b"fixture")
        self.manifest = self.packages / "SHA256SUMS.txt"
        self.write_manifest()

    def test_examples_are_complete_unique_and_match_the_observation_thresholds(self):
        path = self.root / "cases.csv"
        columns = "kind sample seconds alternative result message".split()
        rows = [(*key, result, detail or "example")
                for key, (result, detail) in windows["case_matrix"]().items()]

        def check(entries, legacy=False):
            with path.open("w", encoding="utf-8-sig", newline="") as file:
                writer = csv.writer(file, delimiter=";")
                writer.writerow(columns)
                writer.writerows(entries)
            return windows["checked_cases"](path, legacy=legacy)

        self.assertEqual(len(check(rows)), 146)
        older = [row for row in rows if row[0] != "boost"]
        self.assertEqual(len(check(older, legacy=True)), 76)
        with self.assertRaisesRegex(ValueError, "Missing"):
            check(older)
        with self.assertRaisesRegex(ValueError, "repeated"):
            check(rows + [rows[-1]])
        with self.assertRaisesRegex(ValueError, "repeated"):
            check([*rows[:-1], (*rows[-1][:2], "7", *rows[-1][3:])])
        for kind, sample, t, result, detail in (
            ("boost", "repeat", "4", "CHECK", "0 / 1 / 1"),
            ("boost", "repeat", "5", "OBSERVE", "0 / 2 / 0"),
            ("boost", "late", "5", "OBSERVE", "0 / 2 / 0"),
            ("boost", "split", "5", "CHECK", "0 / 2 / 0"),
            ("boost", "gap", "6", "INTERRUPTED", "0 / 2 / 0"),
            ("boost", "normal", "6", "OBSERVE", "100 / 0 / 0"),
            ("timer", "silent", "7", "SILENCE", "2048 / 0"),
            ("decision", "failed", "-1", "SWITCH_NOW", "example"),
        ):
            with self.subTest(sample=sample, t=t), self.assertRaisesRegex(ValueError, "Unexpected"):
                check([(*row[:4], result, detail) if row[:4] == (kind, sample, t, "0") else row for row in rows])

    def test_mobile_lab_reuses_the_controls_and_contains_only_the_case_payload(self):
        template = (SCRIPTS / "studio-review.html").read_text(encoding="utf-8")
        columns = "kind sample seconds alternative result message".split()
        rows = [dict(zip(columns, (*key, result, detail or "example </script>")))
                for key, (result, detail) in windows["case_matrix"]().items()]
        review["render_lab"](self.root, template, rows, VERSION)
        page = (self.root / "LerNET-Lab.html").read_text(encoding="utf-8")
        data = json.JSONDecoder().raw_decode(page.split("const data=", 1)[1])[0]
        self.assertEqual(data, {"cases": rows})
        self.assertEqual(page.count("</script>"), 1)
        self.assertIn('default-src \'none\'', page)
        self.assertNotRegex(page, r"<(?:img|video|a|link)\b")
        self.assertIn(VERSION, page)
        self.assertLess(len(page.encode("utf-8")), 100_000)
        sample = [[1, 1501, 1, 1, 0], [0, 2048, 1, 1, 0]]
        review["render_lab"](self.root, template, rows, VERSION, sample)
        page = (self.root / "LerNET-Lab.html").read_text(encoding="utf-8")
        payload = json.JSONDecoder().raw_decode(page.split("const data=", 1)[1])[0]
        self.assertEqual(payload, {"cases": rows, "session": sample})
        self.assertIn('id="sessionMode"', page)
        self.assertNotRegex(page, r"<(?:img|video|a|link)\b")
        for marker in ("<!--lab-panel-->", "/*lab-logic*/"):
            with self.assertRaisesRegex(ValueError, "marker"):
                review["render_lab"](self.root, template.replace(marker, ""), rows, VERSION)

    def test_comparison_omits_host_process_names_at_any_desktop_width(self):
        names = ["workspace-690-settings-vpn-apps", "workspace-1280-settings-vpn-apps",
                 "android-settings-vpn-apps", "workspace-1280-settings-proxy"]
        frames = {name: self.root / (name + ".png") for name in names}
        self.assertEqual(set(review["comparison_frames"](frames)), set(names[2:]))

    def write_manifest(self):
        self.manifest.write_text("".join(f"{digest(p)}  {p.name}\n" for p in (self.apk, self.zip)), encoding="utf-8")

    def test_both_packages_must_still_match(self):
        verify = review["verified_packages"]
        self.assertEqual(verify(self.packages, VERSION)[self.apk.name], digest(self.apk))
        self.manifest.write_text(f"{digest(self.apk)}  {self.apk.name}\n" * 2)
        with self.assertRaises(SystemExit):
            verify(self.packages, VERSION)
        self.write_manifest()
        self.apk.write_bytes(b"other version")
        with self.assertRaises(SystemExit):
            verify(self.packages, VERSION)

    def test_extraction_uses_the_local_build_file_list_and_bytes(self):
        with patch.dict(windows["packager"], verify_windows=lambda _: {"app/test.jar": self.apk}):
            image, stamp = windows["unpack"](self.packages, VERSION, self.root / "first")
            self.assertEqual(stamp, digest(self.zip))
            self.assertEqual((image / "app/test.jar").read_bytes(), self.apk.read_bytes())
            with self.assertRaises(FileExistsError):
                windows["unpack"](self.packages, VERSION, self.root / "first")
            self.apk.write_bytes(b"different")
            with self.assertRaisesRegex(ValueError, "differs from this build"):
                windows["unpack"](self.packages, VERSION, self.root / "second")
            with ZipFile(self.zip, "a") as archive:
                archive.writestr("LerNET/../unexpected.txt", b"extra")
            self.write_manifest()
            with self.assertRaisesRegex(ValueError, "Unexpected Windows image"):
                windows["unpack"](self.packages, VERSION, self.root / "third")
            self.assertFalse((self.root / "third/unexpected.txt").exists())

    def test_package_frames_are_bound_to_every_group_and_the_decision_table(self):
        build = self.root / "build"
        build.mkdir()
        frame = build / "view.png"
        frame.write_bytes(PNG)
        cases = self.root / "cases.csv"
        cases.write_bytes(b"set one")
        record = {"zip_sha256": digest(self.zip), "version": VERSION, "startup": "ready", "loopback": True,
                  "cases_sha256": digest(cases), "frames": {"view.png": digest(frame)},
                  "guest_only": windows["GUEST_ONLY"], "groups": [
                      {"classes": windows["suite_names"](suite), "tests": len(suite.split()),
                       "methods": [item + "#fixture case" for item in windows["suite_names"](suite)]}
                      for suite in windows["SUITES"]]}
        def check(**update):
            (build / "packaged.json").write_text(json.dumps({**record, **update}))
            return review["windows_evidence"](build, digest(self.zip), cases, VERSION)
        self.assertEqual(check(), sum(group["tests"] for group in record["groups"]))
        groups = record["groups"]
        first = groups[0]
        ids = first["methods"]
        for update in ({"groups": groups[:-1]}, {"startup": "incomplete"}, {"loopback": False},
                       {"version": "another"}, {"zip_sha256": "wrong"}, {"frames": {}}, {"guest_only": []},
                       {"groups": [{**first, "tests": len(ids) + 1}, *groups[1:]]},
                       {"groups": [{**first, "methods": [ids[1], *ids[1:]]}, *groups[1:]]},
                       {"groups": [{**first, "methods": ids[:-1]}, *groups[1:]]}):
            with self.subTest(update=update), self.assertRaises(SystemExit):
                check(**update)
        cases.write_bytes(b"set two")
        with self.assertRaises(SystemExit):
            check()
        cases.write_bytes(b"set one")
        results = self.root / "tests.csv"
        local = [(name, "passed") for group in groups for name in group["methods"]]
        guest = [(name, "skipped") for name in windows["GUEST_ONLY"]]

        def validate(rows):
            with results.open("w", encoding="utf-8-sig", newline="") as stream:
                writer = csv.writer(stream, delimiter=";")
                writer.writerow(("module", "suite", "test", "status"))
                for name, state in rows:
                    writer.writerow(("desktop-app", *name.split("#"), state))
            return review["windows_methods"](record, results)

        self.assertEqual(validate(local + guest), len(local))
        for rows in (local, local[:-1] + guest, local + guest + [local[0]], local + [(guest[0][0], "passed")] + guest[1:],
                     [(local[0][0] + " renamed", "passed")] + local[1:] + guest):
            with self.assertRaisesRegex(SystemExit, "Gradle results differ"):
                validate(rows)
        with self.assertRaises(ValueError):
            windows["checked_methods"](["app.lernet.desktop.WindowsConfigTest"], [guest[0][0]])
        frame.write_bytes(PNG + b"modified")
        with self.assertRaises(SystemExit):
            check()

    def test_device_index_cannot_credit_another_installation_or_repeat_a_frame(self):
        index = self.root / "device.json"
        source = self.root / "sheet.png"
        source.write_bytes(PNG)
        row = dict(file=source.name, title="Проверка", sha256=digest(source))
        def capture(name, stamp, *rows):
            index.write_text(json.dumps({"installed_sha256": stamp, "frames": rows}))
            target = self.root / name
            (target / "audit").mkdir(parents=True)
            (target / "audit/screens.csv").touch()
            return review["device_frames"](index, target, digest(self.apk))
        self.assertEqual(capture("yes", digest(self.apk), row)[0]["key"], "android/device/sheet")
        with (self.root / "yes/audit/screens.csv").open(encoding="utf-8") as file:
            recorded = list(csv.reader(file, delimiter=";"))
            self.assertEqual(recorded[0][6], digest(source))
        for name, stamp, rows in (("bad", "other", [row]), ("dup", digest(self.apk), [row, row]),
                                  ("path", digest(self.apk), [{**row, "file": "../sheet.png"}]),
                                  ("old", digest(self.apk), [{**row, "sha256": "wrong"}])):
            with self.subTest(name=name), self.assertRaises(SystemExit):
                capture(name, stamp, *rows)

    def test_device_frames_must_come_from_the_same_run_and_the_whole_suite(self):
        token = "b" * 32
        def adb(*args):
            if args[0] == "pull":
                path = Path(args[2])
                group = {"folder": "folder", "quick": "quick", "trace": "trace", "controller": "boost", "boost": "boost"}[path.name.split("-")[0]]
                self.assertIn(f"/cache/{group}-acceptance/{token}/", args[1])
                path.write_bytes(PNG)
                return ""
            self.assertEqual(args[:2], ("shell", "sha256sum"))
            return f"{hashlib.sha256(PNG).hexdigest()}  {args[2]}"
        with self.assertRaises(ValueError):
            android["collect_captures"](adb, self.root, "../invalid")
        frames = android["collect_captures"](adb, self.root, token)
        self.assertEqual(len(frames), 18)
        self.assertIn("folder-replaced.png", [f["file"] for f in frames])
        tests = SCRIPTS.parent / "app/src/androidTest/java/app/lernet"
        source = (tests / "engine/BoostLoopbackTest.kt").read_text(encoding="utf-8")
        source += (tests / "engine/GuestReserve.kt").read_text(encoding="utf-8")
        source += (tests / "ui/home/QuickPanelGuestCase.kt").read_text(encoding="utf-8")
        source += (tests / "ui/home/IdleLibraryTest.kt").read_text(encoding="utf-8")
        extra = android["collect_captures"](adb, self.root, token, android["session_gallery"]("two-hours"))
        self.assertEqual(len(extra), 4)
        self.assertEqual(source.count("panel.capture("), len(frames) + len(extra))
        for row in frames + extra:
            self.assertIn('panel.capture("' + Path(row["file"]).stem + '")', source)
        with self.assertRaises(ValueError):
            android["collect_captures"](adb, self.root, token)
        audit = {"captures": {f["file"]: f["sha256"] for f in frames}}
        index = {"frames": frames}
        self.assertTrue(android["verified_captures"](index, audit))
        self.assertFalse(android["verified_captures"]({"frames": frames[:-1]}, audit))
        self.assertFalse(android["verified_captures"](index, {}))
        full = {"captures": {f["file"]: f["sha256"] for f in frames + extra}, "boost_session": {"pace": "two-hours"}}
        self.assertFalse(android["verified_captures"](index, full))
        self.assertTrue(android["verified_captures"]({"frames": frames + extra}, full))
        self.assertFalse(android["verified_captures"]({"frames": frames + extra[:-1]}, full))
        for changed in (frames + extra + [extra[0]], frames + extra[:-1] + [extra[0]],
                        frames + extra[:-1] + [{**extra[-1], "file": "unexpected.png"}],
                        frames + extra[:-1] + [{**extra[-1], "tip": "other recording"}]):
            self.assertFalse(android["verified_captures"]({"frames": changed}, full))
        brief = {**full, "boost_session": {"pace": "short"}}
        self.assertFalse(android["verified_captures"]({"frames": frames + extra}, brief))
        frames[1]["sha256"] = "different"
        self.assertFalse(android["verified_captures"](index, audit))

    def test_final_device_gallery_requires_the_named_guest_and_complete_test_log(self):
        methods = sorted(android["expected_tests"]())
        rows = []
        for i, (suite, method) in enumerate(methods, 1):
            values = {"class": suite, "test": method, "current": i, "id": "AndroidJUnitRunner",
                      "numtests": len(methods)}
            for code in (1, 0):
                rows.extend(f"INSTRUMENTATION_STATUS: {key}={value}" for key, value in values.items())
                rows.append(f"INSTRUMENTATION_STATUS_CODE: {code}")
        log = self.root / "instrumentation.log"
        log.write_text("\n".join(rows + [f"OK ({len(methods)} tests)", "INSTRUMENTATION_CODE: -1"]), encoding="utf-8")
        gallery = [dict(file=name, title=title, tip=tip, sha256=hashlib.sha256(PNG).hexdigest())
                   for _, name, title, tip in android["device_gallery"]()]
        index = dict(installed_sha256=digest(self.apk), instrumentation_sha256=digest(log), frames=gallery)
        record = dict(version=VERSION, runner_sha256="b" * 64, installed_sha256=digest(self.apk),
                      instrumentation_sha256=digest(log), tests=len(methods), abi="x86_64", api=33,
                      captures={frame["file"]: frame["sha256"] for frame in gallery})

        def check(data, run):
            (self.root / "android-run.json").write_text(json.dumps(run), encoding="utf-8")
            return review["android_evidence"](data, self.root, digest(self.apk), VERSION)

        run, results, session = check(index, record)
        self.assertEqual(len(results), len(methods))
        self.assertIsNone(session)
        self.assertEqual(record, run)
        for changes in (dict(version="other"), dict(runner_sha256=""), dict(abi="unknown"), dict(api=30),
                        dict(tests=len(methods) - 1), dict(installed_sha256="another"), dict(captures={})):
            with self.subTest(changes=changes), self.assertRaises(SystemExit):
                check(index, {**record, **changes})
        for missing in ("instrumentation_sha256", "installed_sha256"):
            with self.assertRaises(SystemExit):
                check({key: value for key, value in index.items() if key != missing}, record)
        log.write_bytes(log.read_bytes().replace(methods[-1][1].encode(), b"different"))
        updated = dict(instrumentation_sha256=digest(log))
        with self.assertRaises(SystemExit):
            check({**index, **updated}, {**record, **updated})

    def test_guest_must_be_named_and_virtual_before_installation(self):
        self.assertTrue(android["expected_tests"]())
        properties = {"name": "LerNetReview33\nOK", "ro.kernel.qemu": "1", "ro.hardware": "ranchu",
                      "ro.product.cpu.abi": "x86_64", "ro.build.version.sdk": "33", "sys.boot_completed": "1"}
        def response(*command):
            self.assertTrue(command[:2] in (("emu", "avd"), ("shell", "getprop")))
            return properties[command[-1]]
        android["checked_guest"](response)
        for key in properties:
            with patch.dict(properties, {key: "unrelated"}), self.assertRaises(ValueError):
                android["checked_guest"](response)

    def test_read_back_the_installed_base_apk(self):
        app = "app.lernet.preview.studio"
        base = f"/data/app/~~AAA_2==/{app}-xxx-/base.apk"
        def adb(*command):
            if command[:3] == ("shell", "pm", "path"):
                return "package:" + base
            self.assertEqual(("shell", "sha256sum", base), command)
            return "a" * 64 + "  " + base
        self.assertEqual("a" * 64, android["installed_digest"](adb, app))
        with self.assertRaises(ValueError):
            android["installed_digest"](adb, "app.lernet")
        for value in ("package:/data/app/../base.apk", "package:/sdcard/base.apk",
                      "package:" + base + "\npackage:split", "package:" + base + " extra"):
            with self.assertRaises(ValueError):
                android["installed_digest"](lambda *_: value, app)

    def test_timed_boost_session_matches_the_single_test_and_every_sample(self):
        path = self.root / "boost-session.log"
        def status(code):
            pairs = {"class": android["SESSION_TEST"][0], "test": android["SESSION_TEST"][1], "current": "1",
                     "id": "AndroidJUnitRunner", "numtests": "1"}
            return "".join(f"INSTRUMENTATION_STATUS: {k}={v}\n" for k, v in pairs.items()) + f"INSTRUMENTATION_STATUS_CODE: {code}\n"
        def check(body, pace, stamp=None):
            path.write_text(body, encoding="utf-8")
            return android["session_ticks"](path, stamp or digest(path), pace)
        def output(count, step):
            ticks = []
            for n in range(1, count + 2):
                i, value = (n, n) if n <= count else (0, count)
                ticks.append(f"INSTRUMENTATION_STATUS: boostTick={i},{(n - 1) * step},{value},{value},0\n"
                             "INSTRUMENTATION_STATUS_CODE: 2\n")
            return status(1) + "".join(ticks) + status(0) + "OK (1 test)\nINSTRUMENTATION_CODE: -1\n"
        brief = output(12, 2000)
        long = output(120, 60000)
        self.assertEqual(check(brief, "short")[-1], (0, 24000, 12, 12, 0))
        self.assertEqual(check(long, "two-hours")[-1], (0, 7200000, 120, 120, 0))
        for bad in (brief, long.replace("120,120,0", "120,120,1"), long.replace("7200000", "7199900"),
                    long.replace("3,120000,3,3", "3,120000,3,2"), long.replace("2,60000,2,2", "1,60000,2,2"),
                    long.replace(android["SESSION_TEST"][1], "otherTest"), long.replace("CODE: 2", "CODE: 0", 1)):
            with self.assertRaises((ValueError, SystemExit)):
                check(bad, "two-hours")
        with self.assertRaises(ValueError):
            check(brief, "short", digest(path))

    def test_instrumentation_requires_the_full_sequence_and_exports_no_stream_text(self):
        log = self.root / "instrumentation.log"
        def event(code):
            pairs = {"class": "app.lernet.test.Example", "test": "one", "current": "1",
                     "id": "AndroidJUnitRunner", "numtests": "1", "stream": "private text"}
            return "".join(f"INSTRUMENTATION_STATUS: {k}={v}\n" for k, v in pairs.items()) + f"INSTRUMENTATION_STATUS_CODE: {code}\n"
        ending = "OK (1 test)\nINSTRUMENTATION_CODE: -1\n"
        def check(body):
            log.write_text(body)
            return review["installed_tests"](log, digest(log))
        body = event(1) + event(0) + ending
        self.assertEqual(check(body), [("app.lernet.test.Example", "one", "passed")])
        with self.assertRaises(SystemExit):
            review["installed_tests"](log, hashlib.sha256(b"other").hexdigest())
        for incomplete in (event(0) + ending, event(1) + event(-3) + ending, event(1) + event(0),
                           body.replace("numtests=1", "numtests=2"), body.replace("test=one", "test=two", 1)):
            with self.assertRaises(SystemExit):
                check(incomplete)


if __name__ == "__main__":
    unittest.main()
