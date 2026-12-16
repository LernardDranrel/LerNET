"""Prepare the matching Windows guest tests. This command never starts any network process."""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path
import re
import runpy
import socket
from zipfile import ZIP_DEFLATED, ZipFile

ROOT = Path(__file__).resolve().parents[1]
QA = ROOT / "packaging/windows/qa"
workstation = runpy.run_path(str(ROOT / "scripts/verify-studio-windows.py"))
require = workstation["require"]
digest = workstation["digest"]
spec = runpy.run_path(str(QA / "studio-guest.py"))


def payload(libraries: list[Path]) -> dict[str, Path]:
    classes = libraries[0]
    files = {"__main__.py": QA / "studio-guest.py"}
    for name in ("StudioGuestChecks.java", "VerifyWindowsTun.java", "verify-release-tun.py"):
        files[name] = QA / name
    for name in ("desktop/WindowsConfigTest", "engine/LoopbackTls"):
        base = classes / "app/lernet" / name
        for path in [base.with_suffix(".class"), *sorted(base.parent.glob(base.name + "$*.class"))]:
            require(path.is_file() and not path.is_symlink(), "Missing fixture " + path.name)
            files["tests/" + path.relative_to(classes).as_posix()] = path
    for jar in libraries[1:]:
        key = "lib/" + jar.name
        require(key not in files and jar.is_file(), "Missing or duplicate test library " + jar.name)
        files[key] = jar
    require(all(spec["valid_file"](name) for name in files), "Unexpected fixture name")
    return files


def prepare(windows: Path, out: Path) -> Path:
    require(not windows.is_symlink(), "Use the original Windows ZIP")
    windows = windows.resolve(strict=True)
    require(re.fullmatch(spec["WINDOWS"], windows.name), "Expected an isolated Studio archive")
    require(not out.resolve().is_relative_to(windows.parent), "Keep QA separate from the Studio installation files")
    stamp = digest(windows)
    lines = (windows.parent / "SHA256SUMS.txt").read_text(encoding="utf-8-sig").splitlines()
    require([line for line in lines if line.endswith(" " + windows.name)] == [f"{stamp}  {windows.name}"],
            "Studio ZIP and SHA256SUMS disagree")
    with ZipFile(windows) as archive:
        spec["packaged_jars"](archive)
    tests = workstation["GUEST_ONLY"]
    require(len(tests) == 4 and len(set(tests)) == 4 and all(s.startswith(spec["SUITE"] + "#") for s in tests),
            "Review the guest-only selection")
    sources = payload(workstation["test_libraries"]())
    hashes = {name: digest(path) for name, path in sources.items()}
    manifest = {"schema": 1, "archive": windows.name, "zip_sha256": stamp,
                "issuer": spec["host_tag"](stamp, socket.gethostname()), "methods": tests, "files": hashes}
    out.mkdir(parents=True, exist_ok=False)
    kit = out / (windows.stem + "-guest-tests.zip")
    with ZipFile(kit, "x", ZIP_DEFLATED, compresslevel=2) as bundle:
        bundle.writestr("guest.json", json.dumps(manifest, sort_keys=True, indent=2))
        for name, path in sorted(sources.items()):
            data = path.read_bytes()
            require(hashlib.sha256(data).hexdigest() == hashes[name], "Rebuild after compilation has finished")
            bundle.writestr(name, data)
    with ZipFile(kit) as bundle:
        require(spec["check_kit"](bundle) == manifest, "Guest assets changed")
    require(digest(windows) == stamp, "Studio ZIP changed during preparation")
    receipt = f"{digest(kit)}  {kit.name}\n{stamp}  {windows.name}\n"
    (out / "SHA256SUMS.txt").write_text(receipt, encoding="utf-8")
    print(receipt)
    return kit


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--windows", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    args = parser.parse_args()
    prepare(args.windows, args.out)
