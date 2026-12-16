"""Run the repository's complete device suite in a disposable API 33 guest."""
from pathlib import Path
import os, json, runpy, subprocess, re, time, uuid
from xml.etree import ElementTree as ET

root = Path.cwd()
temp = Path(os.environ["RUNNER_TEMP"])
assert os.environ["GITHUB_ACTIONS"] == "true"
suite = runpy.run_path("scripts/verify-studio-android.py")
package = suite["APP"]
guest = suite["GUEST"]
digest = suite["digest"]
assert package == "app.lernet.preview.studio" and guest == "LerNetReview33"
launch = ["adb","-s","emulator-5590"]

def adb(*args, timeout=100):
    return subprocess.check_output([*launch, *args], text=True, timeout=timeout).strip()

suite["checked_guest"](adb)
test = root / "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
apk = suite["packager"]["verify_android"]("1.7.0-studio.2")
manifest = subprocess.check_output(["aapt2","dump","xmltree",test,"--file","AndroidManifest.xml"], text=True)
assert '="androidx.test.runner.AndroidJUnitRunner"' in manifest
assert re.search(r'android:targetPackage\([^)]+\)="app\.lernet\.preview\.studio"', manifest)
def cert(path):
    out = subprocess.check_output(["apksigner","verify","--print-certs",path],text=True)
    return re.search(r"^Signer #1 certificate SHA-256 digest: ([0-9a-f]{64})",out,re.M)[1]
assert cert(apk)==cert(test)
packages={package:digest(apk),package+'.test':digest(test)}
def check_installed(name):
    assert suite["installed_digest"](adb,name)==packages[name],name
for name,path in [(package,apk),(package+".test",test)]:
    assert "Success" in adb("install","--no-incremental","-t",path).splitlines()
    check_installed(name)
suite["checked_guest"](adb)
work = temp / "device-evidence"
work.mkdir()
expected=suite["expected_tests"]()
print("Expected",len(expected),"tests in",len(suite["TESTS"]),"suites",flush=True)
# A clean AVD has no VPN consent. The short traffic session goes through Android's own
# confirmation UI. The Expert fixture requires the grant before it starts.
from concurrent.futures import ThreadPoolExecutor
with ThreadPoolExecutor(max_workers=1) as pool:
    future=pool.submit(suite["session"], adb, launch, work, "short", packages)
    start=time.monotonic()
    accepted=False
    while not future.done() and time.monotonic()-start<180:
        time.sleep(2)
        focus=adb("shell","dumpsys","window","windows")
        if "com.android.vpndialogs" not in focus:
            continue
        try:
            adb("shell","uiautomator","dump","/sdcard/consent.xml",timeout=10)
            nodes=list(ET.fromstring(adb("exec-out","cat","/sdcard/consent.xml")).iter("node"))
        except (ET.ParseError,subprocess.SubprocessError):
            continue
        dialog=[n for n in nodes if n.get("package")=="com.android.vpndialogs"]
        if not any("LerNET" in n.get("text","") for n in dialog):
            continue
        ok=next((n for n in dialog if n.get("resource-id")=="android:id/button1" and n.get("enabled")=="true"),None)
        if ok is None:continue
        suite["checked_guest"](adb)
        x,y,a,b=map(int,re.findall(r"\d+",ok.get("bounds")))
        adb("shell","input","tap",str((x+a)//2),str((y+b)//2))
        accepted=True
        print("Confirmed the Studio VPN prompt in the API 33 emulator.",flush=True)
        break
    try:
        extra, session = future.result(timeout=480)
    except BaseException:
        for line in (work/"boost-session.log").read_text(encoding="utf-8-sig",errors="replace").splitlines():
            if re.search(r'^(?:INSTRUMENTATION_STATUS: (?:boostTick|stack)=|INSTRUMENTATION_STATUS_CODE: -|\s*at app\.lernet\.)',line):
                print(re.sub(r'(?:\w+://|[0-9a-f]{8}-[0-9a-f]{4}-).*','<fixture>',line)[:180])
        raise
assert accepted, "Expected the system VPN dialog on the fresh emulator"
session["ticks"] = suite["session_ticks"](work/"boost-session.log",session["log_sha256"],"short")
suite["checked_guest"](adb)
token=uuid.uuid4().hex
log=temp/"run-device.log"
with log.open('wb') as stdout:
    test_process=subprocess.Popen([*launch,"shell","am","instrument","-w","-r","-e","isolatedTun",guest,
        "-e","evidenceRun",token,"-e","class",",".join(suite["TESTS"]),package+".test/"+suite["RUNNER"]],
        stdout=stdout,stderr=subprocess.STDOUT)
    test_process.wait(timeout=900)
suite["checked_guest"](adb)
for name in packages: check_installed(name)
try:
    results=suite["review"]["installed_tests"](log,digest(log))
    assert {(c,m)for c,m,_ in results}==expected
except BaseException:
    for line in log.read_text(encoding="utf-8-sig",errors="replace").splitlines():
        if re.search(r'^(?:INSTRUMENTATION_STATUS: (?:test|class|current|Error|stack)=|INSTRUMENTATION_STATUS_CODE: -|INSTRUMENTATION_(?:FAILED|RESULT)|\s*at app\.lernet\.)',line):
            print(re.sub(r'(?:\w+://|[0-9a-f]{8}-[0-9a-f]{4}-).*','<fixture>',line)[:180])
    raise
frames=suite["collect_captures"](adb,work,token)
frames.extend(extra)
receipt=dict(short_session=session,source=os.environ["CANDIDATE"],installed=packages,tests=results,captures=frames,consent=accepted)
(work/'result.json').write_text(json.dumps(receipt,ensure_ascii=False,indent=2),encoding="utf-8")
summary=f"{len(results)}/{len(expected)} Android device scenarios passed, {len(frames)} captures verified. Source {os.environ['CANDIDATE']}."
print(summary)
with open(os.environ["GITHUB_STEP_SUMMARY"],"a")as out:
    print(summary,file=out)
    for cls,method,_ in results:print(f"- {cls}: {method}",file=out)
