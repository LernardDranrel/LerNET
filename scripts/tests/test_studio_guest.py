"""Offline tests of the Windows guest kit. No native calls or network access."""
from hashlib import sha256
from io import BytesIO
import json
from pathlib import Path
import runpy
import tempfile
import unittest
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
PACK = runpy.run_path(str(ROOT / "scripts/package-studio-guest.py"))
QA = PACK["spec"]
METHODS = PACK["workstation"]["GUEST_ONLY"]


class GuestTest(unittest.TestCase):
    def manifest(self):
        return {"schema": 1, "archive": "LerNET-Windows-1.7.0-studio.1.zip", "zip_sha256": "1" * 64,
                "issuer": QA["host_tag"]("1" * 64, "machine-a"), "methods": METHODS}

    def test_native_requires_an_explicit_different_machine_and_inspection_has_no_opt_in(self):
        check = QA["check_target"]
        check(False, None, self.manifest(), "machine-a")
        check(True, "machine-b", self.manifest(), "machine-b")
        for native, confirmation, name in [(True, "MACHINE-A", "MACHINE-A"), (True, None, "machine-b"),
                                           (False, "machine-b", "machine-b"), (True, "wrong", "machine-b")]:
            with self.subTest(native=native, confirmed=confirmation), self.assertRaises(ValueError):
                check(native, confirmation, self.manifest(), name)

    def test_payload_and_member_names_are_checked_before_extraction(self):
        valid = QA["valid_file"]
        for name in ("tests/app/lernet/desktop/WindowsConfigTest$nested.class", "lib/junit-4.13.2.jar"):
            self.assertTrue(valid(name))
        for name in ("lib/../extra.jar", "lib/evil.jar:ads", "lib/X.jar.", "tests/app/lernet/other.class",
                     "tests/app/lernet/DesktopController.class", "C:/file.jar", "lib/x\\y.jar", "/__main__.py"):
            self.assertFalse(valid(name))
        data = self.manifest()
        names = QA["SCRIPTS"] | {"tests/app/lernet/engine/LoopbackTls.class",
                                 "tests/app/lernet/desktop/WindowsConfigTest.class", "lib/junit-4.13.2.jar"}
        data["files"] = {name: sha256(b"fixture").hexdigest() for name in names}
        for change in ("none", "altered", "extra", "removed", "case"):
            target = BytesIO()
            with ZipFile(target, "w") as archive:
                archive.writestr("guest.json", json.dumps(data))
                for name in names:
                    if change == "removed" and name == "__main__.py":
                        continue
                    archive.writestr(name, b"wrong" if change == "altered" else b"fixture")
                if change in {"extra", "case"}:
                    archive.writestr("unknown.class" if change == "extra" else "__MAIN__.py", b"fixture")
            with ZipFile(target) as archive, self.subTest(change=change):
                if change == "none":
                    self.assertEqual(QA["check_kit"](archive), data)
                else:
                    with self.assertRaises(ValueError):
                        QA["check_kit"](archive)

    def test_local_tls_alone_cannot_confirm_tun_or_shutdown(self):
        local = "Loopback TLS fixture passed without TUN or route inspection."
        tunnel = "Windows routed the application HTTPS request through LerNET and received 204."
        cleanup = "The controlled route was removed after shutdown."
        check = QA["check_https"]
        check(local, False)
        check(tunnel + "\n" + cleanup, True)
        for text, native in [(local, True), (tunnel, True), (cleanup, True), (tunnel + cleanup, False)]:
            with self.assertRaises(ValueError):
                check(text, native)

    def test_receipt_requires_both_archives_all_four_methods_and_original_logs(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp)
            manifest = self.manifest()
            kit_hash = "2" * 64
            logs = {"compile.log": "", "windows.log": "".join("PASS " + m.split("#")[1] + "\n" for m in METHODS),
                    "https.log": "Windows routed the application HTTPS request through LerNET and received 204.\n"
                                 "The controlled route was removed after shutdown.\n"}
            for file, value in logs.items():
                (path / file).write_text(value, encoding="utf-8")
            receipt = {"mode": "guest", "native_tests": 4, "loopback_only": False, "tun_https_204": True,
                       "test_route_removed": True, "zip_sha256": manifest["zip_sha256"], "kit_sha256": kit_hash,
                       "methods": METHODS, "jars_from_zip": 57,
                       "logs": {name: QA["digest"](path / name) for name in logs}}
            (path / "methods.txt").write_text("\n".join(METHODS), encoding="utf-8")

            def audit(**edits):
                (path / "result.json").write_text(json.dumps({**receipt, **edits}), encoding="utf-8")
                QA["audit_guest"](manifest, kit_hash, path, 57)

            audit()
            for field, value in [("mode", "inspect"), ("loopback_only", True), ("methods", METHODS[1:]),
                                 ("kit_sha256", "9" * 64), ("zip_sha256", "3" * 64), ("jars_from_zip", 56),
                                 ("native_tests", 3), ("test_route_removed", False), ("tun_https_204", False)]:
                with self.subTest(field=field), self.assertRaises(ValueError):
                    audit(**{field: value})
            (path / "windows.log").write_text("PASS otherMethod", encoding="utf-8")
            with self.assertRaises(ValueError):
                audit()
            with self.assertRaises(ValueError):
                audit(logs={name: QA["digest"](path / name) for name in logs})
