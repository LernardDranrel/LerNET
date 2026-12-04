"""Reproduce the accepted Windows image and verify every file before packaging it."""
import hashlib
import json
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path, PurePosixPath
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

root = Path(__file__).resolve().parent
manifest = json.loads((root / "windows-files.json").read_bytes())

def sha(path):
    with path.open("rb") as file:
        return hashlib.file_digest(file, "sha256").hexdigest()

def verify(image, installed=False):
    if not installed:
        assert {f.relative_to(image).as_posix() for f in image.rglob("*") if f.is_file()} == set(manifest)
    for name, expected in manifest.items():
        assert sha(image / name) == expected, name
    print("Verified", len(manifest), "files of the accepted release payload", flush=True)

if sys.argv[1] == "installed":
    verify(Path(sys.argv[2]), installed=True)
    sys.exit(0)

source, image, dest = map(Path, sys.argv[1:])
assert sha(source) == "ce5092ecfcae7b5a321a71b5f85d58ff80f9df09408cc8d479a47ab3ee3ef1d7"
image.mkdir(parents=True, exist_ok=False)
with ZipFile(source) as bundle:
    for info in bundle.infolist():
        p = PurePosixPath(info.filename.replace(chr(92), "/"))
        assert p.parts[:1] == ("LerNET",) and ".." not in p.parts and ":" not in info.filename
        out = image.joinpath(*p.parts[1:])
        if info.is_dir() or info.filename.endswith(chr(92)):
            out.mkdir(parents=True, exist_ok=True)
            continue
        out.parent.mkdir(parents=True,exist_ok=True)
        with bundle.open(info) as inp, out.open("wb") as file:
            shutil.copyfileobj(inp,file)
for row in json.loads((root / "windows-patches.json").read_bytes()):
    old, new = image / row["original"], image / row["target"]
    assert old.is_relative_to(image) and new.is_relative_to(image) and row["target"] in manifest
    assert sha(old) == row["original_sha"]
    with tempfile.TemporaryDirectory(dir=image.parent) as tmp:
        tmp = Path(tmp)
        file = tmp / "payload.bin"
        shutil.copyfile(old,file)
        subprocess.run(["git","init","-q"], cwd=tmp, check=True)
        subprocess.run(["git","-c","core.autocrlf=false","apply","--binary","-p2",root/row["patch"]], cwd=tmp, check=True)
        assert sha(file) == manifest[row["target"]] == row["target_sha"], row["target"]
        if new != old:
            assert not new.exists()
            old.unlink()
        file.replace(new)
verify(image)
dest.parent.mkdir(parents=True,exist_ok=True)
with ZipFile(dest,"w") as archive:
    for name in sorted(manifest):
        info = ZipInfo("LerNET/" + name, date_time=(2026,12,4,0,0,0))
        info.create_system = 0
        info.external_attr = 0x20
        info.compress_type = ZIP_DEFLATED
        archive.writestr(info, (image / name).read_bytes(), compresslevel=6)
with ZipFile(dest) as bundle:
    assert {n.removeprefix("LerNET/") for n in bundle.namelist()} == set(manifest)
    for name, expected in manifest.items():
        with bundle.open("LerNET/" + name) as f:
            assert hashlib.file_digest(f,"sha256").hexdigest() == expected, name
print(dest.name, sha(dest), flush=True)
