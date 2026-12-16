"""Verify the Studio ZIP with its own launcher, app classes and runtime resources.

Intended for a Windows workstation. This entry point never starts a VPN, runs
a network core, enables the native integration tests or uses a real library.
"""
from __future__ import annotations

import argparse
import csv
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import subprocess
import sys
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "scripts"
packager = runpy.run_path(str(SCRIPT / "package-studio.py"))
require = packager["require"]
digest = packager["digest"]
# Use separate JVMs for the larger Skia scenes. All groups use synthetic fixtures.
SUITES = (
    "StudioIsolationTest DesktopImportTest DesktopSubscriptionImportTest DesktopArchiveImportTest "
    "DesktopTransferTest WindowsConsentTest WindowsSessionConsentTest WindowsExpertConsentTest "
    "WindowsWorkspaceConsentTest ConfigListDragTest LibraryGestureTest SignInResumeTest DesktopExpertStartGateTest",
    "DesktopHomeV3RenderTest DesktopHomeControlTest DesktopBoostReportTest DesktopBoostGraphTest "
    "DesktopStatesRenderTest DesktopStatesLibraryTest DesktopStatesJournalTest DesktopStatesWorkspaceTest "
    "ConnectionTapeRenderTest TrayChromeTest TrayRenderTest",
    "DesktopBasicV2RenderTest DesktopBranchInteractionTest DesktopBranchTransferTest DesktopBoostInteractionTest "
    "DesktopFileInteractionTest DesktopFolderInteractionTest DesktopModeInteractionTest StudioInteractionTest "
    "StudioBranchTest StudioProgramsTest StudioNetworkRuleTest StudioPcbSearchTest StudioRouteValueTest "
    "StudioSiteTest StudioTraceTest PaneInteractionTest DialogDecisionTest",
    "LightGuideRenderTest LightGuideSettingsTest LightGuideQuickTest SvetovodRenderTest "
    "NetworkObservationRenderTest DesktopNetworkConsentTest DesktopReportInteractionTest",
    "expert.ExpertHealthSettingsTest expert.ExpertWorkspaceRenderTest expert.ExpertOffscreenTest "
    "expert.ExpertBoardRenderTest expert.ExpertExternalRenderTest expert.ExpertTrafficRenderTest "
    "expert.ExpertChannelRenderTest expert.ExpertExitsRenderTest expert.ExpertWorkspaceRenderActionsTest "
    "expert.ExpertBranchRenderTest",
    "expert.DesktopExpertV2Test DesktopDocumentTest DesktopDescriptionTest JournalExportTest ExpertJournalWriteTest",
    "WindowsExpertProtectionTest protection.SimpleTunnelGuardTest WindowsSimpleRestorationTest "
    "WindowsExpertBackendTest WindowsExpertStatusTest WindowsExpertOutputTest win32.WindowsBindingsTest",
    "ProfileEditorInputTest ProfileCertificateInputTest ProfileCopyInputTest ProfileDnsInputTest DesktopUpdatesTest "
    "DesktopQrTest SettingSearchTest UserClipboardTest WorkspaceGeometryTest RouteCanvasTransformTest "
    "app.lernet.ui.controls.ExpertFrameSpecTest app.lernet.ui.controls.NetworkLeverTravelTest",
    "BasicBlockRuleTest CaptureRouteDiagnosticsTest DesktopConnectionNetworksTest DesktopConnectionTest "
    "DesktopReserveRevisionTest DesktopProbeOverlapTest DesktopBoostPollTest DesktopQuickSwitchTest "
    "DesktopPortableRulesTest DesktopInstanceTest DesktopLibraryFilesTest DesktopParityDefaultsTest "
    "DesktopResilienceTest DesktopRouteTreeTest DesktopRouteWriteTest DesktopStoreLegacyTest "
    "DesktopSubscriptionsTest ImportMessageTest LibraryChangeTest ProbeDiagnosticsTest RecoveryTimerTest "
    "SimpleRecoveryTest TlsHandshakeSettingsTest",
    "expert.ExpertLifecycleValuesTest expert.ExpertPolicyEditingTest expert.ExpertSimulationFactsTest "
    "expert.LiveTrafficValuesTest ExpertControlClientTest ExpertDraftPersistenceProjectionTest "
    "ExpertUnderlayRecoveryTest protection.ProtectionControlProcessTest WindowsAdapterInventoryTest "
    "WindowsAutostartTest WindowsConfigTest WindowsControlSecretTest WindowsExpertPreflightTest "
    "WindowsPhysicalNetworkTest WindowsProbeWorkerTest WindowsRouteInspectorTest WindowsSubscriptionReplayTest "
    "WindowsTraceTest WindowsUpdateShutdownTest",
    "observation.ClientObservationContextTest observation.ObservationExternalIpTest "
    "observation.ObservationIconPolicyTest observation.ObservationSnapshotHistoryTest "
    "observation.WindowsNetworkObservationTest observation.WindowsObservationEventsTest "
    "observation.WindowsObservationPowerShellTest observation.WindowsObservationProjectionTest "
    "observation.WindowsObservationTraceTest observation.WindowsWlanTextTest",
)
GUEST_ONLY = sorted("app.lernet.desktop.WindowsConfigTest#" + name for name in (
    "preflightMeasuresHttpThroughOutboundBeforeTunStarts",
    "readsLiveConnectionsApiFromBundledCore",
    "launchesLocalProxyAndStops",
    "bundledCoreAcceptsWindowsTunWithProcessRules",
))


