"""Trace exact Compose call sites in isolated Gradle test workers. See scripts/ui-trace/README.md."""
import argparse
import csv
import hashlib
import json
import os
import re
import runpy
import subprocess
import sys
import zipfile
from collections import Counter
from pathlib import Path

HERE = Path(__file__).resolve().parent
PROJECT = HERE.parent
FIXTURES = HERE / "ui-trace"
INDEX = runpy.run_path(str(HERE / "ui-inventory.py"))
PLATFORMS = ("Android", "Windows")


def local_file(root, name):
    path = root / name
    if path.is_symlink() or not path.is_file() or path.resolve() != root.resolve() / name:
        raise SystemExit(f"Unexpected measurement path: {name}")
    return path


def same_rows(root, name, columns, rows):
    with local_file(root, name).open(encoding="utf-8-sig", newline="") as stream:
        actual = csv.reader(stream, delimiter=";")
        if next(actual, None) != columns or list(actual) != rows:
            raise SystemExit(f"Stale or incomplete UI report: {name}")


def checked_index(root):
    # Re-enumerate the project. A checksum of the files named in an old report misses new screens.
    result = {}
    for name, header, values in INDEX["tables"]():
        columns = header.split()
        rows = [["" if item is None else str(item) for item in row] for row in values]
        same_rows(root, name, columns, rows)
        result[name] = [dict(zip(columns, row, strict=True)) for row in rows]
    if not result["controls.csv"]:
        raise SystemExit("Empty UI inventory")
    return result


def package(file):
    header = re.search(r"^package\s+([\w.]+)", file.read_text(encoding="utf-8-sig"), re.M)
    return header[1].replace(".", "/") + "/" + file.name


def files_digest():
    digest = hashlib.sha256()
    # Test-only changes can invalidate measured calls even when the name of every field is identical.
    paths = {f.relative_to(PROJECT).as_posix() for module in (*INDEX["MODULES"], "test-support")
             for f in (PROJECT / module / "src").rglob("*.kt")}
    for path in sorted(paths):
        digest.update(path.encode())
        digest.update(hashlib.sha256(local_file(PROJECT, path).read_bytes()).digest())
    for path in (HERE / "ui-inventory.py", HERE / "ui-trace.py", FIXTURES / "UiCalls.java", FIXTURES / "UiMarks.java"):
        digest.update(hashlib.sha256(path.read_bytes()).digest())
    return digest.hexdigest()


def key(row):
    # The body of a declaration can appear on a different physical line.
    number = "0" if row["kind"] in {"function", "overlay"} else row["line"]
    return row["path"], number, row["control"]


def site_map(controls):
    files = {path: package(local_file(PROJECT, path)) for path in {r["path"] for r in controls}}
    targets = sorted({key(row) for row in controls if row["kind"] != "tag"})
    platforms = {r["path"]: r["platform"] for r in controls}
    source_ids = [f"{files[path]}\t{line}\t{name}\t{platforms[path]}\n" for path, line, name in targets]
    for platform in PLATFORMS:
        scoped = [(files[path], line, name) for path, line, name in targets if platforms[path] in ("Compose", platform)]
        if len(set(scoped)) != len(scoped):
            raise SystemExit("Duplicated Kotlin file identity on " + platform)
    return targets, "".join(source_ids), platforms


def map_sites(root):
    with local_file(root, "controls.csv").open(encoding="utf-8-sig", newline="") as stream:
        controls = list(csv.DictReader(stream, delimiter=";"))
    targets, sites, _ = site_map(controls)
    (root / "sources.sha256").write_text(files_digest(), encoding="ascii")
    (root / "sites.tsv").write_text(sites, encoding="utf-8")
    (root / "keys.json").write_text(json.dumps(targets), encoding="utf-8")


def prepare(root, asm):
    root.mkdir(exist_ok=True, parents=True)
    if any((root / p).exists() for p in ["Windows", "Android", "sites.tsv"]):
        raise SystemExit("Use a new directory for each run")
    subprocess.run([sys.executable, HERE / "ui-inventory.py", "--out", root], check=True)
    map_sites(root)
    if asm is None:
        cache = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
        jars = list((cache / "caches/modules-2/files-2.1/org.ow2.asm/asm/9.8").glob("*/asm-9.8.jar"))
        if not jars:
            raise SystemExit("Use --asm with a local ASM 9.8 JAR")
        asm = jars[0]
    (root / "asm.jar").write_bytes(asm.read_bytes())
    classes = root / "classes"
    classes.mkdir(exist_ok=True)
    javac = Path(os.environ["JAVA_HOME"]) / "bin" / ("javac.exe" if os.name == "nt" else "javac")
    subprocess.run([javac, "-proc:none", "--release", "17", "-cp", asm, "-d", classes,
                    FIXTURES / "UiMarks.java", FIXTURES / "UiCalls.java"], check=True)
    with zipfile.ZipFile(root / "marks.jar", "w") as out:
        out.write(classes / "review/UiMarks.class", "review/UiMarks.class")
    with zipfile.ZipFile(root / "calls.jar", "w") as out:
        out.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\nPremain-Class: review.UiCalls\r\n"
                                              "Class-Path: asm.jar\r\n\r\n")
        for file in sorted(classes.glob("review/UiCalls*.class")):
            out.write(file, file.relative_to(classes))
    script = """// Generated for one local measurement. Applies only to the two UI test tasks.
def directory = @ROOT@
allprojects { project ->
    project.tasks.withType(Test).configureEach { test ->
        if (test.path == ':app:testDebugUnitTest' || test.path == ':desktop-app:test') {
            def output = test.path == ':app:testDebugUnitTest' ? 'Android' : 'Windows'
            test.jvmArgs("-Xbootclasspath/a:${directory}/marks.jar", "-javaagent:${directory}/calls.jar=${directory}/${output}")
        }
    }
}
"""
    location = "'" + root.as_posix().replace("'", "\\'") + "'"
    (root / "trace.gradle").write_text(script.replace("@ROOT@", location), encoding="utf-8")
    print("Test init script", root / "trace.gradle")


