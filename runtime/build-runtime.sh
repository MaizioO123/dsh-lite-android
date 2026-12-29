#!/usr/bin/env bash
# Build the bundled PRoot runtime for DSH Lite: Ubuntu Base + Node + @deepseek-ai/dsh.
# Run on an x86_64 Linux host (or WSL) with Node.js (for npm), python3, curl, xz and dpkg-deb.
set -euo pipefail

BUILD_ROOT="${HOME}/dsh-lite-build"
ROOT="$(CDPATH= cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="${RUNTIME_OUT:-$ROOT/runtime-out}"
CACHE="$BUILD_ROOT/cache"
WORK="$BUILD_ROOT/work"
DSH_VERSION="${DSH_VERSION:-0.4.0-rc.2}"
NODE_VERSION="${NODE_VERSION:-24.22.3}"
UBUNTU_VERSION="${UBUNTU_VERSION:-24.04.5}"
PROOT_VERSION="5.1.107.106"
TALLOC_VERSION="2.6.0"
SHMEM_VERSION="0.7"
UBUNTU_MIRROR="https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release"
UBUNTU_ALT="https://mirrors.tuna.tsinghua.edu.cn/ubuntu-cdimage/ubuntu-base/releases/24.04/release"
NODE_MIRROR="https://nodejs.org/dist/v${NODE_VERSION}"
NODE_ALT="https://npmmirror.com/mirrors/node/v${NODE_VERSION}"
TERMUX_REPO="https://packages.termux.dev/apt/termux-main"

mkdir -p "$CACHE" "$WORK" "$OUT"
log() { printf '\n[%s] %s\n' "$(date +%H:%M:%S)" "$*"; }
die() { echo "ERROR: $*" >&2; exit 1; }

fetch() { # url dest sha256 [alt-url]
  local url="$1" dest="$2" want="$3" alt="${4:-}" got
  mkdir -p "$(dirname "$dest")"
  if [[ -f "$dest" && "$(sha256sum "$dest" | cut -d' ' -f1)" == "$want" ]]; then return 0; fi
  rm -f "$dest.part"
  if ! curl -fL --retry 3 --retry-delay 2 --connect-timeout 20 --max-time 1800 -sS -o "$dest.part" "$url"; then
    [[ -n "$alt" ]] || die "download failed: $url"
    log "primary failed, trying fallback: $alt"
    curl -fL --retry 3 --retry-delay 2 --connect-timeout 20 --max-time 1800 -sS -o "$dest.part" "$alt" || die "download failed: $alt"
  fi
  got="$(sha256sum "$dest.part" | cut -d' ' -f1)"
  [[ "$got" == "$want" ]] || die "sha256 mismatch for $dest: got=$got want=$want"
  mv "$dest.part" "$dest"
}

patch_dynstr() { # file old-string new-string (same total length after NUL padding)
  python3 -I - "$1" "$2" "$3" <<'PYEOF'
import sys
path, old, new = sys.argv[1], sys.argv[2].encode(), sys.argv[3].encode()
data = open(path, "rb").read()
old_nul = old + b"\0"
new_nul = new + b"\0" * (len(old_nul) - len(new))
if len(new_nul) != len(old_nul):
    raise SystemExit("replacement must not be longer than the original string")
if old_nul not in data:
    raise SystemExit("string not found: %r" % old)
open(path, "wb").write(data.replace(old_nul, new_nul))
print("patched %s: %s -> %s" % (path, old.decode(), new.decode()))
PYEOF
}

ubuntu_base() { # arch: arm64|amd64
  local arch="$1" name pin
  name="ubuntu-base-${UBUNTU_VERSION}-base-${arch}.tar.gz"
  case "$arch" in
    arm64) pin=a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2 ;;
    amd64) pin=e77b6f10c2590cef872b33ee9f635a0e3fd1f57fb074c0e52b5c7f56147a0c86 ;;
    *) die "bad ubuntu arch $arch" ;;
  esac
  fetch "$UBUNTU_MIRROR/$name" "$CACHE/ubuntu/$name" "$pin" "$UBUNTU_ALT/$name"
  printf '%s' "$CACHE/ubuntu/$name"
}

