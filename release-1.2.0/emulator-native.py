"""Use the published APK bytecode, resources and manifests for both sides of the x86 emulator upgrade."""
import hashlib
import sys
import zipfile
from pathlib import Path

previous, current, fixture, target = map(Path, sys.argv[1:])
with zipfile.ZipFile(fixture) as z:
    native = {n.rsplit("/", 1)[1]: z.read(n) for n in z.namelist() if n.startswith("lib/x86_64/") and n.endswith(".so")}
assert "libbox.so" in native, "Expected native emulator fixture from v1.1.12"
baseline = {}
for label, package in (("previous", previous), ("current", current)):
    with zipfile.ZipFile(package) as source, zipfile.ZipFile(target / (label + ".raw.apk"), "w") as out:
        arm = {n.rsplit("/", 1)[1]: hashlib.sha256(source.read(n)).digest() for n in source.namelist()
               if n.startswith("lib/arm64-v8a/") and n.endswith(".so")}
        if label == "previous":
            baseline = arm
        assert baseline == arm, "Build matching x86 libraries before running the upgrade with changed native code"
        assert arm.keys() <= native.keys()
        for entry in source.infolist():
            path = entry.filename
            if path.startswith("lib/") or (path.startswith("META-INF/") and path.upper().endswith((".RSA", ".DSA", ".EC", ".SF", "MANIFEST.MF"))):
                continue
            out.writestr(entry, source.read(entry))
        for name in sorted(arm):
            out.writestr("lib/x86_64/" + name, native[name], compress_type=zipfile.ZIP_STORED)
