"""Publish the already verified bundles, keeping the previous assets until the new public bytes match."""
import hashlib
import json
import os
import shutil
import subprocess
import time
from pathlib import Path

root = Path.cwd()
repo = "LernardDranrel/LerNET"
tag = "v1.2.0"
if os.environ.get("GITHUB_REPOSITORY") != repo or os.environ.get("GITHUB_ACTIONS") != "true":
    raise SystemExit("Run in the release job of the project.")
spec = json.loads((root / "release-1.2.0/release.json").read_text())
previous = json.loads((root / "release-1.2.0/prior.json").read_text())
new_ref, old_ref = spec["source"], previous["ref"]
staging = Path(os.environ["RUNNER_TEMP"]) / "swap-assets"
staging.mkdir(exist_ok=True)
packages = root / "packages"
names = list(previous["assets"])
changes = []

def call(*args, data=None):
    return subprocess.check_output(args, input=data, text=True).strip()

def api(path, method="GET", fields=None):
    args = ["gh", "api", f"repos/{repo}/{path}", "-X", method]
    if fields is not None: args.extend(["--input", "-"])
    result = call(*args, data=json.dumps(fields) if fields is not None else None)
    return json.loads(result) if result else {}

def sha(path):
    with path.open("rb") as source: return "sha256:" + hashlib.file_digest(source, "sha256").hexdigest()

def head():
    return api(f"git/ref/tags/{tag}")["object"]["sha"]

def move_tag(before, after):
    call("git", "fetch", "--no-tags", "origin", after)
    call("git", "push", f"--force-with-lease=refs/tags/{tag}:{before}", "origin", f"{after}:refs/tags/{tag}")

def rename(asset, name):
    changed = api(f"releases/assets/{asset}", "PATCH", {"name": name})
    if changed["name"] != name: raise RuntimeError(f"Unexpected result when renaming {name}")

def current_release():
    release = api(f"releases/tags/{tag}")
    if release["id"] != previous["id"] or release["draft"] or release["prerelease"]:
        raise RuntimeError("The live release changed since the upgrade test.")
    return release

def check_download(name, digest):
    target = staging / ("public-" + name)
    for attempt in range(5):
        url = f"https://github.com/{repo}/releases/download/{tag}/{name}?revision={new_ref}&attempt={attempt}"
        result = subprocess.run(["curl", "--silent", "--show-error", "--fail", "--location", "--retry", "2",
                                 "--max-time", "180", "--output", str(target), url])
        if result.returncode == 0 and sha(target) == digest: return
        time.sleep(3)
    raise RuntimeError(f"Published download differs: {name}")

subprocess.run(["sha256sum", "--check", "--strict", "SHA256SUMS-1.2.0.txt"], cwd=packages, check=True)
expected = {name: sha(packages / name) for name in names}
live = current_release()
assets = {a["name"]: a for a in live["assets"]}
if head() == new_ref and all(assets.get(name, {}).get("digest") == expected[name] for name in names):
    for name in names: check_download(name, expected[name])
    raise SystemExit(0)
if head() != old_ref or live.get("immutable"): raise RuntimeError("Previous tag or release policy changed")
for name, original in previous["assets"].items():
    if (assets.get(name, {}).get("id"), assets.get(name, {}).get("digest")) != (original["id"], original["digest"]):
        raise RuntimeError(f"The original {name} has changed; nothing replaced")

new_assets = {}
for name in names:
    incoming = name + ".incoming-" + new_ref[:8]
    source = staging / incoming
    found = assets.get(incoming)
    if found is None:
        shutil.copyfile(packages / name, source)
        call("gh", "release", "upload", tag, str(source), "--repo", repo)
        found = next(a for a in current_release()["assets"] if a["name"] == incoming)
    if found["digest"] != expected[name] or found["state"] != "uploaded":
        raise RuntimeError(f"Invalid staged asset: {name}")
    new_assets[name] = (found["id"], incoming)

ref_changed = False
notes_changed = False
try:
    if head() != old_ref: raise RuntimeError("Tag changed during staging")
    for name in names:
        original = previous["assets"][name]["id"]
        rename(original, name + ".previous-" + old_ref[:8])
        changes.append((original, name))
        asset, incoming = new_assets[name]
        rename(asset, name)
        changes.append((asset, incoming))
    move_tag(old_ref, new_ref)
    ref_changed = True
    notes = (root / "release-1.2.0/notes.md").read_text()
    arm = os.environ.get("ARM_TEST_RESULT") == "true"
    notes += ("\nУстановка и сохранение профиля проверены на Android ARM64.\n" if arm else
              "\nСистемный установщик Android проверил подпись и обновление релизного APK. Выбранный профиль и интерфейс проверены на эмуляторе x86-64 с соответствующими тестовыми библиотеками.\n")
    api(f'releases/{live["id"]}', "PATCH", {"body": notes, "make_latest": "true"})
    notes_changed = True
    public = {a["name"]: a for a in current_release()["assets"]}
    for name in names:
        if public[name]["id"] != new_assets[name][0] or public[name]["digest"] != expected[name]:
            raise RuntimeError(f"Release metadata differs: {name}")
        check_download(name, expected[name])
except Exception:
    if ref_changed: move_tag(new_ref, old_ref)
    for asset, name in reversed(changes): rename(asset, name)
    if notes_changed: api(f'releases/{live["id"]}', "PATCH", {"body": live["body"]})
    raise
for name in names:
    original = previous["assets"][name]["id"]
    # Only the previous IDs validated above are retired.
    api(f"releases/assets/{original}", "DELETE")
print(f"Verified the public tag and all {len(names)} files from {new_ref}.")