node_dist() { # arch: arm64|x64
  local arch="$1" name pin
  name="node-v${NODE_VERSION}-linux-${arch}.tar.xz"
  case "$arch" in
    arm64) pin=6e51a2ada00f0011cc266f65d98922b403d7ad88f809ca2aa615a5fe1ce6e86c ;;
    x64)   pin=4f2b175a6d53a5c617a80dba2676238a0688cef28c6da4eba35c7d844e66fcfb ;;
    *) die "bad node arch $arch" ;;
  esac
  fetch "$NODE_MIRROR/$name" "$CACHE/node/$name" "$pin" "$NODE_ALT/$name"
  printf '%s' "$CACHE/node/$name"
}

termux_deb() { # pkg version arch
  local pkg="$1" ver="$2" arch="$3" name="$1_$2_$3.deb" pool pin
  case "$pkg" in
    proot) pool=p; pin= ;;
    libtalloc) pool=libt;;
    libandroid-shmem) pool=liba;;
    *) die "bad pkg $pkg" ;;
  esac
  case "$pkg:$arch" in
    proot:aarch64) pin=0ac16044ed235e085e9f18ad834ae96220ef46d60a81449b60a65aa18de7c5fa ;;
    proot:x86_64) pin=e7d830fac451b3af5de9b86fb1aa593d6b63cd3c31794b794342f80347e60dfc ;;
    libtalloc:aarch64) pin=9e1a28ccd53d96cf3f45ee51275f006f642cada4ee551dc38a1a96d4978d753d ;;
    libtalloc:x86_64) pin=55769ac31bb6ff4ac4ef3df9e12d4d78a48ac788047d3b45581bdcf577c93fff ;;
    libandroid-shmem:aarch64) pin=0da3a24d558b93c92bcf8d611e0826a99ff96e396b148e6cdf33b47c47c57ff6 ;;
    libandroid-shmem:x86_64) pin=ffa9e4c87467b158b148d0ff92dda796aa038276c2075af3269cdcdb06f25797 ;;
    *) die "bad termux pkg/arch $pkg:$arch" ;;
  esac
  fetch "$TERMUX_REPO/pool/main/$pool/$pkg/$name" "$CACHE/termux/$name" "$pin"
  printf '%s' "$CACHE/termux/$name"
}

install_dsh_prefix() { # cpu: x64|arm64 ; prefix dir
  local cpu="$1" prefix="$2"
  if [[ -f "$prefix/node_modules/@deepseek-ai/dsh/package.json" ]]; then
    local got; got="$(node -p "require('$prefix/node_modules/@deepseek-ai/dsh/package.json').version" 2>/dev/null || true)"
    if [[ "$got" == "$DSH_VERSION" ]]; then log "DSH npm tree cached ($cpu, $DSH_VERSION)"; return 0; fi
  fi
  log "npm install @deepseek-ai/dsh@$DSH_VERSION (cpu=$cpu, ignore-scripts)"
  rm -rf "$prefix"; mkdir -p "$prefix"
  : > "$WORK/empty-user-npmrc"; : > "$WORK/empty-global-npmrc"
  (cd "$prefix" && npm install --prefix "$prefix" --cpu="$cpu" --os=linux --libc=glibc \
      --ignore-scripts --no-audit --no-fund --update-notifier=false --loglevel=warn \
      --save-exact --registry=https://registry.npmjs.org \
      --userconfig "$WORK/empty-user-npmrc" --globalconfig "$WORK/empty-global-npmrc" \
      "@deepseek-ai/dsh@$DSH_VERSION")
  local got; got="$(node -p "require('$prefix/node_modules/@deepseek-ai/dsh/package.json').version")"
  [[ "$got" == "$DSH_VERSION" ]] || die "installed dsh $got != $DSH_VERSION"
}