def suite_names(group: str) -> list[str]:
    return [s if s.startswith("app.lernet.") else "app.lernet.desktop." + s for s in group.split()]


def checked_methods(suites: list[str], methods: list[str]) -> list[str]:
    require(isinstance(methods, list) and all(isinstance(m, str) and m.isprintable() and
            m.count("#") == 1 and m.split("#")[1].strip() for m in methods), "Invalid packaged test identifier")
    require(len(set(suites)) == len(suites) and len(set(methods)) == len(methods) and
            {m.split("#")[0] for m in methods} == set(suites) and not set(GUEST_ONLY).intersection(methods),
            "Missing suite, duplicate or guest-only method in workstation results")
    return methods



def unpack(packages: Path, version: str, work: Path) -> tuple[Path, str]:
    require(re.fullmatch(r"\d+\.\d+\.\d+-studio\.\d+", version), "Expected N.N.N-studio.N")
    packages = packages.resolve(strict=True)
    windows = packages / f"LerNET-Windows-{version}.zip"
    require(windows.is_file() and not windows.is_symlink(), "Use the original ZIP")
    stamp = digest(windows)
    lines = (packages / "SHA256SUMS.txt").read_text(encoding="utf-8-sig").splitlines()
    require([line for line in lines if line.endswith("  " + windows.name)] == [f"{stamp}  {windows.name}"],
            "The ZIP does not match the manifest")
    files = packager["verify_windows"](version)
    require(not work.is_relative_to(packages), "Keep test artifacts out of the installation package")
    work.mkdir(parents=True, exist_ok=False)
    image = work / "LerNET"
    with ZipFile(windows) as archive:
        packager["check_members"](archive)
        require(set(archive.namelist()) == {"LerNET/" + name for name in files}, "Unexpected Windows image")
        # Only the names already present in the local, checked build are used for extraction.
        for name, original in files.items():
            dest = image / name
            require(dest.resolve().is_relative_to(image), "Unexpected destination")
            dest.parent.mkdir(parents=True, exist_ok=True)
            with archive.open("LerNET/" + name) as source, dest.open("xb") as target:
                shutil.copyfileobj(source, target)
            require(digest(dest) == digest(original), "Package differs from this build: " + name)
    require(digest(windows) == stamp, "ZIP changed during extraction")
    return image, stamp


def isolated(work: Path) -> dict[str, str]:
    env = os.environ.copy()
    for name in ("_JAVA_OPTIONS", "JDK_JAVA_OPTIONS", "CLASSPATH", "JAVA_TOOL_OPTIONS"):
        env.pop(name, None)
    for name in ("APPDATA", "LOCALAPPDATA", "TEMP", "TMP", "USERPROFILE"):
        directory = work / name
        directory.mkdir()
        env[name] = str(directory)
    return env


def run(cmd, env, cwd: Path, log: Path, timeout: int) -> str:
    startup = subprocess.STARTUPINFO()
    startup.dwFlags |= subprocess.STARTF_USESHOWWINDOW
    startup.wShowWindow = subprocess.SW_HIDE
    with log.open("xb") as stream:
        result = subprocess.run(cmd, stdout=stream, stderr=subprocess.STDOUT, cwd=cwd,
                                env=env, timeout=timeout, startupinfo=startup)
    require(result.returncode == 0, f"Exit {result.returncode}. Inspect {log}")
    return log.read_text(encoding="utf-8", errors="replace")


def launcher(image: Path, work: Path, env: dict[str, str]) -> None:
    marker = work / "startup-ready.txt"
    run([image / "LerNET.exe", "--verify-startup=" + str(marker)], env, image, work / "startup.log", 90)
    require(marker.read_text() == "ready" and not list(work.glob(".lernet-startup-*")),
            "The application did not complete and close the offline window")
    print("Bundled runtime completed a clean first launch", flush=True)


