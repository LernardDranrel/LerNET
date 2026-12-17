"""Check the exact instrument resources in the two production archives."""

import gzip
from io import BytesIO
import json
from pathlib import Path
import sys
from zipfile import ZipFile

root = Path(__file__).resolve().parents[1]
source = root / 'core-ui/src/main/assets'
revision = json.loads(Path(__file__).with_name("build.json").read_text())["source"]
mesh = 'instrument/svetovod-mechanism.meshbin'
signal = 'instrument/signal-face.png'

with ZipFile(sys.argv[1]) as apk, ZipFile(sys.argv[2]) as portable:
    vcs = apk.read("META-INF/version-control-info.textproto").decode("utf-8")
    assert f'revision: "{revision}"' in vcs, "APK provenance differs"
    jar_path, = (name for name in portable.namelist() if name.startswith('LerNET/app/desktop-app-') and name.endswith('.jar'))
    with ZipFile(BytesIO(portable.read(jar_path))) as jar:
        assert jar.read("lernet-version.txt").decode("utf-8").strip() == "1.7.0", "wrong Windows version"
        for resource in (mesh, signal, *(f'instrument/site-{name}.png' for name in ('socket', 'plug', 'selector')), *(f'instrument/route-pcb-{name}.png' for name in ('ingress', 'socket', 'network', 'domain', 'country', 'otherwise')),
                         *(f'instrument/route-pcb-chip-{name}.png' for name in ('network', 'domain', 'country', 'otherwise'))):
            expected = (source / resource).read_bytes()
            assert apk.read('assets/' + resource) == expected, resource
            assert jar.read(resource) == expected, resource
    assert gzip.decompress(apk.read('assets/' + mesh)).startswith(b'LNM1')
    assert not {'assets/instrument/svetovod-mechanism.mesh', 'assets/instrument/svetovod-mechanism.mesh.gz'} & set(apk.namelist())
print('Production Windows and Android packages contain the same readable 3D assembly, signal face and site instrument parts.')

from hashlib import sha256
with ZipFile(sys.argv[1]) as apk, ZipFile(sys.argv[2]) as portable:
    assert len(apk.namelist()) == len(set(apk.namelist()))
    assert len(portable.namelist()) == len(set(portable.namelist()))
    assert not any(key.startswith(('/', '\\')) or '..' in Path(key).parts for key in portable.namelist())
    for z in (apk, portable):
        assert not any(key.endswith(('.p12','.jks','.keystore','signing.properties','state.json')) for key in z.namelist())
    with ZipFile(root / 'core-engine/libs/libbox.aar') as aar:
        assert apk.read('lib/arm64-v8a/libbox.so') == aar.read('jni/arm64-v8a/libbox.so')
    with ZipFile(BytesIO(portable.read(jar_path))) as jar:
        for index in ('hop-asn.idx','hop-geoip.idx'):
            payload = (root / 'core-engine/src/main/assets' / index).read_bytes()
            assert apk.read('assets/' + index) == jar.read(index) == payload
        for binary in ('lernet-core.exe','lernet-protection-service.exe','sing-box.exe','wintun.dll','libcronet.dll'):
            path = root / 'desktop-app/src/main/resources/runtime' / binary
            expected = sha256(path.read_bytes()).hexdigest()
            assert sha256(jar.read('runtime/' + binary)).hexdigest() == expected
            if binary.endswith('.exe'):
                assert expected == path.with_name(binary+'.sha256').read_text(encoding='ascii').strip()
        for script in ('observation.ps1','observation/common.ps1','observation/events.ps1','observation/trace.ps1'):
            expected = (root / 'desktop-app/src/main/resources' / script).read_bytes()
            assert jar.read(script).replace(b'\r\n', b'\n') == expected.replace(b'\r\n', b'\n')
        assert b'lernet.preview=true' not in portable.read('LerNET/app/LerNET.cfg')
print('Both packages match the shipping native binaries, network indexes and observation scripts.')