def platform_marks(root, platform, targets, platforms):
    marks = Counter()
    for file in (root / platform).glob("*.tsv"):
        last = -1
        for line in local_file(root, file.relative_to(root)).read_text(encoding="utf-8").splitlines():
            if line.startswith("error\t"):
                raise SystemExit("Trace unavailable for " + line[6:])
            match = re.fullmatch(r"([0-9]+)\t([12])", line)
            if not match or not last < int(match[1]) < len(targets):
                raise SystemExit(f"Invalid record in {file.name}")
            last = int(match[1])
            site = targets[last]
            if platforms[site[0]] not in (platform, "Compose"):
                raise SystemExit(f"Wrong platform in {file.name}")
            marks[site] = max(marks[site], int(match[2]))
    if 2 not in marks.values():
        raise SystemExit("No recorded hits in " + platform)
    return marks


def calculate(root):
    data = checked_index(root)
    if files_digest() != local_file(root, "sources.sha256").read_text(encoding="ascii"):
        raise SystemExit("The UI or test sources changed during this measurement")
    controls = data["controls.csv"]
    targets, sites, platforms = site_map(controls)
    if (sites != local_file(root, "sites.tsv").read_text(encoding="utf-8") or
            json.dumps(targets) != local_file(root, "keys.json").read_text(encoding="utf-8")):
        raise SystemExit("Call positions do not match the inventory")
    fields = {tuple(row[name] for name in controls[0] if name != "indirect_reference"): row
              for row in data["fields.csv"]}
    traces = {platform: platform_marks(root, platform, targets, platforms) for platform in PLATFORMS}
    repeated = Counter((key(row), row["kind"]) for row in controls)
    totals = Counter()
    table = []
    for row in controls:
        if row["kind"] == "tag":
            continue
        entry = key(row)
        match = fields.get(tuple(row[name] for name in row if name != "indirect_reference"))
        result = {}
        for platform, marks in traces.items():
            state = ("unmapped", "loaded", "reached")[marks[entry]]
            if row["platform"] not in (platform, "Compose"):
                state = "-"
            elif repeated[entry, row["kind"]] > 1:
                state = "ambiguous"
            result[platform] = state
        reached = "reached" in result.values()
        group = "fields" if match else row["kind"]
        totals[group, "reached" if reached else "review"] += 1
        table.append({**row, **result, "group": group,
                      "label_or_resource": match["label_or_resource"] if match else "",
                      "tag_in_arguments": match["tag_in_arguments"] if match else ""})
    review = [row for row in table if "reached" not in (row["Android"], row["Windows"])]
    return totals, list(table[0]), {"visits.csv": table, "review.csv": review}


def verify(root):
    totals, columns, reports = calculate(root)
    for name, rows in reports.items():
        same_rows(root, name, columns, [[row[col] for col in columns] for row in rows])
    return {group: {"reached": totals[group, "reached"],
                    "total": totals[group, "reached"] + totals[group, "review"]}
            for group in sorted({key[0] for key in totals})}


def report(root):
    totals, columns, reports = calculate(root)
    for name, rows in reports.items():
        with (root / name).open("w", encoding="utf-8-sig", newline="") as stream:
            writer = csv.DictWriter(stream, fieldnames=columns, delimiter=";")
            writer.writeheader()
            writer.writerows(rows)
    for group in sorted({key[0] for key in totals}):
        print(f"{group:12} {totals[group, 'reached']:5} reached, {totals[group, 'review']:5} review")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=["prepare", "report", "verify"])
    parser.add_argument("directory", type=Path)
    parser.add_argument("--asm", type=Path)
    args = parser.parse_args()
    if args.command == "prepare":
        prepare(args.directory.resolve(), args.asm)
    elif args.command == "report":
        report(args.directory.resolve())
    else:
        print(json.dumps(verify(args.directory.resolve()), indent=2))
