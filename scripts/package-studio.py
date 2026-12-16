"""Check both isolated Studio builds and publish them into a new local directory only."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile

ROOT = Path(__file__).resolve().parents[1]
APP_ID = "app.lernet.preview.studio"
MODULES = ("desktop-app", "core-engine-shared", "core-config-shared", "core-routing")
RUNTIME = ROOT / "desktop-app/src/main/resources/runtime"


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(item) -> str:
    if isinstance(item, Path):
        with item.open("rb") as stream:
            return digest(stream)
    return hashlib.file_digest(item, "sha256").hexdigest()


def command(*args) -> str:
    result = subprocess.run(args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, check=False)
    output = result.stdout.decode("utf-8", errors="replace")
    require(result.returncode == 0, output[-1500:])
    return output


def check_network_indexes(bundle: ZipFile, prefix: str) -> None:
    for name in ("hop-geoip.idx", "hop-asn.idx"):
        disk = ROOT / "core-engine/src/main/assets" / name
        with bundle.open(prefix + name) as payload:
            require(digest(payload) == digest(disk), "Outdated network directory: " + name)


def verify_android(version: str) -> Path:
    base = ROOT / "app/build/outputs/apk/debug"
    metadata = json.loads((base / "output-metadata.json").read_text(encoding="utf-8"))
    item, = metadata["elements"]
    require(metadata["applicationId"] == APP_ID and metadata["variantName"] == "debug" and
            item["versionName"] == version and item["outputFile"] == "app-debug.apk", "Wrong APK metadata")
    apk = base / item["outputFile"]
    sdk = Path(os.environ.get("ANDROID_HOME", ROOT / "android-sdk")) / "build-tools/36.0.0"
    java = Path(os.environ["JAVA_HOME"]) / "bin/java.exe"
    signer = command(java, "-jar", sdk / "lib/apksigner.jar", "verify", "--verbose", "--print-certs", apk)
    certificate = re.findall(r"^Signer #1 certificate SHA-256 digest: ([0-9a-f]{64})", signer, re.M | re.I)
    require(len(certificate) == 1, "APK signature missing")
    badging = command(sdk / "aapt2.exe", "dump", "badging", apk)
    require(f"name='{APP_ID}'" in badging.splitlines()[0] and f"versionName='{version}'" in badging.splitlines()[0]
            and "application-label:'LerNET Студия'" in badging, "Wrong application in signed APK")
    require("minSdkVersion:'26'" in badging and "targetSdkVersion:'36'" in badging, "Unexpected SDK")
    require("application-debuggable" not in badging, "Studio APK must not accept a debugger")
    with ZipFile(apk) as bundle, ZipFile(ROOT / "core-engine/libs/libbox.aar") as aar:
        check_members(bundle)
        check_network_indexes(bundle, "assets/")
        require(bundle.getinfo("assets/hop-asn.idx").compress_type == ZIP_STORED,
                "Android must keep the paged network directory directly accessible")
        for part in bundle.namelist():
            if re.fullmatch(r"classes\d*\.dex", part):
                code = bundle.read(part)
                require(not any(marker in code for marker in (b"lernet_nav", b"lernet_diag_sample")),
                        "Screenshot hooks must not ship in the APK")
        architectures = {n.split("/")[1] for n in bundle.namelist() if n.startswith("lib/") and n.endswith("/libbox.so")}
        require(architectures == {"arm64-v8a", "x86_64"}, "Expected both Studio ABIs")
        for abi in sorted(architectures):
            with bundle.open(f"lib/{abi}/libbox.so") as installed, aar.open(f"jni/{abi}/libbox.so") as source:
                require(digest(installed) == digest(source), "Stale native library in APK " + abi)
    print("Android signature verified, certificate SHA-256", certificate[0])
    return apk


def check_members(archive: ZipFile) -> None:
    names = archive.namelist()
    require(len(names) == len(set(names)), "Duplicate entry in " + str(archive.filename))
    require(archive.testzip() is None, "Damaged ZIP member")


def verify_windows(version: str) -> dict[str, Path]:
    image = ROOT / "desktop-app/build/compose/binaries/main/app/LerNET"
    app = image / "app"
    config = (app / "LerNET.cfg").read_text(encoding="utf-8").splitlines()
    for setting in ("app.mainclass=app.lernet.desktop.MainKt", "java-options=-Dlernet.preview=true",
                    "java-options=-Dlernet.preview.channel=studio",
                    "java-options=-Djpackage.app-version=" + version.split("-")[0]):
        require(config.count(setting) == 1, "Wrong launcher option " + setting)
    for required in ("LerNET.exe", "runtime/bin/server/jvm.dll", "runtime/lib/modules"):
        require((image / required).is_file(), "Missing Windows runtime " + required)
    require("java.net.http" in (image / "runtime/release").read_text(), "Incomplete runtime")
    libraries = []
    for line in config:
        if line.startswith("app.classpath="):
            cp = line.split("=", 1)[1].replace("\\", "/").split("/")
            require(len(cp) == 2 and cp[0] == "$APPDIR" and cp[1].endswith(".jar") and
                    (app / cp[1]).is_file(), "Invalid launcher classpath entry " + line)
            libraries.append(app / cp[1])
    require(len(libraries) >= 15 and len(libraries) == len(set(libraries)), "Incomplete or repeated classpath")
    for module in MODULES:
        packaged, = (p for p in libraries if p.name.startswith(module + "-"))
        require(digest(packaged) == digest(ROOT / module / "build/libs" / (module + ".jar")),
                "Outdated module " + module)
        if module == "desktop-app":
            with ZipFile(packaged) as jar:
                check_members(jar)
                check_network_indexes(jar, "")
                require(jar.read("lernet-version.txt").decode().strip() == version, "Wrong desktop version")
                for name in ("lernet-core.exe", "lernet-protection-service.exe", "sing-box.exe", "wintun.dll", "libcronet.dll"):
                    with jar.open("runtime/" + name) as embedded:
                        stamp = digest(embedded)
                    require(stamp == digest(RUNTIME / name), "Wrong runtime " + name)
                    if name.startswith("lernet-"):
                        require(stamp == (RUNTIME / (name + ".sha256")).read_text().strip().lower(), "Bad digest " + name)
    files = {}
    for entry in image.rglob("*"):
        require(not entry.is_symlink() and entry.resolve().is_relative_to(image.resolve()), "Unexpected link in image")
        if entry.is_file():
            require(entry.suffix.lower() not in {".log", ".dmp", ".tmp", ".lock", ".db"}, "Unexpected file " + entry.name)
            files[entry.relative_to(image).as_posix()] = entry
    text = ROOT / "packaging/windows"
    files.update({"README-Windows.txt": text / "README-Studio.txt", "Start-LerNET.cmd": text / "Start-LerNET.cmd",
                  "UpdateProcesses.ps1": text / "UpdateProcesses.ps1",
                  "lernet-protection-service.exe": RUNTIME / "lernet-protection-service.exe"})
    for member in files.values():
        require(member.is_file(), "Missing file " + member.name)
    print("Windows launcher and", len(libraries), "classpath entries verified")
    return files


def package(version: str, dest: Path, check_only: bool) -> None:
    require(re.fullmatch(r"\d+\.\d+\.\d+-studio\.\d+", version), "Expected N.N.N-studio.N")
    apk = verify_android(version)
    files = verify_windows(version)
    if check_only:
        return
    dest.mkdir(parents=True, exist_ok=False)
    windows = dest / f"LerNET-Windows-{version}.zip"
    android = dest / f"LerNET-Android-{version}.apk"
    with ZipFile(windows, "x", compression=ZIP_DEFLATED, compresslevel=5) as archive:
        for name, file in sorted(files.items()):
            archive.write(file, "LerNET/" + name, compress_type=ZIP_STORED if name.endswith(".jar") else ZIP_DEFLATED)
    with ZipFile(windows) as archive:
        require(set(archive.namelist()) == {"LerNET/" + name for name in files}, "Wrong Windows archive contents")
        for name, file in files.items():
            with archive.open("LerNET/" + name) as copy:
                require(digest(copy) == digest(file), "Wrong archive member " + name)
    shutil.copyfile(apk, android)
    require(digest(android) == digest(apk), "APK copy failed")
    manifest = "".join(f"{digest(path)}  {path.name}\n" for path in (windows, android))
    (dest / "SHA256SUMS.txt").write_text(manifest, encoding="utf-8", newline="\n")
    print(manifest, end="")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("version")
    parser.add_argument("--dest", type=Path)
    parser.add_argument("--check-only", action="store_true", help="Validate the Gradle outputs without writing packages")
    args = parser.parse_args()
    package(args.version, args.dest or ROOT / "artifacts" / ("LerNET-" + args.version), args.check_only)
