#!/usr/bin/env bash
# End-to-end regression for PRoot --link2symlink storage and DSH session listing.
#
# Seeds a synthetic DSH session whose log is a PRoot fake-link chain
# (visible symlink -> .l2s intermediate -> .l2s final file) under the
# bind-mounted userdata, reads the whole log through the bundled PRoot binary,
# adds the session to workspace.json, restarts the app, and verifies that the
# real DSH sidebar lists one more session.
#
# DSH requires the first Zstandard frame of a session log to contain exactly
# the header line; the remaining events live in a second frame.
#
# EMULATOR ONLY: this script uses `adb root`, edits app-private userdata and
# runs the bundled PRoot binary. Never run it against a real device with data
# you care about.
set -euo pipefail

PKG=com.dshlite.preview
SID=session-00000000-0000-4000-8000-000000000132
DEVICE_TMP=/data/local/tmp/prreg-e2e
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
FIXTURE="$HERE/fixtures/prreg-session.v4.jsonl.zstd"
ADB=${ADB:-adb}
PYTHON=${PYTHON:-python3}
APK=${1:-}

log() { printf '[prroot-regression] %s\n' "$*"; }
fail() { printf '[prroot-regression] ERROR: %s\n' "$*" >&2; exit 1; }

TMP=$(mktemp -d)
SAFE_TO_CLEAN=0