build_abi() {
  local abi="$1" uarch node_arch npm_cpu tarch
  case "$abi" in
    arm64-v8a) uarch=arm64; node_arch=arm64; npm_cpu=arm64; tarch=aarch64 ;;
    x86_64)    uarch=amd64; node_arch=x64;   npm_cpu=x64;   tarch=x86_64 ;;
    *) die "bad abi $abi" ;;
  esac
  log "=== building $abi ==="
  local base node prefix rootfs outdir jni
  base="$(ubuntu_base "$uarch")"
  node="$(node_dist "$node_arch")"
  local proot_deb talloc_deb shmem_deb
  proot_deb="$(termux_deb proot "$PROOT_VERSION" "$tarch")"
  talloc_deb="$(termux_deb libtalloc "$TALLOC_VERSION" "$tarch")"
  shmem_deb="$(termux_deb libandroid-shmem "$SHMEM_VERSION" "$tarch")"

  outdir="$OUT/$abi"; jni="$outdir/jniLibs/$abi"
  rm -rf "$outdir"; mkdir -p "$jni" "$outdir"
  local debx="$WORK/debs-$abi"; rm -rf "$debx"
  dpkg-deb -x "$proot_deb" "$debx"
  dpkg-deb -x "$talloc_deb" "$debx"
  dpkg-deb -x "$shmem_deb" "$debx"
  local tprefix="$debx/data/data/com.termux/files/usr"
  cp "$tprefix/bin/proot" "$jni/libproot.so"
  cp "$tprefix/libexec/proot/loader" "$jni/libproot-loader.so"
  cp "$tprefix/lib/libtalloc.so.$TALLOC_VERSION" "$jni/libtalloc.so"
  cp "$tprefix/lib/libandroid-shmem.so" "$jni/libandroid-shmem.so"
  chmod 0755 "$jni"/*.so
  patch_dynstr "$jni/libproot.so" libtalloc.so.2 libtalloc.so
  patch_dynstr "$jni/libtalloc.so" libtalloc.so.2 libtalloc.so
  log "jniLibs: $(ls -1 "$jni" | tr '\n' ' ')"

  prefix="$WORK/dsh-prefix-$npm_cpu"
  install_dsh_prefix "$npm_cpu" "$prefix"

  rootfs="$WORK/rootfs-$abi"
  rm -rf "$rootfs"; mkdir -p "$rootfs"
  log "extract ubuntu base ($uarch)"
  tar -xzf "$base" -C "$rootfs"
  log "extract node ($node_arch)"
  mkdir -p "$rootfs/opt/node"
  tar -xJf "$node" -C "$rootfs/opt/node" --strip-components=1
  # Runtime only: Node's C/C++ headers (67 MB unpacked) are not needed to run
  # DSH. Keep the binary, npm, licenses and shared files; drop the headers to
  # reduce APK size and first-launch extraction work.
  rm -rf "$rootfs/opt/node/include" "$rootfs/opt/node/share" \
         "$rootfs/opt/node/README.md" "$rootfs/opt/node/CHANGELOG.md"
  mkdir -p "$rootfs/usr/local/bin" "$rootfs/opt/dsh" "$rootfs/etc/dsh-lite" \
           "$rootfs/root/.dsh" "$rootfs/root/.l2s" "$rootfs/root/workspace" \
           "$rootfs/var/lib/dsh-lite/shm" "$rootfs/var/lib/dsh-lite/empty" \
           "$rootfs/opt/dsh-lite/direct" "$rootfs/tmp"
  cp -a "$prefix/." "$rootfs/opt/dsh/"
  # Source maps are debugging artifacts only; the DSH web UI and CLI do not
  # need them at runtime. Dropping them saves over 100 MB unpacked (~10 MB
  # compressed) and reduces first-launch extraction work.
  find "$rootfs/opt/dsh" -type f -name '*.map' -delete
  ln -sfn /opt/node/bin/node "$rootfs/usr/local/bin/node"
  ln -sfn /opt/node/bin/npm "$rootfs/usr/local/bin/npm"
  ln -sfn /opt/node/bin/npx "$rootfs/usr/local/bin/npx"
  ln -sfn /opt/node/bin/corepack "$rootfs/usr/local/bin/corepack"
  cat > "$rootfs/usr/local/bin/dsh" <<'EOF'
#!/bin/sh
# dsh-lite shim: run bundled DeepSeek Harness with bundled Node.
exec /opt/node/bin/node /opt/dsh/node_modules/@deepseek-ai/dsh/lib/bin.js "$@"
EOF
  chmod 0755 "$rootfs/usr/local/bin/dsh"
  local dns_src="$ROOT/runtime/direct"
  if [[ -f "$dns_src/dns.mjs" && -f "$dns_src/proot-dns.mjs" ]]; then
    cp "$dns_src/dns.mjs" "$dns_src/proot-dns.mjs" "$rootfs/opt/dsh-lite/direct/"
    chmod 0644 "$rootfs/opt/dsh-lite/direct/"*.mjs
  else
    die "DNS preload files not found at $dns_src"
  fi
  cat > "$rootfs/etc/resolv.conf" <<'EOF'
nameserver 223.5.5.5
nameserver 119.29.29.29
nameserver 8.8.8.8
options timeout:2 attempts:2
EOF
  cat > "$rootfs/etc/hosts" <<'EOF'
127.0.0.1 localhost
::1 localhost ip6-localhost ip6-loopback
EOF
  printf 'localhost\n' > "$rootfs/etc/hostname"
  cat > "$rootfs/etc/dsh-lite/web.patch.yml" <<'EOF'
# Add preview-time profile overrides here (passed with --patch by the app).
EOF
  chmod 0700 "$rootfs/root" "$rootfs/root/.dsh" "$rootfs/root/.l2s"
  chmod 0755 "$rootfs/root/workspace" "$rootfs/var/lib/dsh-lite/empty"
  chmod 1777 "$rootfs/var/lib/dsh-lite/shm" "$rootfs/tmp"
  # sanity: node + dsh present in guest tree
  [[ -x "$rootfs/opt/node/bin/node" ]] || die "node missing in rootfs"
  [[ -f "$rootfs/opt/dsh/node_modules/@deepseek-ai/dsh/lib/bin.js" ]] || die "dsh bin.js missing in rootfs"
  log "pack rootfs -> rootfs-$abi.tar.xz"
  tar -C "$rootfs" -I "xz -T4 -6" -cf "$outdir/rootfs-$abi.tar.xz" .
  local sha bytes
  sha="$(sha256sum "$outdir/rootfs-$abi.tar.xz" | cut -d' ' -f1)"
  bytes="$(stat -c%s "$outdir/rootfs-$abi.tar.xz")"
  cat > "$outdir/manifest.json" <<EOF
{
  "schema": 1,
  "runtimeVersion": "preview-dsh${DSH_VERSION}-node${NODE_VERSION}-ubuntu${UBUNTU_VERSION}",
  "abi": "$abi",
  "dshVersion": "$DSH_VERSION",
  "nodeVersion": "$NODE_VERSION",
  "ubuntuVersion": "$UBUNTU_VERSION",
  "prootVersion": "$PROOT_VERSION",
  "rootfs": "rootfs-$abi.tar.xz",
  "rootfsSha256": "$sha",
  "rootfsBytes": $bytes
}
EOF
  log "$abi done: archive $(du -h "$outdir/rootfs-$abi.tar.xz" | cut -f1), sha=$sha"
}

main() {
  local -a abis=("$@"); [[ ${#abis[@]} -gt 0 ]] || abis=(x86_64 arm64-v8a)
  for abi in "${abis[@]}"; do build_abi "$abi"; done
  log "ALL DONE"
}
main "$@"
