#!/usr/bin/env bash
# Create runtime update packs (ZIP) that can be imported from DSH Lite settings
# without reinstalling the APK. The pack contains manifest.json + the rootfs
# tarball; PRoot native libraries stay in the APK.
#
# Usage: bash runtime/make-pack.sh [x86_64] [arm64-v8a]
set -euo pipefail

ROOT="$(CDPATH= cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="${RUNTIME_OUT:-$ROOT/runtime-out}"
if [[ $# -gt 0 ]]; then abis=("$@"); else abis=(x86_64 arm64-v8a); fi

for abi in "${abis[@]}"; do
  src="$OUT/$abi"
  [[ -f "$src/manifest.json" ]] || { echo "missing $src/manifest.json" >&2; exit 1; }
  dest="$OUT/runtime-pack-$abi.zip"
  python3 -I - "$src" "$dest" <<'PY'
import json
import os
import sys
import zipfile

src, dest = sys.argv[1], sys.argv[2]
with open(os.path.join(src, "manifest.json"), encoding="utf-8") as f:
    manifest = json.load(f)
rootfs = manifest.get("rootfs", "")
if not rootfs or "/" in rootfs or "\\" in rootfs:
    raise SystemExit("bad rootfs name in manifest")
rootfs_path = os.path.join(src, rootfs)
if not os.path.isfile(rootfs_path):
    raise SystemExit("missing " + rootfs_path)
with zipfile.ZipFile(dest, "w", compression=zipfile.ZIP_STORED) as z:
    z.write(os.path.join(src, "manifest.json"), "manifest.json")
    z.write(rootfs_path, rootfs)
print("packed %s (%s, DSH %s)" % (dest, manifest.get("abi"), manifest.get("dshVersion")))
PY
done
echo "runtime packs ready in $OUT"