write_device_scripts() {
  cat > "$TMP/setup.sh" <<'SH'
#!/system/bin/sh
set -e
APP=/data/user/0/com.dshlite.preview
FILES=$APP/files
D=$FILES/userdata/dsh
SID=session-00000000-0000-4000-8000-000000000132
S=$D/sessions/--root-workspace--/$SID
rm -rf "$S"
mkdir -p "$S"
cp /data/local/tmp/prreg-e2e/session.v4.jsonl.zstd "$S/.l2s.session.v4.jsonl.zstd.prreg0001.0001"
ln -s ".l2s.session.v4.jsonl.zstd.prreg0001.0001" "$S/.l2s.session.v4.jsonl.zstd.prreg0001"
ln -s ".l2s.session.v4.jsonl.zstd.prreg0001" "$S/session.v4.jsonl.zstd"
UID_APP=$(stat -c %u "$D")
CTX=$(ls -Zd "$D" | cut -d' ' -f1)
chown -R "$UID_APP:$UID_APP" "$S"
chown -h "$UID_APP:$UID_APP" "$S/.l2s.session.v4.jsonl.zstd.prreg0001" "$S/session.v4.jsonl.zstd"
chcon -R "$CTX" "$S"
chcon -h "$CTX" "$S/.l2s.session.v4.jsonl.zstd.prreg0001" "$S/session.v4.jsonl.zstd"
cp /data/local/tmp/prreg-e2e/workspace.json "$D/storages/workspace.json"
chown "$UID_APP:$UID_APP" "$D/storages/workspace.json"
chcon "$CTX" "$D/storages/workspace.json"
SH

  cat > "$TMP/read.sh" <<'SH'
#!/system/bin/sh
set -e
APP=/data/user/0/com.dshlite.preview
FILES=$APP/files
ROOTFS=$FILES/runtime/rootfs
D=$FILES/userdata/dsh
WS=$FILES/userdata/workspace
P=$(pm path com.dshlite.preview | sed 's/^package://')
BASE=${P%/base.apk}
ABI=$(getprop ro.product.cpu.abi)
NATIVE=$BASE/lib/$ABI
if [ ! -f "$NATIVE/libproot.so" ]; then
  for d in "$BASE"/lib/*; do
    if [ -f "$d/libproot.so" ]; then NATIVE=$d; break; fi
  done
fi
TMP=/data/local/tmp/prreg-e2e/proot-tmp
mkdir -p "$TMP"
export PROOT_LOADER=$NATIVE/libproot-loader.so
export LD_LIBRARY_PATH=$NATIVE
export PROOT_TMP_DIR=$TMP
SID=session-00000000-0000-4000-8000-000000000132
"$NATIVE/libproot.so" --kill-on-exit --link2symlink --sysvipc -L -0 \
  --rootfs="$ROOTFS" --cwd=/root \
  -b /dev -b /dev/urandom:/dev/random -b /proc -b /proc/self/fd:/dev/fd \
  -b /proc/self/fd/0:/dev/stdin -b /proc/self/fd/1:/dev/stdout -b /proc/self/fd/2:/dev/stderr \
  -b /sys -b "$ROOTFS/var/lib/dsh-lite/empty:/sys/fs/selinux" -b "$ROOTFS/var/lib/dsh-lite/shm:/dev/shm" \
  -b /system -b /apex \
  -b "$D:/root/.dsh" -b "$WS:/root/workspace" \
  /usr/bin/env -i HOME=/root USER=root LOGNAME=root SHELL=/bin/bash \
  PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin LANG=C.UTF-8 TERM=xterm-256color \
  TMPDIR=/tmp DSH_HOME=/root/.dsh XDG_DATA_DIRS=/usr/local/share:/usr/share:/system \
  /bin/sh -c "cat /root/.dsh/sessions/--root-workspace--/$SID/session.v4.jsonl.zstd > /root/workspace/prreg-read.out && echo PRROOT_READ_OK"
SH

  cat > "$TMP/cleanup.sh" <<'SH'
#!/system/bin/sh
APP=/data/user/0/com.dshlite.preview
FILES=$APP/files
D=$FILES/userdata/dsh
WS=$FILES/userdata/workspace
SID=session-00000000-0000-4000-8000-000000000132
S=$D/sessions/--root-workspace--/$SID
rm -rf "$S"
rm -f "$D/storages/session_projcache/sessions/$SID.json"
rm -f "$WS/prreg-read.out"
if [ -f /data/local/tmp/prreg-e2e/workspace.orig.json ]; then
  UID_APP=$(stat -c %u "$D")
  CTX=$(ls -Zd "$D" | cut -d' ' -f1)
  cp /data/local/tmp/prreg-e2e/workspace.orig.json "$D/storages/workspace.json"
  chown "$UID_APP:$UID_APP" "$D/storages/workspace.json"
  chcon "$CTX" "$D/storages/workspace.json"
fi
rm -rf /data/local/tmp/prreg-e2e
SH
}

cleanup() {
  local rc=$?
  if [ "$SAFE_TO_CLEAN" = "1" ]; then
    "$ADB" shell "am force-stop $PKG" >/dev/null 2>&1 || true
    "$ADB" push "$TMP/cleanup.sh" "$DEVICE_TMP/cleanup.sh" >/dev/null 2>&1 || true
    "$ADB" shell "sh $DEVICE_TMP/cleanup.sh" >/dev/null 2>&1 || true
  fi
  rm -rf "$TMP"
  exit "$rc"
}
trap cleanup EXIT

ready_count() {
  "$ADB" shell "grep -c 'ready on 127.0.0.1:3080' /data/user/0/$PKG/files/logs/dsh.log 2>/dev/null || echo 0" 2>/dev/null |
    tr -d '\r' | tail -n 1
}

launch_app() {
  "$ADB" shell "input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard; am start -n $PKG/.MainActivity" >/dev/null 2>&1 || true
}

wait_ready() {
  local before=${1:-0}
  local count
  for _ in $(seq 1 240); do
    sleep 5
    count=$(ready_count)
    count=${count:-0}
    if [ "$count" -gt "$before" ]; then return 0; fi
  done
  return 1
}

dump_ui() {
  "$ADB" shell "uiautomator dump /data/local/tmp/prreg-e2e/ui.xml" > "$TMP/dump.out" 2>&1 || return 1
  "$ADB" exec-out cat /data/local/tmp/prreg-e2e/ui.xml > "$TMP/ui.xml" 2>/dev/null || return 1
  [ -s "$TMP/ui.xml" ]
}

node_center() {
  "$PYTHON" - "$1" "$2" <<'PY'
import re
import sys
import xml.etree.ElementTree as ET

path, label = sys.argv[1], sys.argv[2]
try:
    root = ET.parse(path).getroot()
except Exception:
    sys.exit(2)
for node in root.iter('node'):
    attrib = node.attrib
    if attrib.get('text') == label or attrib.get('content-desc') == label:
        bounds = [int(v) for v in re.findall(r'-?\d+', attrib.get('bounds', ''))]
        if len(bounds) == 4:
            print((bounds[0] + bounds[2]) // 2, (bounds[1] + bounds[3]) // 2)
            sys.exit(0)
sys.exit(1)
PY
}

tap_label() {
  local xy
  if xy=$(node_center "$TMP/ui.xml" "$1"); then
    "$ADB" shell "input tap $xy" >/dev/null 2>&1 || true
    return 0
  fi
  return 1
}

wait_main_ui() {
  local attempt
  local dump_failures=0
  for attempt in $(seq 1 80); do
    sleep 3
    if ! dump_ui; then
      dump_failures=$((dump_failures + 1))
      if [ $((attempt % 10)) -eq 0 ]; then
        log "UI dump failed ${dump_failures} time(s) by attempt ${attempt}"
      fi
      continue
    fi
    # A fresh install shows the Preview Notice first and then the Get started
    # sign-in prompt. Both block the sidebar until dismissed.
    if grep -q 'Preview Notice' "$TMP/ui.xml" && grep -q 'text="Continue"' "$TMP/ui.xml"; then
      tap_label "Continue"
      sleep 2
      continue
    fi
    if grep -q 'Get started' "$TMP/ui.xml" && grep -q 'text="Close"' "$TMP/ui.xml"; then
      tap_label "Close"
      sleep 2
      continue
    fi
    if grep -qE 'Open sidebar|Collapse sidebar' "$TMP/ui.xml"; then
      return 0
    fi
    if [ $((attempt % 10)) -eq 0 ]; then
      log "still waiting for DSH UI at attempt ${attempt}: $(grep -o 'text="[^"]*"' "$TMP/ui.xml" | head -n 4 | tr '\n' ' ')"
    fi
  done
  log "UI wait exhausted; dump failures: ${dump_failures}; last uiautomator output: $(cat "$TMP/dump.out" 2>/dev/null | tail -n 2 | tr '\n' ' ')"
  return 1
}

diagnose_ui_failure() {
  {
    echo "=== adb devices"
    "$ADB" devices -l 2>&1 || true
    echo "=== current focus"
    "$ADB" shell "dumpsys window | grep -m1 mCurrentFocus" 2>&1 || true
    echo "=== last uiautomator output"
    cat "$TMP/dump.out" 2>/dev/null || true
    echo
    echo "=== fresh uiautomator attempt"
    "$ADB" shell "uiautomator dump /sdcard/prreg-diagnose.xml" 2>&1 | tail -n 4 || true
    echo "=== ui xml excerpt"
    "$ADB" exec-out cat /sdcard/prreg-diagnose.xml 2>/dev/null | head -c 4000 || true
    echo
    echo "=== dsh.log tail"
    "$ADB" shell "tail -n 30 /data/user/0/$PKG/files/logs/dsh.log 2>/dev/null" 2>&1 || true
    echo "=== logcat tail"
    "$ADB" logcat -d -t 200 2>/dev/null | tail -n 80 || true
  } > prroot-diagnostics.txt 2>&1
  "$ADB" exec-out screencap -p > prroot-failure.png 2>/dev/null || true
  log "wrote prroot-diagnostics.txt / prroot-failure.png"
}

open_sidebar() {
  if grep -q 'Collapse sidebar' "$TMP/ui.xml"; then return 0; fi
  local xy
  if xy=$(node_center "$TMP/ui.xml" "Open sidebar"); then
    "$ADB" shell "input tap $xy" >/dev/null 2>&1 || true
  fi
  for _ in $(seq 1 25); do
    sleep 1
    dump_ui || continue
    if grep -qE 'Workspaces|Add workspace|Session actions for' "$TMP/ui.xml"; then
      return 0
    fi
  done
  return 1
}

session_markers() {
  grep -o 'Session actions for' "$TMP/ui.xml" | wc -l | tr -d ' ' || true
}

write_device_scripts

"$ADB" wait-for-device

# Never run the destructive part against a physical device.
if [ "$("$ADB" shell getprop ro.kernel.qemu 2>/dev/null | tr -d '\r')" != "1" ]; then
  fail "refusing to run: target is not an Android emulator"
fi

if [ -n "$APK" ]; then
  log "installing $APK"
  "$ADB" install -r -t "$APK" >/dev/null || fail "APK installation failed"
fi

# App-private directories and the bundled PRoot binary need root on the
# userdebug emulator images used by CI. adb root restarts adbd.
"$ADB" root >/dev/null 2>&1 || true
"$ADB" wait-for-device
sleep 2
"$ADB" shell "mkdir -p $DEVICE_TMP"

# ---- baseline: the current DSH sidebar session count ---------------------
"$ADB" shell "am force-stop $PKG" >/dev/null 2>&1 || true
sleep 1
base_ready=$(ready_count)
launch_app
if ! wait_ready "$base_ready"; then
  fail "engine did not become ready for the baseline run"
fi
if ! wait_main_ui; then
  diagnose_ui_failure
  fail "DSH main UI did not become ready for the baseline run"
fi
if ! open_sidebar; then
  fail "could not open the DSH sidebar for the baseline run"
fi
before=$(session_markers)
log "sidebar session markers before seeding: $before"

# ---- seed a co-located PRoot fake-link session and stop the engine -------
"$ADB" shell "am force-stop $PKG" >/dev/null 2>&1 || true
sleep 1

WS_REMOTE=/data/user/0/$PKG/files/userdata/dsh/storages/workspace.json
if ! "$ADB" exec-out cat "$WS_REMOTE" > "$TMP/workspace.orig.json" || [ ! -s "$TMP/workspace.orig.json" ]; then
  fail "workspace.json was not found; DSH did not initialize the default Workspace"
fi
"$PYTHON" - "$TMP/workspace.orig.json" "$TMP/workspace.json" "$SID" <<'PY'
import datetime
import json
import sys

src, dst, sid = sys.argv[1:4]
with open(src, encoding='utf-8') as fh:
    doc = json.load(fh)
global_state = doc.setdefault('global', {})
tables = doc.setdefault('tables', {})
workspaces = tables.setdefault('workspaces', {})
environments = tables.setdefault('environments', {})
ids = global_state.get('workspaceIds') or []
now = datetime.datetime.now(datetime.timezone.utc).strftime('%Y-%m-%dT%H:%M:%S.000Z')

def main_path(record):
    env = environments.get(record.get('defaultEnvironmentId'), {})
    resources = env.get('resources') if isinstance(env, dict) else None
    if resources and isinstance(resources[0], dict):
        return resources[0].get('path')
    return None

target = None
for wid in ids:
    record = workspaces.get(wid)
    if not isinstance(record, dict):
        continue
    if main_path(record) == '/root/workspace':
        target = wid
        break

# A fresh install has an initialized but empty registry. Create a synthetic
# Workspace for /root/workspace so the seeded session has a group to join.
if target is None:
    target = 'prreg-workspace-0132'
    if target not in workspaces:
        env_id = 'prreg-env-0132'
        environments[env_id] = {
            'resources': [{'kind': 'dir', 'path': '/root/workspace'}],
            'createdAt': now,
            'updatedAt': now,
        }
        workspaces[target] = {
            'title': 'PRoot Regression',
            'defaultEnvironmentId': env_id,
            'sessionIds': [],
            'createdAt': now,
            'updatedAt': now,
        }
    if target not in ids:
        ids.append(target)
    global_state['workspaceIds'] = ids

record = workspaces[target]
sessions = record.setdefault('sessionIds', [])
if sid not in sessions:
    sessions.insert(0, sid)
record['updatedAt'] = now
with open(dst, 'w', encoding='utf-8') as fh:
    json.dump(doc, fh, ensure_ascii=False, indent=2)
    fh.write('\n')
PY

"$ADB" push "$TMP/setup.sh" "$DEVICE_TMP/setup.sh" >/dev/null
"$ADB" push "$TMP/read.sh" "$DEVICE_TMP/read.sh" >/dev/null
"$ADB" push "$TMP/cleanup.sh" "$DEVICE_TMP/cleanup.sh" >/dev/null
"$ADB" push "$FIXTURE" "$DEVICE_TMP/session.v4.jsonl.zstd" >/dev/null
"$ADB" push "$TMP/workspace.orig.json" "$DEVICE_TMP/workspace.orig.json" >/dev/null
"$ADB" push "$TMP/workspace.json" "$DEVICE_TMP/workspace.json" >/dev/null

SAFE_TO_CLEAN=1
"$ADB" shell "sh $DEVICE_TMP/setup.sh" >/dev/null

link=$("$ADB" shell "readlink /data/user/0/$PKG/files/userdata/dsh/sessions/--root-workspace--/$SID/session.v4.jsonl.zstd" 2>/dev/null | tr -d '\r')
case "$link" in
  .l2s.*) ;;
  *) fail "seeded session log is not a co-located PRoot fake-link chain (target: $link)" ;;
esac

# ---- real PRoot open/read of the fake link -------------------------------
log "reading the seeded session log through the bundled PRoot"
read_output=$("$ADB" shell "sh $DEVICE_TMP/read.sh" 2>&1 | tr -d '\r' || true)
printf '%s\n' "$read_output" | grep -q 'PRROOT_READ_OK' || {
  printf '%s\n' "$read_output" >&2
  fail "PRoot did not report a successful read"
}
WS_REMOTE_DIR=/data/user/0/$PKG/files/userdata/workspace
"$ADB" exec-out cat "$WS_REMOTE_DIR/prreg-read.out" > "$TMP/prreg-read.out"
if ! cmp -s "$FIXTURE" "$TMP/prreg-read.out"; then
  fail "bytes read through PRoot differ from the seeded session log"
fi
"$ADB" shell "rm -f $WS_REMOTE_DIR/prreg-read.out"
log "PRoot read matches the fixture byte-for-byte"

# ---- restart DSH and verify the real session list picked it up -----------
restart_ready=$(ready_count)
launch_app
if ! wait_ready "$restart_ready"; then
  fail "engine did not become ready after seeding the session"
fi
if ! wait_main_ui; then
  diagnose_ui_failure
  fail "DSH main UI did not become ready after seeding the session"
fi
if ! open_sidebar; then
  fail "could not open the DSH sidebar after seeding the session"
fi
after=$(session_markers)
log "sidebar session markers after seeding: $after"
if [ "$after" -le "$before" ]; then
  fail "DSH session list did not gain the seeded session (before=$before after=$after)"
fi

log "passed: PRoot fake-link read and real DSH session listing"
