#!/usr/bin/env python3
"""Write SHA256SUMS for DSH Lite release assets.

Usage: python3 scripts/release_checksums.py <asset-dir>

Only DSH-Lite-*.apk and DSH-Lite-Runtime-*.zip are included. Run this after
all APK / runtime-pack assets have been copied into the staging directory. The
result is a standard GNU coreutils checksum file:

    sha256sum -c SHA256SUMS
"""
import hashlib
import sys
from pathlib import Path


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: release_checksums.py <asset-dir>", file=sys.stderr)
        return 2
    root = Path(sys.argv[1])
    if not root.is_dir():
        print(f"error: not a directory: {root}", file=sys.stderr)
        return 1

    files = sorted(
        [*root.glob("DSH-Lite-*.apk"), *root.glob("DSH-Lite-Runtime-*.zip")],
        key=lambda path: path.name,
    )
    if not files:
        print(f"error: no release assets found in {root}", file=sys.stderr)
        return 1

    lines: list[str] = []
    for path in files:
        digest = hashlib.sha256()
        with path.open("rb") as handle:
            for chunk in iter(lambda: handle.read(1024 * 1024), b""):
                digest.update(chunk)
        lines.append(f"{digest.hexdigest()}  {path.name}")

    output = root / "SHA256SUMS"
    output.write_text("\n".join(lines) + "\n", encoding="ascii")
    print(f"wrote {output} ({len(files)} files)")
    for line in lines:
        print(line)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
