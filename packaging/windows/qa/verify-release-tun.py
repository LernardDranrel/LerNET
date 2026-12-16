"""Test the Windows HTTPS check. Native mode belongs on a disposable Windows runner only."""
import argparse
import json
from pathlib import Path
import socket
import subprocess
import tempfile
import time
import zipfile


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("image", type=Path)
    parser.add_argument("jdk", type=Path)
    parser.add_argument("--loopback", action="store_true", help="Test only the local TLS fixture, without starting a core")
    args = parser.parse_args()
    libs = args.image.resolve() / "app"
    java = args.jdk.resolve() / "bin"
    with tempfile.TemporaryDirectory() as temp:
        work = Path(temp)
        store = work / "fixture.p12"
        subprocess.run([java / "javac.exe", "-encoding", "UTF-8", "-proc:none", "-cp", str(libs / "*"), "-d", work,
                        Path(__file__).with_name("VerifyWindowsTun.java")], check=True, timeout=60)
        subprocess.run([java / "keytool.exe", "-genkeypair", "-alias", "fixture", "-keyalg", "RSA", "-keysize", "2048",
                        "-validity", "1", "-dname", "CN=LerNET QA", "-ext", "SAN=ip:198.51.100.47,ip:127.0.0.1",
                        "-storetype", "PKCS12", "-keystore", store, "-storepass", "temporary-fixture", "-noprompt"],
                       check=True, timeout=30)
        client = [java / "java.exe", "-cp", str(work) + ";" + str(libs / "*"), "VerifyWindowsTun"]
        if args.loopback:
            subprocess.run([*client, "--loopback", "0", store], check=True, timeout=25)
            return
        verify_native(work, libs, client, store)


def verify_native(work, libs, client, store):
    target = "198.51.100.47"
    with zipfile.ZipFile(next(libs.glob("desktop-app-*.jar"))) as jar:
        for name in ("sing-box.exe", "wintun.dll", "libcronet.dll"):
            (work / name).write_bytes(jar.read("runtime/" + name))
    with socket.socket() as port:
        port.bind(("127.0.0.1", 0))
        exit_port = port.getsockname()[1]
    # One documentation address only. The runner's default route stays on its original interface.
    cfg = {"inbounds":[{"type":"tun","tag":"test-tun","interface_name":"LerNET","address":["198.18.42.1/30"],
                        "auto_route":True,"strict_route":False,"route_address":[target+"/32"],"stack":"gvisor"}],
           "outbounds":[{"type":"socks","tag":"test-exit","server":"127.0.0.1","server_port":exit_port,"version":"5"}],
           "route":{"final":"test-exit"}}
    config = work/"tun.json"
    config.write_text(json.dumps(cfg))
    with (work/"core.log").open("wb") as log:
        proc = subprocess.Popen([work/"sing-box.exe","run","-c",config],cwd=work,stdout=log,stderr=subprocess.STDOUT)
        try:
            ready = False
            for _ in range(15):
                if proc.poll() is not None: break
                route = subprocess.run(["powershell.exe","-NoProfile","-NonInteractive","-Command",
                    f"(Get-NetRoute -DestinationPrefix '{target}/32' -ErrorAction SilentlyContinue).InterfaceAlias"],capture_output=True,text=True,timeout=15)
                if "LerNET" in route.stdout.splitlines(): ready=True; break
                time.sleep(.25)
            if not ready: raise RuntimeError("The test route was not installed: "+(work/"core.log").read_text(errors="replace")[-2000:])
            subprocess.run([*client, "--tun", str(exit_port), store], check=True, timeout=25)
        finally:
            if proc.poll() is None: proc.terminate()
            proc.wait(10)
        remaining = subprocess.run(
            ["powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
             f"@(Get-NetRoute -DestinationPrefix '{target}/32' -ErrorAction SilentlyContinue | Where-Object InterfaceAlias -eq 'LerNET').Count"],
            check=True, capture_output=True, text=True, timeout=20,
        )
        if remaining.stdout.strip() != "0":
            raise RuntimeError("The LerNET test route remained after the core exited")
        print("The controlled route was removed after shutdown.")


if __name__ == "__main__":
    run()