def classpath(app_dir: Path) -> list[Path]:
    cfg = (app_dir / "LerNET.cfg").read_text(encoding="utf-8").splitlines()
    entries = [Path(line.split("=", 1)[1].replace("$APPDIR", str(app_dir))) for line in cfg
               if line.startswith("app.classpath=")]
    require(len(entries) >= 15 and all(path.is_file() and path.parent == app_dir for path in entries),
            "Incomplete packaged classpath")
    return entries


def java_args(work: Path, name: str, paths: list[Path]) -> str:
    for path in paths:
        require(path.exists() and not re.search(r'[";\r\n]', str(path)), "Invalid classpath element")
    args_file = work / (name + ".args")
    args_file.write_text('-cp\n"' + ";".join(p.as_posix() for p in paths) + '"\n', encoding="utf-8")
    return "@" + str(args_file)


def test_libraries() -> list[Path]:
    desktop = ROOT / "desktop-app/build"
    test = desktop / "classes/kotlin/test"
    require(test.is_dir(), "Compile the Studio desktop tests first")
    source = desktop / "studio/test-libraries.txt"
    require(source.is_file(), "Run :desktop-app:studioTestLibraries first")
    libraries = [Path(line) for line in source.read_text(encoding="utf-8").splitlines()]
    require(libraries and all(p.is_file() and p.suffix == ".jar" and not p.name.startswith(packager["MODULES"])
                              for p in libraries), "Expected test-only libraries")
    return [test, *libraries]


def boost_result(sample: str, second: int):
    """Independent expectations for the ten synthetic traces from StudioLinkCases."""
    if sample == "normal":
        return "OBSERVE", (20 * second, 0, 0)
    if sample == "idle":
        return "OBSERVE", (0, 0, 0)
    ignored = {"udp": "UDP_443", "other": "OTHER_PORT", "unknown": "NO_DOMAIN"}
    if sample in ignored:
        return ignored[sample], (0, 0, 0)
    if sample == "single":
        return ("OBSERVE", (0, 1, 0)) if second >= 4 else ("PENDING", (0, 0, 1))
    # Attempts start one second apart and each needs four seconds of observed silence.
    if second < 4:
        return "PENDING", (0, 0, 2 if second else 1)
    if second == 4:
        return "PENDING", (0, 1, 1)
    return {
        "repeat": ("CHECK", (0, 2, 0)), "split": ("OBSERVE", (0, 2, 0)),
        "late": ("OBSERVE", (1, 1, 0)), "gap": ("INTERRUPTED", (0, 1, 0)),
    }[sample]


def case_matrix(include_boost=True):
    """Exact set of inputs the offline controls can select, with expected outputs."""
    entries = {}
    for age in ("-1", "2", "20"):
        for reserved in ("0", "1"):
            for sample in ("unproven", "failed", "core", "again"):
                if age == "-1":
                    decision = "WAIT_FOR_NETWORK"
                elif age == "20" and reserved == "1" and sample in ("failed", "again"):
                    decision = "SWITCH_NOW"
                else:
                    decision = "RETRY_SAME" if sample in ("core", "again") else "HOLD"
                entries["decision", sample, age, reserved] = decision, None
    for sample, size in (("idle", 0), ("small", 120), ("silent", 2048), ("replied", 2048)):
        for t in range(13):
            due = sample == "silent" and t >= 8
            reply = int(sample == "replied" and t >= 3)
            entries["timer", sample, str(t), "0"] = ("SILENCE" if due else "NONE"), f"{size} / {reply}"
    if include_boost:
        for sample in ("normal", "single", "repeat", "split", "late", "udp", "other", "unknown", "gap", "idle"):
            for t in range(7):
                state, counts = boost_result(sample, t)
                entries["boost", sample, str(t), "0"] = state, " / ".join(map(str, counts))
    return entries


def checked_cases(path: Path, legacy=False):
    with path.open(encoding="utf-8-sig", newline="") as file:
        source = csv.DictReader(file, delimiter=";")
        require(source.fieldnames == "kind sample seconds alternative result message".split(), "Unexpected case columns")
        cases = list(source)
    expected = case_matrix(include_boost=not legacy or any(item["kind"] == "boost" for item in cases))
    for item in cases:
        key = tuple(item[field] for field in ("kind", "sample", "seconds", "alternative"))
        require(None not in item and key in expected, "Unknown or repeated scenario")
        result, details = expected.pop(key)
        require(item["result"] == result and (item["message"] or "").strip(), f"Unexpected result for {key}")
        require(details is None or item["message"] == details, f"Unexpected measurements for {key}")
    require(not expected, "Missing health scenarios. Regenerate link-cases.csv using StudioLinkCases.java.")
    return cases


