"""Check JDK calls in LerNET's shared JVM classes against the installed Android SDK.

Run after the Android build. These modules target a desktop JDK, so their compiler can
accept calls that link on the desktop and in Robolectric, but not on an Android device.
The check covers direct references before D8. It complements lint and device tests.
"""
from __future__ import annotations

import argparse
import collections
import functools
import pathlib
import struct
import sys
import xml.etree.ElementTree as ET


ROOT = pathlib.Path(__file__).resolve().parents[1]
MODULES = ("core-config-shared", "core-engine-shared", "core-routing")


def members(data: bytes):
    """Walk CONSTANT_Fieldref, CONSTANT_Methodref and CONSTANT_InterfaceMethodref."""
    if data[:4] != b"\xca\xfe\xba\xbe":
        raise ValueError("Invalid bytecode")
    count, = struct.unpack_from(">H", data, 8)
    size = {3: 4, 4: 4, 5: 8, 6: 8, 7: 2, 8: 2, 9: 4, 10: 4, 11: 4,
            12: 4, 15: 3, 16: 2, 17: 4, 18: 4, 19: 2, 20: 2}
    offsets = [0] * count
    names, refs = {}, []
    pos, index = 10, 1
    while index < count:
        kind = data[pos]
        pos += 1
        offsets[index] = pos
        if kind == 1:
            length, = struct.unpack_from(">H", data, pos)
            pos += 2
            names[index] = data[pos:pos + length]
            pos += length
        else:
            if kind in (9, 10, 11):
                refs.append((kind, *struct.unpack_from(">HH", data, pos)))
            pos += size[kind]
            if kind in (5, 6):
                index += 1
        index += 1
    for kind, owner, signature in refs:
        class_index, = struct.unpack_from(">H", data, offsets[owner])
        ident = names[class_index]
        if not ident.startswith((b"java/", b"javax/")):
            continue
        name, descriptor = struct.unpack_from(">HH", data, offsets[signature])
        member = names[name] if kind == 9 else names[name] + names[descriptor]
        # The bootstrap is consumed during bytecode desugaring. It is not a device call.
        if ident in (b"java/lang/invoke/StringConcatFactory", b"java/lang/invoke/LambdaMetafactory"):
            continue
        yield ident.decode("ascii"), member.decode("ascii")


def sdk_index(path: pathlib.Path):
    parents, versions, classes = {}, {}, {}
    for _, node in ET.iterparse(path):
        if node.tag != "class":
            continue
        owner = node.attrib["name"]
        if owner.startswith(("java/", "javax/")):
            level = int(node.get("since", 1))
            classes[owner] = level
            parents[owner] = []
            for item in node:
                name = item.get("name")
                if item.tag in ("extends", "implements"):
                    parents[owner].append(name)
                elif item.tag in ("method", "field"):
                    versions[owner, name] = int(item.get("since", level))
        node.clear()

    @functools.cache
    def since(owner, member):
        if owner not in classes:
            return 999
        level = versions.get((owner, member), 999)
        if not member.startswith("<init>"):
            for parent in parents[owner]:
                level = min(level, since(parent, member))
        return max(classes[owner], level)
    return since


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api", type=pathlib.Path,
                        default=ROOT / "android-sdk/platforms/android-36/data/api-versions.xml")
    parser.add_argument("--minimum", type=int, default=26)
    options = parser.parse_args()
    since = sdk_index(options.api)
    seen = collections.defaultdict(set)
    checked = 0
    for module in MODULES:
        root = ROOT / module / "build/classes/kotlin/main"
        files = list((root / "app/lernet").rglob("*.class"))
        if not files:
            parser.error(f"Build {module} first")
        checked += len(files)
        for file in files:
            for reference in members(file.read_bytes()):
                seen[reference].add(file.relative_to(root).as_posix().split("$")[0].removesuffix(".class"))
    errors = 0
    for ref, users in sorted(seen.items()):
        required = since(*ref)
        if required > options.minimum:
            errors += 1
            label = str(required) if required < 999 else "missing"
            print(f"{label} {ref[0]}.{ref[1]} <- {', '.join(sorted(users))}")
    print(f"JVM classes {checked} | JDK references {len(seen)} | Android {options.minimum} | review {errors}")
    return int(bool(errors))


if __name__ == "__main__":
    sys.exit(main())
