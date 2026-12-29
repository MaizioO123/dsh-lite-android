#!/usr/bin/env bash
# Copy runtime/build-runtime.sh outputs into the Gradle flavor source sets.
set -euo pipefail

ROOT="$(CDPATH= cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="${RUNTIME_OUT:-$ROOT/runtime-out}"

install_abi() { # abi flavor
  local abi="$1" flavor="$2"
  local src="$OUT/$abi"
  local app="$ROOT/app/src/$flavor"
  [[ -f "$src/rootfs-$abi.tar.xz" ]] || { echo "missing $src/rootfs-$abi.tar.xz (run runtime/build-runtime.sh $abi)" >&2; exit 1; }
  mkdir -p "$app/assets/runtime" "$app/jniLibs/$abi"
  cp -f "$src/rootfs-$abi.tar.xz" "$app/assets/runtime/"
  cp -f "$src/manifest.json" "$app/assets/runtime/"
  cp -f "$src/jniLibs/$abi/"*.so "$app/jniLibs/$abi/"
  echo "installed $abi assets into app/src/$flavor"
}

install_abi x86_64 x64
install_abi arm64-v8a arm64
echo "runtime assets ready; now run: ./gradlew :app:assembleArm64Debug :app:assembleX64Debug"
