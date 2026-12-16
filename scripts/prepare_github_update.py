"""Prepare or check the public GitHub update.json locally. Never uploads files."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
ANDROID = "{http://schemas.android.com/apk/res/android}"
RELEASES = "https://github.com/CYNIC-CREEP/Eat_record/releases/download"
PACKAGE = "com.eatrecord.app"
VERSION_PART = r"(?:0|[1-9][0-9]{0,8})"
STABLE_VERSION = re.compile(r"\.".join([VERSION_PART] * 3))


def release_version(root, tag):
    manifest = ET.parse(root / "AndroidManifest.xml").getroot()
    version = manifest.get(ANDROID + "versionName", "")
    code = int(manifest.get(ANDROID + "versionCode", "0"))
    if not STABLE_VERSION.fullmatch(version) or not 0 < code <= 2_147_483_647:
        raise ValueError("Only stable x.y.z versions with a positive versionCode are eligible")
    if tag != "v" + version or manifest.get("package") != PACKAGE:
        raise ValueError("Release tag or package differs from AndroidManifest.xml")
    notes = (root / "src/com/eatrecord/app/ReleaseNotes.java").read_text(encoding="utf-8")
    entries = re.findall(r'^\s*\{\s*"([^"]+)"', notes, re.MULTILINE)
    if not entries or entries[-1] != version:
        raise ValueError("Latest ReleaseNotes entry differs from AndroidManifest.xml")
    return version, code


def inspect_apk(root, apk, aapt2, version, code):
    badging = subprocess.check_output([aapt2, "dump", "badging", apk], encoding="utf-8")
    package = re.search(r"^package: (.+)$", badging, re.MULTILINE)
    fields = dict(re.findall(r"(\w+)='([^']*)'", package[1])) if package else {}
    if (fields.get("name"), fields.get("versionName"), fields.get("versionCode")) != (
            PACKAGE, version, str(code)) or "application-debuggable" in badging:
        raise ValueError("APK package/version mismatch or debuggable APK")
    # Reuse the ordinary APK checks for QA isolation, asset integrity, size and full SHA-256.
    report = json.loads(subprocess.check_output([sys.executable, root / "scripts/verify-food-apk.py", apk]))
    return report["bytes"], report["sha256"]


def channel_notes(path, expected):
    data = json.loads(path.read_text(encoding="utf-8-sig"))
    if not isinstance(data, dict):
        raise ValueError(f"{path.name} must be an object")
    for key, value in expected.items():
        if type(data.get(key)) is not type(value) or data[key] != value:
            raise ValueError(f"{path.name} does not match the release: {key}")
    notes = data.get("notes")
    if not isinstance(notes, list) or not notes or not all(isinstance(n, str) and n.strip() for n in notes):
        raise ValueError(f"{path.name} requires nonempty notes")
    return notes


def prepare(root, tag, aapt2, check=False):
    version, code = release_version(root, tag)
    name = f"EatRecord-{version}.apk"
    apk = root / "dist" / name
    if apk.resolve(strict=True).name != name:
        raise ValueError("APK filename mismatch")
    size, digest = inspect_apk(root, apk, aapt2, version, code)
    fields = dict(versionCode=code, versionName=version, apkUrl=f"{RELEASES}/{tag}/{name}",
                  sha256=digest, apkSize=size)
    notes = channel_notes(root / "server/update.json", fields)
    if notes != channel_notes(root / "server/guest-update.json", fields):
        raise ValueError("OpenList release notes differ")
    # Only publish the shared release fields. Neither OpenList path belongs on GitHub.
    data = dict(fields, apkName=name, notes=notes)
    payload = (json.dumps(data, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
    if len(payload) > 262_144:
        raise ValueError("update.json exceeds the client size limit")
    target = root / "build/github-release" / tag / "update.json"
    if not check and not target.exists():
        target.parent.mkdir(parents=True, exist_ok=True)
        with target.open("xb") as output:
            output.write(payload)
    if target.read_bytes() != payload:
        raise ValueError(f"Stale or changed release manifest, inspect before replacing: {target}")
    return target


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tag", required=True, help="Expected GitHub release tag, e.g. v0.6.3")
    parser.add_argument("--aapt2", required=True, type=Path, help="aapt2 from the selected Build Tools")
    parser.add_argument("--check", action="store_true", help="Verify the staged file without writing")
    args = parser.parse_args()
    try:
        target = prepare(ROOT, args.tag, args.aapt2, args.check)
        payload = target.read_bytes()
    except (OSError, ValueError, ET.ParseError, subprocess.CalledProcessError) as exc:
        parser.error(str(exc))
    print(f"{target}  {len(payload)} bytes  sha256:{hashlib.sha256(payload).hexdigest()}")


if __name__ == "__main__":
    main()
