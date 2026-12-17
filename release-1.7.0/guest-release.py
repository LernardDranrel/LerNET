"""Verify the cold-start incident on the exact signed APK in a disposable Actions AVD."""
import base64
import contextlib
import hashlib
import http.server
import json
import os
from pathlib import Path
import re
import secrets
import shlex
import socket
import ssl
import subprocess
import sys
import tempfile
import threading
import time
import uuid
import xml.etree.ElementTree as ET
import zipfile

HERE = Path(__file__).resolve().parent
PKG = "app.lernet"
LOOP = "127.0.0.1"
SNI = "transport.fixture.test"
RECEIPT = Path(os.environ["RUNNER_TEMP"]) / "cold-vpn.json"
NATIVE = bool(os.environ.get("LERNET_TEST_NAMESPACE"))

def cmd(*args, timeout=30):
    return subprocess.check_output(args, timeout=timeout, stderr=subprocess.STDOUT).decode("utf-8", "replace").strip()

def adb(*args, **kw):
    return cmd("adb", *args, **kw)

def sh(*args, **kw):
    return adb("shell", *args, **kw)

def await_value(function, seconds, description):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        value = function()
        if value:
            return value
        time.sleep(.5)
    raise AssertionError(description)

def ui(select, description, seconds=38):
    seen = []
    def scan():
        try:
            sh("uiautomator", "dump", "/sdcard/lernet-cold.xml")
            rows = list(ET.fromstring(adb("exec-out", "cat", "/sdcard/lernet-cold.xml")).iter("node"))
            seen.clear()
            for row in rows:
                label = (row.get("text", "") or row.get("content-desc", "")).strip()
                if label:
                    seen.append(label)
                if select(label.lower(), row):
                    return row.attrib
            if "Прошлый сеанс LerNET оборвался" in seen:
                close=next((r for r in rows if r.get("package")==PKG and r.get("text")=="Закрыть"),None)
                if close is not None:
                    tap(close.attrib)
                    print("Closed the previous-session notice after the deliberate lab force-stop.",flush=True)
        except (ET.ParseError, subprocess.SubprocessError):
            pass
        return None
    try:
        return await_value(scan, seconds, description)
    except AssertionError:
        print("Visible labels:", seen[:40])
        raise

def foreground():
    return "\n".join(line for line in sh("dumpsys","window","windows").splitlines() if
                      "mCurrentFocus" in line or "mFocusedApp" in line)

def wait_first_form():
    end=time.monotonic()+105
    observed=set()
    while time.monotonic()<end:
        try:
            sh("uiautomator","dump","/sdcard/lernet-cold.xml")
            rows=[dict(r.attrib) for r in ET.fromstring(adb("exec-out","cat","/sdcard/lernet-cold.xml")).iter("node")]
        except (ET.ParseError,subprocess.SubprocessError):
            time.sleep(.6)
            continue
        labels=[(r["package"],(r.get("text") or r.get("content-desc") or "").strip(),r) for r in rows]
        if any(pkg==PKG and label=="Первый конфиг" for pkg,label,r in labels):return
        state=repr([(p,s) for p,s,_ in labels if s][:16])
        if state not in observed:
            print("Startup screen:",state,foreground(),flush=True)
            observed.add(state)
        # A software navigation / compatibility prompt can cover the first launch.
        # Touch only known OS dismissals in this disposable emulator.
        candidate=next((r for pkg,label,r in labels if pkg!=PKG and label.casefold() in
                       {"ok","okay","got it","understood","continue","wait","понятно","ок","подождать","продолжить"}),None)
        if candidate:tap(candidate)
        time.sleep(.7)
    raise RuntimeError("The APP first-run form did not open: "+foreground())

