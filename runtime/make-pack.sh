#!/usr/bin/env bash
# Create signed runtime update packs (ZIP) that can be imported from DSH Lite
# settings without reinstalling the APK. The pack contains manifest.json,
# manifest.sig (ECDSA P-256 over the exact manifest bytes), and the rootfs
# tarball; PRoot native libraries stay in the APK.
#
# Usage: bash runtime/make-pack.sh [x86_64] [arm64-v8a]
# Signing key: RUNTIME_SIGNING_KEY or ~/.config/dsh-lite/runtime-signing-key.pem
set -euo pipefail

ROOT="$(CDPATH= cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="${RUNTIME_OUT:-$ROOT/runtime-out}"
KEY="${RUNTIME_SIGNING_KEY:-$HOME/.config/dsh-lite/runtime-signing-key.pem}"
[[ -f "$KEY" ]] || {
  echo "missing runtime signing key: $KEY" >&2
  echo "set RUNTIME_SIGNING_KEY to the ECDSA P-256 private key PEM" >&2
  exit 1
}
if [[ $# -gt 0 ]]; then abis=("$@"); else abis=(x86_64 arm64-v8a); fi

for abi in "${abis[@]}"; do
  src="$OUT/$abi"
  [[ -f "$src/manifest.json" ]] || { echo "missing $src/manifest.json" >&2; exit 1; }
  dest="$OUT/runtime-pack-$abi.zip"
  python3 -I - "$src" "$dest" "$KEY" <<'PY'
import base64
import json
import os
import subprocess
import sys
import tempfile
import zipfile

src, dest, key = sys.argv[1], sys.argv[2], sys.argv[3]
manifest_path = os.path.join(src, "manifest.json")
with open(manifest_path, encoding="utf-8") as f:
    manifest = json.load(f)
rootfs = manifest.get("rootfs", "")
if not rootfs or "/" in rootfs or "\\" in rootfs:
    raise SystemExit("bad rootfs name in manifest")
rootfs_path = os.path.join(src, rootfs)
if not os.path.isfile(rootfs_path):
    raise SystemExit("missing " + rootfs_path)
with tempfile.NamedTemporaryFile(prefix="dsh-lite-runtime-sig-") as sigfile:
    subprocess.run(
        ["openssl", "dgst", "-sha256", "-sign", key, "-out", sigfile.name, manifest_path],
        check=True,
    )
    signature = base64.b64encode(open(sigfile.name, "rb").read()).decode("ascii")
with zipfile.ZipFile(dest, "w", compression=zipfile.ZIP_STORED) as z:
    z.write(manifest_path, "manifest.json")
    z.writestr("manifest.sig", signature)
    z.write(rootfs_path, rootfs)
print("packed %s (%s, DSH %s, signed)" % (dest, manifest.get("abi"), manifest.get("dshVersion")))
PY
done
echo "runtime packs ready in $OUT"
