"""Inspect the two matching Studio archives. Native mode belongs on a disposable Windows guest only."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import socket
import subprocess
import sys
from zipfile import ZipFile

WINDOWS = r"LerNET-Windows-\d+\.\d+\.\d+-studio\.\d+\.zip"
SUITE = "app.lernet.desktop.WindowsConfigTest"
STATIC = ("processDiscoveryIsEnabledOnlyForTun", "windowsTunUsesWindowsAdapterAndProcessRules")
SCRIPTS = {"__main__.py", "StudioGuestChecks.java", "VerifyWindowsTun.java", "verify-release-tun.py"}
CONFIG = "LerNET/app/LerNET.cfg"


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(path: Path) -> str:
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def host_tag(stamp: str, host: str) -> str:
    # Accidental-use guard only. No hostname is written in plain text or included in the test result.
    return hashlib.sha256((stamp + "\n" + host.casefold()).encode()).hexdigest()


def valid_file(name: str) -> bool:
    return name in SCRIPTS or bool(re.fullmatch(
        r"lib/[a-zA-Z0-9][a-zA-Z0-9_.+-]*\.jar|"
        r"tests/app/lernet/(desktop/WindowsConfigTest|engine/LoopbackTls)(\$[a-zA-Z0-9_$]+)?\.class", name))


def check_kit(kit: ZipFile) -> dict:
    data = json.loads(kit.read("guest.json"))
    require(data["schema"] == 1 and re.fullmatch(WINDOWS, data["archive"]), "Wrong guest bundle version")
    require(all(re.fullmatch("[0-9a-f]{64}", data[key]) for key in ("zip_sha256", "issuer")), "Invalid fingerprint")
    require(len(data["methods"]) == 4 and len(set(data["methods"])) == 4 and
            all(re.fullmatch(re.escape(SUITE) + r"#[a-zA-Z0-9_]+", item) for item in data["methods"]),
            "Unexpected guest test names")
    expected = data["files"]
    require(SCRIPTS <= expected.keys() and "tests/app/lernet/desktop/WindowsConfigTest.class" in expected
            and "tests/app/lernet/engine/LoopbackTls.class" in expected, "Missing companion files")
    names = kit.namelist()
    require(len(names) == len({n.casefold() for n in names}) and set(names) == expected.keys() | {"guest.json"},
            "Unexpected or repeated guest files")
    for name, value in expected.items():
        require(valid_file(name) and hashlib.sha256(kit.read(name)).hexdigest() == value, "Incorrect guest payload")
    return data


def packaged_jars(archive: ZipFile) -> list[str]:
    names = archive.namelist()
    require(len(names) == len({n.casefold() for n in names}), "Duplicate image paths")
    config = archive.read(CONFIG).decode("utf-8").splitlines()
    for flag in ("java-options=-Dlernet.preview=true", "java-options=-Dlernet.preview.channel=studio",
                 "app.mainclass=app.lernet.desktop.MainKt"):
        require(config.count(flag) == 1, "The image is not the isolated Studio")
    jars = []
    for line in config:
        if not line.startswith("app.classpath="):
            continue
        path = line.partition("=")[2].replace("\\", "/")
        require(re.fullmatch(r"\$APPDIR/[a-zA-Z0-9][a-zA-Z0-9_.+-]*\.jar", path), "Invalid packaged classpath")
        jar = "LerNET/app/" + path.split("/")[1]
        require(jar in names and jar not in jars, "Missing or duplicate packaged JAR")
        jars.append(jar)
    require(len(jars) >= 15, "Incomplete application classpath")
    for module in ("desktop-app", "core-engine-shared", "core-config-shared", "core-routing"):
        require(sum(Path(name).name.startswith(module + "-") for name in jars) == 1, "Wrong packaged module " + module)
    return jars


def check_target(native: bool, confirmed: str | None, manifest: dict, host: str):
    if native:
        require(bool(host) and confirmed == host, "Type the disposable Windows guest name after --disposable-windows")
        require(host_tag(manifest["zip_sha256"], host) != manifest["issuer"],
                "Native checks are forbidden on the computer that prepared the kit")
    else:
        require(confirmed is None, "Use inspect without a computer name")


def extract(archive: ZipFile, names, work: Path) -> list[Path]:
    paths = []
    for name in names:
        dest = work / name
        require(dest.resolve().is_relative_to(work), "Unexpected file location")
        dest.parent.mkdir(parents=True, exist_ok=True)
        with dest.open("xb") as stream:
            stream.write(archive.read(name))
        paths.append(dest)
    return paths


def isolated(work: Path) -> dict[str, str]:
    env = os.environ.copy()
    for key in ("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "CLASSPATH", "PYTHONPATH", "PYTHONHOME"):
        env.pop(key, None)
    for key in ("APPDATA", "LOCALAPPDATA", "USERPROFILE", "TEMP", "TMP"):
        path = work / key
        path.mkdir()
        env[key] = str(path)
    return env


def run(cmd, work: Path, env, name: str, timeout: int | None):
    log = work / (name + ".log")
    with log.open("xb") as stream:
        result = subprocess.run(cmd, cwd=work, env=env, stdout=stream, stderr=subprocess.STDOUT,
                                creationflags=subprocess.CREATE_NO_WINDOW, timeout=timeout)
    require(result.returncode == 0, "Failed, inspect " + str(log))
    text = log.read_text(encoding="utf-8", errors="replace")
    require("Exception in thread" not in text, "Unexpected exception in " + str(log))
    return text


def java_checks(jdk: Path, work: Path, jars: list[Path], methods: list[str], native: bool, env):
    classes = work / "runner"
    classes.mkdir()
    entries = [*jars, work / "tests", *sorted((work / "lib").glob("*.jar")), classes]
    require(all(p.exists() and not re.search(r'[";\r\n]', str(p)) for p in entries), "Invalid classpath")
    cp = work / "classpath.args"
    cp.write_text('-cp\n"' + ";".join(p.as_posix() for p in entries) + '"\n', encoding="utf-8")
    args = "@" + str(cp)
    run([jdk / "bin/javac.exe", "-encoding", "UTF-8", "-proc:none", args, "-d", classes, "StudioGuestChecks.java"],
        work, env, "compile", 60)
    test_report = work / "methods.txt"
    java = [jdk / "bin/java.exe", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
            "-Duser.home=" + env["USERPROFILE"], "-Djava.io.tmpdir=" + env["TEMP"],
            "-Dlernet.preview=true", "-Dlernet.preview.channel=studio",
            "-Dlernet.nativeIntegration=" + str(native).lower(), "-Xmx768m", args, "StudioGuestChecks"]
    mode = "guest" if native else "inspect"
    run([*java, mode, jars[0].parent, test_report, *(name.split("#")[1] for name in methods)],
        work, env, "windows", 360)
    require(test_report.read_text(encoding="utf-8").splitlines() == methods, "Test selection changed")


def test_fixture(jdk: Path, work: Path, native: bool, env):
    cmd = [sys.executable, "-I", "-B", "-X", "utf8", work / "verify-release-tun.py", work / "LerNET", jdk]
    if not native:
        cmd.append("--loopback")
    # The native verifier owns the core and its shutdown. Its own subprocesses have deadlines.
    output = run(cmd, work, env, "https", None if native else 140)
    check_https(output, native)


def check_https(text: str, native: bool):
    if native:
        require("Windows routed the application HTTPS request through LerNET and received 204." in text and
                "The controlled route was removed after shutdown." in text, "Incomplete TUN evidence")
    else:
        require("Loopback TLS fixture passed without TUN or route inspection." in text, "Missing local TLS result")


def audit_guest(manifest: dict, kit_hash: str, work: Path, jar_count: int):
    result = json.loads((work / "result.json").read_text(encoding="utf-8"))
    require(result["mode"] == "guest" and result["native_tests"] == 4 and result["loopback_only"] is False
            and result["tun_https_204"] is True and result["test_route_removed"] is True, "Not a complete guest run")
    require(result["zip_sha256"] == manifest["zip_sha256"] and result["kit_sha256"] == kit_hash and
            result["jars_from_zip"] == jar_count, "Guest results refer to another build")
    names = (work / "methods.txt").read_text(encoding="utf-8").splitlines()
    require(names == result["methods"] == manifest["methods"], "Guest test list changed")
    logs = {"windows.log", "https.log", "compile.log"}
    require(logs == result["logs"].keys(), "Missing or unexpected log")
    for filename in logs:
        require(digest(work / filename) == result["logs"][filename], "Guest log changed")
    java = (work / "windows.log").read_text(encoding="utf-8")
    passed = [SUITE + "#" + line.removeprefix("PASS ") for line in java.splitlines() if line.startswith("PASS ")]
    require(names == passed, "Incomplete guest JVM evidence")
    check_https((work / "https.log").read_text(encoding="utf-8"), True)


def verify(args, kit_path: Path):
    windows = args.windows.resolve(strict=True)
    work = args.work.resolve()
    native = args.mode == "guest"
    kit_hash = digest(kit_path)
    with ZipFile(kit_path) as kit:
        manifest = check_kit(kit)
        check_target(native, args.disposable_windows, manifest, socket.gethostname())
        require(windows.name == manifest["archive"] and digest(windows) == manifest["zip_sha256"],
                "Use the exact original Studio ZIP for this kit")
        with ZipFile(windows) as app:
            names = packaged_jars(app)
            if args.mode == "audit":
                audit_guest(manifest, kit_hash, work, len(names))
                print("Guest test list, package hashes and TUN logs match.")
                return
            require(sys.platform == "win32", "Windows required")
            jdk = Path(os.environ["JAVA_HOME"]).resolve(strict=True)
            require(not work.exists(), "Use a fresh work directory")
            if native:
                import ctypes
                require(ctypes.windll.shell32.IsUserAnAdmin(), "Administrator privileges are required in the disposable guest")
            work.mkdir(parents=True, exist_ok=False)
            extract(kit, manifest["files"], work)
            jars = extract(app, names, work)
    env = isolated(work)
    methods = manifest["methods"] if native else [SUITE + "#" + method for method in STATIC]
    java_checks(jdk, work, jars, methods, native, env)
    test_fixture(jdk, work, native, env)
    require(digest(kit_path) == kit_hash and digest(windows) == manifest["zip_sha256"], "Inputs changed during verification")
    evidence = {"mode": args.mode, "zip_sha256": manifest["zip_sha256"], "kit_sha256": kit_hash,
                "methods": methods, "jars_from_zip": len(jars), "native_tests": len(methods) if native else 0,
                "loopback_only": not native, "tun_https_204": native, "test_route_removed": native,
                "logs": {f.name: digest(f) for f in work.glob("*.log")}}
    with (work / "result.json").open("x", encoding="utf-8") as report:
        json.dump(evidence, report, indent=2)
    if native:
        audit_guest(manifest, kit_hash, work, len(jars))
    print("Native checks and TUN passed." if native else "Inspection passed. Native tests and TUN NOT run.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("inspect", "guest", "audit"))
    parser.add_argument("--windows", type=Path, required=True, help="Original LerNET Studio ZIP")
    parser.add_argument("--work", type=Path, required=True, help="Fresh directory for a run or the returned evidence directory for audit")
    parser.add_argument("--disposable-windows", help="Guest mode only. Name of a dedicated disposable test Windows machine")
    verify(parser.parse_args(), Path(sys.argv[0]).resolve(strict=True))
