#!/usr/bin/env python3
"""Check that the app version is consistent across Gradle, README, docs and CHANGELOG."""
import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent


def read(rel: str) -> str:
    return (ROOT / rel).read_text(encoding="utf-8")


def main() -> int:
    errors: list[str] = []

    gradle = read("app/build.gradle.kts")
    m = re.search(r'versionName\s*=\s*"([^"]+)"', gradle)
    if not m:
        print("error: versionName not found in app/build.gradle.kts")
        return 1
    version = m.group(1)
    c = re.search(r'versionCode\s*=\s*(\d+)', gradle)
    if not c:
        print("error: versionCode not found in app/build.gradle.kts")
        return 1
    version_code = int(c.group(1))

    readme = read("README.md")
    docs = read("docs/index.html")
    changelog = read("CHANGELOG.md")

    expected_readme = f"当前版本 **v{version}**"
    if expected_readme not in readme:
        errors.append(f"README.md is missing: {expected_readme}")

    m = re.search(r'<div class="ver">v([^<]+)</div>', docs)
    if not m:
        errors.append("docs/index.html is missing the <div class=\"ver\"> element")
    elif m.group(1) != version:
        errors.append(f"docs/index.html version is v{m.group(1)}, expected v{version}")

    apk = f"DSH-Lite-{version}-arm64.apk"
    if apk not in readme:
        errors.append(f"README.md is missing install file name: {apk}")
    if apk not in docs:
        errors.append(f"docs/index.html is missing install file name: {apk}")

    if f"## [{version}]" not in changelog:
        errors.append(f"CHANGELOG.md has no '## [{version}]' entry")

    update_path = ROOT / "docs" / "update.json"
    if not update_path.is_file():
        errors.append("docs/update.json is missing (run scripts/update_manifest.py)")
    else:
        try:
            update = json.loads(update_path.read_text(encoding="utf-8"))
        except (ValueError, OSError) as exc:
            errors.append(f"docs/update.json is not valid JSON: {exc}")
            update = {}
        if update:
            if update.get("schema") != 1:
                errors.append("docs/update.json schema must be 1")
            if update.get("versionName") != version:
                errors.append(f"docs/update.json versionName is {update.get('versionName')}, expected {version}")
            if update.get("versionCode") != version_code:
                errors.append(
                    f"docs/update.json versionCode is {update.get('versionCode')}, expected {version_code}"
                )
            if not isinstance(update.get("releaseNotes"), str) or not update["releaseNotes"].strip():
                errors.append("docs/update.json releaseNotes must not be empty")
            expected_release = f"https://github.com/MaizioO123/dsh-lite-android/releases/tag/v{version}"
            if update.get("releaseUrl") != expected_release:
                errors.append(f"docs/update.json releaseUrl must be {expected_release}")
            assets = update.get("assets")
            if not isinstance(assets, dict):
                assets = {}
                errors.append("docs/update.json assets must be an object")
            for abi, flavor in (("arm64-v8a", "arm64"), ("x86_64", "x86_64")):
                asset = assets.get(abi)
                if not isinstance(asset, dict):
                    errors.append(f"docs/update.json has no {abi} asset")
                    continue
                expected_name = f"DSH-Lite-{version}-{flavor}.apk"
                expected_url = (
                    "https://github.com/MaizioO123/dsh-lite-android/releases/download/"
                    f"v{version}/{expected_name}"
                )
                if asset.get("name") != expected_name:
                    errors.append(f"docs/update.json {abi} asset name must be {expected_name}")
                if asset.get("url") != expected_url:
                    errors.append(f"docs/update.json {abi} asset URL must be {expected_url}")
                size = asset.get("size")
                if not isinstance(size, int) or isinstance(size, bool) or size <= 0:
                    errors.append(f"docs/update.json {abi} asset size must be a positive integer")
                sha = asset.get("sha256")
                if not isinstance(sha, str) or not re.fullmatch(r"[0-9a-f]{64}", sha):
                    errors.append(f"docs/update.json {abi} asset sha256 must be 64 lowercase hex digits")

    if errors:
        for e in errors:
            print(f"error: {e}")
        return 1
    print(f"version consistency OK: {version}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