def run_suites(jdk: Path, work: Path, env, java: list, app_dir: Path, jars: list[Path], libraries: list[Path]) -> list[dict]:
    classes = work / "test-runner"
    classes.mkdir()
    tests = [*jars, *libraries]
    run([jdk / "bin/javac.exe", "-encoding", "UTF-8", "-proc:none", java_args(work, "test-compile", tests),
         "-d", classes, SCRIPT / "StudioWindowsTests.java"], env, work, work / "test-compile.log", 90)
    runner = [*java, "-Xmx1g", "-Dskiko.library.path=" + str(app_dir), java_args(work, "test", [*tests, classes]),
              "StudioWindowsTests"]
    groups = []
    for i, batch in enumerate(SUITES, 1):
        suites = suite_names(batch)
        log = work / f"group-{i}.log"
        report = work / f"group-{i}.txt"
        exclude = ["--exclude=" + item for item in GUEST_ONLY if item.split("#")[0] in suites]
        output = run([*runner, report, *suites, *exclude], env, work, log, 1200)
        require(not re.search(r"Exception in thread|UNCAUGHT|FAILURES!!!", output), f"Check {log}")
        methods = checked_methods(suites, report.read_text(encoding="utf-8").splitlines())
        groups.append({"tests": len(methods), "classes": suites, "methods": methods})
        print("Group", i, "passed", len(methods), flush=True)
    return groups


def check(args) -> None:
    require(sys.platform == "win32", "Run on Windows")
    jdk = Path(os.environ["JAVA_HOME"]).resolve(strict=True)
    work = args.work.resolve()
    libraries = test_libraries()
    image, stamp = unpack(args.packages, args.version, work)
    env = isolated(work)
    launcher(image, work, env)
    app_dir = image / "app"
    jars = classpath(app_dir)
    java = [jdk / "bin/java.exe", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
            "-Duser.home=" + env["USERPROFILE"], "-Djava.io.tmpdir=" + env["TEMP"],
            "-Dlernet.preview=true", "-Dlernet.preview.channel=studio", "-Dlernet.nativeIntegration=false"]
    run([sys.executable, ROOT / "packaging/windows/qa/verify-release-tun.py", image, jdk, "--loopback"],
        env, work, work / "loopback.log", 130)
    classes = work / "fixtures"
    classes.mkdir()
    run([jdk / "bin/javac.exe", "-encoding", "UTF-8", "-proc:none", java_args(work, "compile", jars),
         "-d", classes, SCRIPT / "StudioLinkCases.java", SCRIPT / "StudioTransfer.java"],
        env, work, work / "compile.log", 90)
    helper = [*java, "-Xmx192m", java_args(work, "helper", [*jars, classes])]
    cases = work / "link-cases.csv"
    run([*helper, "StudioLinkCases", cases], env, work, work / "decisions.log", 30)
    decisions = checked_cases(cases)
    outgoing = work / "Windows-to-Android.lernet.json"
    run([*helper, "StudioTransfer", "out", outgoing], env, work, work / "out.log", 60)
    if args.android_export:
        run([*helper, "StudioTransfer", "back", args.android_export.resolve(strict=True)],
            env, work, work / "back.log", 60)
    print(f"Local TLS, {len(decisions)} decisions and archive exchange fixtures passed", flush=True)

    groups = run_suites(jdk, work, env, java, app_dir, jars, libraries)
    build = work / "build"
    frames = {p.relative_to(build).as_posix(): digest(p) for p in sorted(build.rglob("*.png"))}
    require(frames, "Missing packaged renders")
    audit = {"version": args.version, "zip_sha256": stamp, "classpath": len(jars), "startup": "ready",
             "loopback": True, "cases_sha256": digest(cases), "export_sha256": digest(outgoing),
             "android_export_sha256": digest(args.android_export) if args.android_export else None,
             "groups": groups, "guest_only": GUEST_ONLY, "frames": frames}
    (build / "packaged.json").write_text(json.dumps(audit, indent=2), encoding="utf-8")
    print(len(frames), "frames from the packaged Windows application", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("version")
    parser.add_argument("--packages", required=True, type=Path)
    parser.add_argument("--work", required=True, type=Path, help="New, empty working path outside the installation")
    parser.add_argument("--android-export", type=Path, help="Synthetic archive from the Studio transfer scenario")
    check(parser.parse_args())
