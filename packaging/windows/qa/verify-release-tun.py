"""Exercise the shipped core, Wintun, route inspector and HTTP probe in a disposable Windows runner."""
import ipaddress
import json
from pathlib import Path
import socket
import struct
import subprocess
import sys
import tempfile
import threading
import time
import zipfile

target = "198.51.100.47"
image = Path(sys.argv[1]).resolve()
java = Path(sys.argv[2], "bin")

def exact(conn, count):
    data = bytearray()
    while len(data) < count:
        chunk = conn.recv(count - len(data))
        if not chunk:
            raise EOFError("short SOCKS exchange")
        data.extend(chunk)
    return bytes(data)

def respond(server, proof):
    conn, _ = server.accept()
    with conn:
        conn.settimeout(10)
        version, methods = exact(conn, 2)
        assert version == 5 and 0 in exact(conn, methods)
        conn.sendall(b"\x05\x00")
        assert exact(conn, 4) == b"\x05\x01\x00\x01"
        assert str(ipaddress.ip_address(exact(conn, 4))) == target
        assert struct.unpack("!H", exact(conn, 2))[0] == 80
        conn.sendall(b"\x05\x00\x00\x01\x7f\x00\x00\x01\x00\x00")
        request = bytearray()
        while b"\r\n\r\n" not in request and len(request) < 8192:
            request.extend(exact(conn, 1))
        assert request.startswith(b"GET /health HTTP/1.1\r\n")
        conn.sendall(b"HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n")
        proof.set()

with tempfile.TemporaryDirectory() as temp, socket.socket() as server:
    work = Path(temp)
    libs = image / "app"
    with zipfile.ZipFile(next(libs.glob("desktop-app-*.jar"))) as jar:
        for name in ("sing-box.exe", "wintun.dll", "libcronet.dll"):
            (work/name).write_bytes(jar.read("runtime/"+name))
    subprocess.run([java/"javac.exe", "-encoding", "UTF-8", "-cp", str(libs/"*"), "-d", work,
                    Path(__file__).with_name("VerifyWindowsTun.java")],check=True)
    server.bind(("127.0.0.1", 0)); server.listen(1); server.settimeout(45)
    proof = threading.Event()
    threading.Thread(target=respond,args=(server,proof),daemon=True).start()
    # One documentation address only. The runner's default route stays on its original interface.
    cfg = {"inbounds":[{"type":"tun","tag":"test-tun","interface_name":"LerNET","address":["198.18.42.1/30"],
                        "auto_route":True,"strict_route":False,"route_address":[target+"/32"],"stack":"gvisor"}],
           "outbounds":[{"type":"socks","tag":"test-exit","server":"127.0.0.1","server_port":server.getsockname()[1],"version":"5"}],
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
                    f"(Get-NetRoute -DestinationPrefix '{target}/32' -ErrorAction SilentlyContinue).InterfaceAlias"],capture_output=True,text=True)
                if "LerNET" in route.stdout: ready=True; break
                time.sleep(.25)
            if not ready: raise RuntimeError("The test route was not installed: "+(work/"core.log").read_text(errors="replace")[-2000:])
            subprocess.run([java/"java.exe","-cp",str(work)+";"+str(libs/"*"),"VerifyWindowsTun","http://"+target+"/health"],
                           check=True,timeout=20)
            assert proof.wait(2), "Missing request at the controlled SOCKS exit"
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
