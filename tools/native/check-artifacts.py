"""Verify the native build outputs or the actual inputs to the release packages."""

import argparse
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory
import zipfile


ROOT = Path(__file__).resolve().parents[2]
STAGE = Path(os.environ.get("LERNET_NATIVE_STAGE", ROOT / "build/v1.1.0-native")).resolve()
WINDOWS = ROOT / "desktop-app/src/main/resources/runtime"
SESSION_API = (
    "java.lang.String start(long, java.lang.String, java.lang.String)",
    "java.lang.String apply(java.lang.String, java.lang.String, long, long, java.lang.String, java.lang.String)",
    "void close()", "java.lang.String status()", "void networkChanged()",
    "void wakeExitAt(java.lang.String, java.lang.String, long, java.lang.String)",
    "void sleepExitAt(java.lang.String, java.lang.String, long, java.lang.String)",
    "void clearHistoryAt(java.lang.String, java.lang.String, long, java.lang.String)",
    "void recoverExitAt(java.lang.String, java.lang.String, long, java.lang.String)",
    "java.lang.String probeExitAt(java.lang.String, java.lang.String, long, java.lang.String, java.lang.String, long)",
)
LIBBOX_API = (
    "java.lang.String expertCapabilities()",
    "void setLerNetPhysicalNetwork(java.lang.String)",
    "io.nekohasekai.libbox.ExpertSession newExpertSession(java.lang.String, io.nekohasekai.libbox.PlatformInterface)",
)


def check_digest(path: Path) -> None:
    with path.open("rb") as binary:
        digest = hashlib.sha256()
        for block in iter(lambda: binary.read(1 << 20), b""):
            digest.update(block)
    expected = path.with_name(path.name + ".sha256").read_text(encoding="ascii").strip()
    if digest.hexdigest() != expected:
        raise SystemExit(f"Artifact hash mismatch: {path}")
    print(f"{path.name}: {expected}")


def check_contract(javap: Path, classes: Path, name: str, required: tuple[str, ...]) -> str:
    output = subprocess.check_output(
        [str(javap), "-classpath", str(classes), "io.nekohasekai.libbox." + name], text=True,
    )
    for signature in required:
        if signature not in output:
            raise SystemExit(f"Missing generated {name} signature {signature}")
    return output


def verify_android(aar: Path, output: Path, javap: Path) -> None:
    with zipfile.ZipFile(aar) as archive:
        for abi in ("arm64-v8a", "x86_64"):
            if f"jni/{abi}/libbox.so" not in archive.namelist():
                raise SystemExit(f"Missing Android ABI {abi}")
        classes = output / "expert-classes.jar"
        classes.write_bytes(archive.read("classes.jar"))
    session = check_contract(javap, classes, "ExpertSession", SESSION_API)
    libbox = check_contract(javap, classes, "Libbox", LIBBOX_API)
    (output / "expert-api.javap.txt").write_text(session + "\n" + libbox, encoding="utf-8", newline="\n")


def find_javap() -> Path:
    executable = "javap.exe" if os.name == "nt" else "javap"
    if home := os.environ.get("JAVA_HOME"):
        return Path(home) / "bin" / executable
    if tool := shutil.which(executable):
        return Path(tool)
    available = sorted((ROOT / "jdk").glob("jdk-*/bin/" + executable))
    if not available:
        raise SystemExit("Set JAVA_HOME to a JDK with javap")
    return available[-1]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--packaged", action="store_true", help="Read the files consumed by Gradle after git lfs pull")
    packaged = parser.parse_args().packaged
    windows = WINDOWS if packaged else STAGE
    aar = ROOT / "core-engine/libs/libbox.aar" if packaged else STAGE / "libbox-expert.aar"
    for name in ("sing-box.exe", "lernet-core.exe", "lernet-protection-service.exe"):
        check_digest(windows / name)
    check_digest(aar)
    if packaged:
        with TemporaryDirectory() as work:
            verify_android(aar, Path(work), find_javap())
    else:
        verify_android(aar, STAGE, find_javap())
    print("Android arm64-v8a + x86_64 and all fenced native Java APIs verified")


if __name__ == "__main__":
    main()
