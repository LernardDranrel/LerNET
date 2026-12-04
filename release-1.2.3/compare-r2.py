"""Fingerprint the application code and binary resources independently of ZIP metadata."""
import hashlib
import io
import json
import struct
import sys
from pathlib import Path
from zipfile import ZipFile

modules = ("desktop-app", "core-engine-shared", "core-config-shared", "core-routing")

def normalized(data):
    # Incremental Kotlin and clean Kotlin can emit different ACC_SYNTHETIC bits
    # on $serializer references in InnerClasses. Preserve all code and annotations.
    if b"$serializer" not in data:
        return data
    u2 = lambda pos: struct.unpack_from(">H", data, pos)[0]
    u4 = lambda pos: struct.unpack_from(">I", data, pos)[0]
    utf = {}
    pos, index = 10, 1
    widths = {3:4, 4:4, 5:8, 6:8, 7:2, 8:2, 9:4, 10:4, 11:4, 12:4, 15:3, 16:2, 17:4, 18:4, 19:2, 20:2}
    while index < u2(8):
        tag = data[pos]
        pos += 1
        if tag == 1:
            length = u2(pos)
            utf[index] = data[pos+2:pos+2+length]
            pos += 2 + length
        else:
            pos += widths[tag]
        index += 2 if tag in (5, 6) else 1
    pos += 8 + u2(pos+6)*2
    for _ in range(2):
        count = u2(pos)
        pos += 2
        for _ in range(count):
            n = u2(pos+6)
            pos += 8
            for _ in range(n):
                pos += 6 + u4(pos+2)
    count = u2(pos)
    pos += 2
    result = bytearray(data)
    for _ in range(count):
        n = u4(pos+2)
        if utf[u2(pos)] == b"InnerClasses":
            nr = u2(pos+6)
            assert n == 2 + nr*8
            for i in range(nr):
                ref = pos+8+i*8
                if utf.get(u2(ref+4)) == b"$serializer":
                    struct.pack_into(">H", result, ref+6, u2(ref+6) & ~0x1000)
        pos += 6+n
    assert pos == len(data)
    return result

def fingerprint(get_jar, version):
    results = {}
    for module in modules:
        with ZipFile(get_jar(module)) as jar:
            if module == "desktop-app":
                assert jar.read("lernet-version.txt").decode().strip() == version
            names = sorted(n for n in jar.namelist() if n.endswith(
                (".class", ".exe", ".dll", ".so", ".png", ".webp", ".srs", ".ico", ".ttf", ".otf")))
            assert names and len(names) == len(set(names))
            digest = hashlib.sha256()
            raw = hashlib.sha256()
            for name in names:
                payload = jar.read(name)
                key = name.encode() + b"\0"
                raw.update(key + hashlib.sha256(payload).digest())
                digest.update(key + hashlib.sha256(normalized(payload) if name.endswith(".class") else payload).digest())
            results[module] = {"entries": len(names), "sha256": digest.hexdigest(), "raw": raw.hexdigest()}
    return results

mode, source, spec = sys.argv[1:]
source, spec = Path(source), Path(spec)
if source.is_dir():
    def get_jar(module):
        jar, = (source / "app").glob(module + "-*.jar")
        return jar
    result = fingerprint(get_jar, "1.2.3-r2" if mode == "record" else "1.2.3")
else:
    with ZipFile(source) as bundle:
        def get_jar(module):
            entry, = [name for name in bundle.namelist()
                      if name.replace(chr(92), "/").startswith("LerNET/app/" + module + "-")
                      and name.endswith(".jar")]
            return io.BytesIO(bundle.read(entry))
        result = fingerprint(get_jar, "1.2.3")
if mode == "record":
    spec.write_text(json.dumps(result, indent=2) + "\n", encoding="ascii")
elif mode == "check":
    reference = json.loads(spec.read_bytes())
    for name in modules:
        assert all(result[name][k] == reference[name][k] for k in ("entries", "sha256")), (name, result[name], reference[name])
        print(name, "byte-identical" if result[name]["raw"] == reference[name]["raw"] else "identical after Kotlin serializer metadata normalization")
else:
    raise ValueError(mode)
print(sum(m["entries"] for m in result.values()), "application classes and binary resources", mode, "OK")
