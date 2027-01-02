#!/usr/bin/env python3
"""Generate docs/update.json from the two release APKs.

Usage:
    python3 scripts/update_manifest.py \
        --arm64 DSH-Lite-0.13.3-arm64.apk \
        --x86_64 DSH-Lite-0.13.3-x86_64.apk \
        --notes-file /path/to/update-notes.txt

The APK file names must already match the published Release asset names
(DSH-Lite-<version>-<arm64|x86_64>.apk). The versionCode/versionName come from
app/build.gradle.kts, while size and SHA-256 are computed from the APK files.
Publish the Release (and all four assets) before committing the generated
update.json, so clients never see a manifest whose download URL is still 404.
"""
import argparse
import hashlib
import json
import pathlib
import re
import sys
from pathlib import Path

ROOT = pathlib.Path(__file__).resolve().parent.parent
RELEASE_DOWNLOAD = "https://github.com/MaizioO123/dsh-lite-android/releases/download"
RELEASE_TAG = "https://github.com/MaizioO123/dsh-lite-android/releases/tag"
FLAVORS = {"arm64-v8a": "arm64", "x86_64": "x86_64"}


def gradle_version() -> tuple[int, str]:
    text = (ROOT / "app" / "build.gradle.kts").read_text(encoding="utf-8")
    code = re.search(r'versionCode\s*=\s*(\d+)', text)
    name = re.search(r'versionName\s*=\s*"([^"]+)"', text)
    if not code or not name:
        raise SystemExit("error: cannot read versionCode/versionName from app/build.gradle.kts")
    return int(code.group(1)), name.group(1)


def sha256_file(path: pathlib.Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def build_manifest(
    version_code: int,
    version_name: str,
    apks: dict[str, pathlib.Path],
    notes: str,
    release_url: str | None = None,
) -> dict:
    assets: dict[str, dict] = {}
    for abi, flavor in FLAVORS.items():
        path = apks[abi]
        expected_name = f"DSH-Lite-{version_name}-{flavor}.apk"
        if not path.is_file():
            raise SystemExit(f"error: APK not found: {path}")
        if path.name != expected_name:
            raise SystemExit(
                f"error: {path.name} must be named {expected_name} "
                "(use the published Release asset name)"
            )
        size = path.stat().st_size
        if size <= 0:
            raise SystemExit(f"error: APK is empty: {path}")
        assets[abi] = {
            "name": expected_name,
            "url": f"{RELEASE_DOWNLOAD}/v{version_name}/{expected_name}",
            "size": size,
            "sha256": sha256_file(path),
        }
    return {
        "schema": 1,
        "versionCode": version_code,
        "versionName": version_name,
        "releaseNotes": notes.strip(),
        "releaseUrl": release_url or f"{RELEASE_TAG}/v{version_name}",
        "assets": assets,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--arm64", required=True, type=pathlib.Path)
    parser.add_argument("--x86_64", required=True, type=pathlib.Path)
    notes = parser.add_mutually_exclusive_group(required=True)
    notes.add_argument("--notes-file", type=pathlib.Path, help="UTF-8 text shown in the update dialog")
    notes.add_argument("--notes", help="release notes text")
    parser.add_argument("--release-url", help="override the Release page URL")
    parser.add_argument("--output", type=pathlib.Path, default=ROOT / "docs" / "update.json")
    args = parser.parse_args()

    version_code, version_name = gradle_version()
    text = args.notes_file.read_text(encoding="utf-8") if args.notes_file else args.notes
    if not text or not text.strip():
        raise SystemExit("error: release notes must not be empty")

    manifest = build_manifest(
        version_code,
        version_name,
        {"arm64-v8a": args.arm64, "x86_64": args.x86_64},
        text,
        args.release_url,
    )
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"wrote {args.output}")
    print(f"versionCode {version_code} / versionName {version_name}")
    for abi, asset in manifest["assets"].items():
        print(f"{abi}: {asset['name']} size={asset['size']} sha256={asset['sha256']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