def tap(row):
    a,b,c,d = map(int, re.findall(r"\d+", row["bounds"]))
    sh("input","tap",str((a+c)//2),str((b+d)//2))

def netlogs():
    return adb("logcat","-d","-s","LerNet.Probe:I","LerNet.NetMon:I","LerNet.VpnService:I","LerNet.Engine:I","*:S")

def tun():
    return bool(re.search(r"\btun\d+:", sh("ip", "link", "show")))

def create_peers(stack, work):
    digest="f3f69cdccdf3443f25248f65bec0f621a7bd05c9d6fbbd5d9f064a8fce70f0fc"
    if NATIVE:
        archive=Path(os.environ["LERNET_TEST_XRAY"])
        digest="7bcc35d375398c0df4b53ee004fb5b42402fcc0d331db5f2e6ac86cfc12b6a33"
    else:
        archive=work/"xray.zip"
        cmd("curl","-fsSL","--retry","3","https://github.com/XTLS/Xray-core/releases/download/v25.8.3/Xray-linux-64.zip","-o",archive,timeout=120)
    assert hashlib.sha256(archive.read_bytes()).hexdigest()==digest
    with zipfile.ZipFile(archive) as z:
        exe=Path(z.extract("xray",work))
    exe.chmod(0o700)
    nonce=secrets.token_hex(24)
    hits=[]
    class Origin(http.server.BaseHTTPRequestHandler):
        def log_message(self, *args): pass
        def do_GET(self):
            hits.append(self.path)
            body=nonce.encode()
            self.send_response(200)
            self.send_header("Content-Length",str(len(body)))
            self.end_headers()
            self.wfile.write(body)
    def server(tls=None):
        site=http.server.ThreadingHTTPServer((LOOP,0),Origin)
        if tls:
            site.socket=tls.wrap_socket(site.socket,server_side=True)
        threading.Thread(target=site.serve_forever,daemon=True).start()
        stack.callback(site.server_close)
        stack.callback(site.shutdown)
        return site.server_port
    cmd("openssl","req","-new","-x509","-nodes","-newkey","ec","-pkeyopt","ec_paramgen_curve:prime256v1",
        "-subj","/CN="+SNI,"-days","1","-keyout",work/"tls.key","-out",work/"tls.crt")
    ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.load_cert_chain(work/"tls.crt",work/"tls.key")
    ctx.set_alpn_protocols(["h2","http/1.1"])
    tls_port, origin = server(ctx), server()
    cmd("openssl","genpkey","-algorithm","X25519","-outform","DER","-out",work/"pair.der")
    pub=subprocess.check_output(["openssl","pkey","-in",work/"pair.der","-inform","DER","-pubout","-outform","DER"])
    encode=lambda raw:base64.urlsafe_b64encode(raw[-32:]).rstrip(b"=").decode()
    private,public=encode((work/"pair.der").read_bytes()),encode(pub)
    client=str(uuid.uuid4())
    with socket.socket() as sock:
        sock.bind((LOOP,0))
        port=sock.getsockname()[1]
    profile={"log":{"loglevel":"warning"},"inbounds":[{"port":port,"listen":LOOP,"protocol":"vless",
        "settings":{"decryption":"none","clients":[{"id":client}]},"streamSettings":{"network":"xhttp",
        "xhttpSettings":{"path":"/fixture","mode":"auto"},"security":"reality","realitySettings":{
        "target":f"{LOOP}:{tls_port}","serverNames":[SNI],"privateKey":private,"shortIds":["12ab"]}}}],
        "outbounds":[{"tag":"blocked","protocol":"blackhole"},{"tag":"test","protocol":"freedom","settings":{"redirect":f"{LOOP}:{origin}"}}],
        "routing":{"rules":[{"type":"field","ip":["192.0.2.77/32"],"port":"80","outboundTag":"test"}]}}
    (work/"xray.json").write_text(json.dumps(profile))
    peer=subprocess.Popen([exe,"run","-c",work/"xray.json"],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
    def close_peer():
        peer.terminate()
        peer.wait(8)
    stack.callback(close_peer)
    def listening():
        if peer.poll() is not None: raise RuntimeError("The test peer exited")
        try:
            with socket.create_connection((LOOP,port),.5):return True
        except OSError:return False
    await_value(listening,8,"Loopback Xray peer")
    if not NATIVE:
        adb("reverse","tcp:"+str(port),"tcp:"+str(port))
        stack.callback(adb,"reverse","--remove","tcp:"+str(port))
    uri=f"vless://{client}@{LOOP}:{port}?security=reality&sni={SNI}&fp=chrome&pbk={public}&sid=12ab&type=xhttp&mode=auto&path=/fixture"
    return uri,nonce,hits

def run():
    if os.environ.get("GITHUB_ACTIONS")!="true":raise RuntimeError("Disposable runner required")
    if NATIVE:
        assert sh("getprop","ro.product.cpu.abi")=="arm64-v8a"
        assert os.readlink("/proc/self/ns/net")==os.environ["LERNET_TEST_NAMESPACE"]
        iface=os.environ["LERNET_TEST_ETHERNET"]
        assert re.fullmatch("eth[0-9]+",iface)
    elif sh("getprop","ro.kernel.qemu")!="1":raise RuntimeError("Disposable release AVD required")
    assert "versionName=1.7.0" in sh("dumpsys","package",PKG)
    assert sh("pm","clear",PKG)=="Success"
    if int(sh("getprop","ro.build.version.sdk"))>=33:
        sh("pm","grant",PKG,"android.permission.POST_NOTIFICATIONS")
    sh("cmd","connectivity","airplane-mode","enable")
    if not NATIVE:
        sh("svc","wifi","disable")
        sh("svc","data","disable")
    with tempfile.TemporaryDirectory() as temp, contextlib.ExitStack() as stack:
        work=Path(temp)
        uri,nonce,hits=create_peers(stack,work)
        if NATIVE:
            jar=HERE/"guest-http.jar"
        else:
            cmd("javac","--release","8","-d",work,HERE/"GuestHttp.java")
            buildtools=Path(os.environ["ANDROID_HOME"])/"build-tools"
            d8=max((p for p in buildtools.glob("*/d8") if re.fullmatch(r"\d+(?:\.\d+)*",p.parent.name)),
                   key=lambda p:tuple(map(int,p.parent.name.split("."))))
            jar=work/"client.jar"
            cmd(d8,"--min-api","26","--output",jar,work/"GuestHttp.class")
        adb("push",jar,"/data/local/tmp/lernet-http.jar")
        sh("chmod","0444","/data/local/tmp/lernet-http.jar")
        component=PKG+"/app.lernet.MainActivity"
        sh("input","keyevent","KEYCODE_WAKEUP")
        sh("wm","dismiss-keyguard")
        print(sh("am","start","-W","-a","android.intent.action.MAIN","-c","android.intent.category.LAUNCHER","-n",component),flush=True)
        wait_first_form()
        if NATIVE:
            subprocess.run([sys.executable,HERE/"android-profile.py","tape",PKG],check=True,timeout=140)
        subprocess.run([sys.executable,HERE/"android-profile.py","import",PKG],check=True,
                       env={**os.environ,"LERNET_TEST_PROFILE":uri},timeout=150)
        sh("am","force-stop",PKG)
        if NATIVE:
            cmd("ip","link","set","dev",iface,"down")
            stack.callback(cmd,"ip","link","set","dev",iface,"up")
            assert "state DOWN" in cmd("ip","link","show","dev",iface)
            time.sleep(2)
        adb("logcat","-c")
        sh("am","start","-W","-n",component)
        tap(ui(lambda s,r:s in {"подключить","нажмите, чтобы подключить","подключиться","включить","включить vpn"},"VPN power button"))
        tap(ui(lambda s,r:r.get("resource-id")=="android:id/button1" or s in {"ok","ок","разрешить"},"Android VPN permission"))
        # An offline launch owns TUN but must not probe or claim a connection until Android supplies an underlay.
        def tunnel_id():
            devices=re.findall(r"^(\d+): (tun\d+):",sh("ip","link","show"),re.M)
            return devices[0] if len(devices)==1 else None
        original=await_value(tunnel_id,45,"Cold start did not acquire its TUN")
        ui(lambda s,r:r.get("package")==PKG and s=="ждём сеть","The dashboard must wait for connectivity")
        time.sleep(6)
        paused=netlogs()
        assert tunnel_id()==original and not hits
        assert "registered TUN name=" in paused and "probe TCP " not in paused and "probe protect(" not in paused
        assert "code=ServiceRevoked" not in paused and "Core ready. Waiting for replies" not in paused
        if NATIVE: assert "state DOWN" in cmd("ip","link","show","dev",iface)
        print("Offline launch waits for the network with one live TUN and no premature endpoint probes.",flush=True)
        sh("cmd","connectivity","airplane-mode","disable")
        if NATIVE:
            cmd("ip","link","set","dev",iface,"up")
        else:
            sh("svc","wifi","enable")
            sh("svc","data","enable")
        await_value(lambda:"code=bound state=" in netlogs() or re.search(r"default underlay name=(wlan|eth)",netlogs()),80,"Android physical network callback after startup")
        def ready():
            lines=netlogs().splitlines()
            return any("probe TCP " in line and " connected" in line for line in lines)
        await_value(ready,80,"No endpoint connection after Android restored its underlay")
        logs=netlogs()
        assert re.search(r"probe protect\(.*?\) ok=true",logs) and "probe bindSocket underlay=" in logs
        assert "code=ServiceRevoked" not in logs and "protect(probe) FAILED" not in logs
        assert tunnel_id()==original and logs.count("registered TUN name=")==1
        print("Network restored. Android bound and protected the TCP probe without replacing TUN.",flush=True)
        guestcmd="CLASSPATH=/data/local/tmp/lernet-http.jar app_process /system/bin GuestHttp"
        if sh("id","-u")=="0": guestcmd="su 2000 sh -c "+shlex.quote(guestcmd)
        def payload():
            try: return nonce in sh(guestcmd,timeout=16)
            except subprocess.SubprocessError:return False
        await_value(payload,80,"Android guest failed to receive the test origin nonce through TUN and VLESS")
        assert hits and tun() and tunnel_id()==original
        sh("am","start","-W","-a","android.settings.VPN_SETTINGS")
        tap(ui(lambda s,r:"lernet" in s and r.get("resource-id","").endswith("/title"),"VPN system settings entry"))
        tap(ui(lambda s,r:s in {"disconnect","отключить","отключиться","отключить vpn"},"system Disconnect"))
        await_value(lambda:"VPN revoked by system" in netlogs() and not tun(),20,"A real system revocation must stop the VPN")
        receipt={"apk":"LerNET-1.7.0-android.apk","coldUnderlay":True,"protectAccepted":True,"tun":True,
                 "waitedOffline":True,"probedOnlyAfterRestore":True,"sameTunAfterRecovery":True,
                 "transport":"VLESS/XHTTP/REALITY","originResponses":len(hits),"nonceReceived":True,"systemRevoked":True}
        RECEIPT.write_text(json.dumps(receipt,indent=2))
        print(json.dumps(receipt))

if __name__=="__main__":
    try: run()
    except Exception:
        print(netlogs()[-5500:],flush=True)
        print(sh("ip","link","show")[-2400:],flush=True)
        print(foreground(),flush=True)
        print(adb("logcat","-b","crash","-d","-t","120")[-7000:],flush=True)
        print(adb("logcat","-b","main","-b","system","-d","-s","ActivityTaskManager:I","linker:E","nativeloader:W","AndroidRuntime:E","DEBUG:E","*:S")[-5000:],flush=True)
        with contextlib.suppress(Exception):
            print([(r.get("package"),r.get("text") or r.get("content-desc")) for r in
                   ET.fromstring(adb("exec-out","cat","/sdcard/lernet-cold.xml")).iter("node") if r.get("text") or r.get("content-desc")][:40])
        raise
