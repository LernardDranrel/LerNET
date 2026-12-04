"""Fingerprint the application code and binary resources independently of ZIP metadata."""
import hashlib
import io
import json
import sys
from pathlib import Path
from zipfile import ZipFile

modules = ("desktop-app", "core-engine-shared", "core-config-shared", "core-routing")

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
            for name in names:
                payload = jar.read(name)
                key = name.encode() + b"\0"
                digest.update(key + hashlib.sha256(payload).digest())
            results[module] = {"entries": len(names), "sha256": digest.hexdigest()}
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
        assert result[name] == reference[name], (name, result[name], reference[name])
else:
    raise ValueError(mode)
print(sum(m["entries"] for m in result.values()), "application classes and binary resources", mode, "OK")
