#!/usr/bin/env python3
"""Check that the app version is consistent across Gradle, README, docs and CHANGELOG."""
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

    if errors:
        for e in errors:
            print(f"error: {e}")
        return 1
    print(f"version consistency OK: {version}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
