#!/usr/bin/env bash
# Smoke-test an x86_64 APK on a connected emulator: install, launch, wait for
# the foreground engine service and its localhost Web UI port.
set -euo pipefail

apk="${1:?usage: emulator-smoke.sh <x86_64-apk>}"
adb wait-for-device
# Give Android's package manager time to settle on slow TCG emulators.
sleep 20
installed=0
for _ in 1 2 3; do
  if adb install -t "$apk"; then
    installed=1
    break
  fi
  if adb install --no-streaming -t "$apk"; then
    installed=1
    break
  fi
  sleep 30
done
if [ "$installed" -ne 1 ]; then
  echo "smoke test failed: APK installation did not complete" >&2
  exit 1
fi
adb shell input keyevent KEYCODE_WAKEUP || true
adb shell wm dismiss-keyguard || true
adb shell am start -n com.dshlite.preview/.MainActivity

ready=0
# Software-emulated (TCG) CI runners can need tens of minutes for the first
# runtime extraction. Polling only the small network table keeps the emulator
# CPU available for extraction; this allows up to 35 minutes.
port_line=''
for attempt in $(seq 1 140); do
  sleep 15
  port_line="$(adb shell "cat /proc/net/tcp 2>/dev/null | grep -i ':0C08 ' || true" || true)"
  if [ -n "$port_line" ]; then
    services="$(adb shell dumpsys activity services com.dshlite.preview 2>/dev/null || true)"
    if printf '%s\n' "$services" | grep -q 'DshService' &&
       printf '%s\n' "$services" | grep -q 'isForeground=true'; then
      ready=1
      break
    fi
  fi
  if [ $((attempt % 12)) -eq 0 ]; then
    echo "waiting for engine after $((attempt * 15))s (limit $((140 * 15))s)"
  fi
done

dump_diagnostics() {
  echo "=== smoke diagnostics ==="
  adb shell dumpsys activity services com.dshlite.preview 2>/dev/null |
    grep -E 'DshService|isForeground=' | head -20 || true
  echo "--- port 3080"
  printf '%s\n' "$port_line"
  # AOSP "default" emulator images are userdebug, while the release APK is
  # deliberately not debuggable. Root adbd only for diagnostics after failure.
  adb root >/dev/null 2>&1 || true
  adb wait-for-device >/dev/null 2>&1 || true
  echo "--- extract.log"
  adb shell "tail -n 40 /data/data/com.dshlite.preview/files/logs/extract.log 2>/dev/null" || true
  echo "--- dsh.log"
  adb shell "tail -n 80 /data/data/com.dshlite.preview/files/logs/dsh.log 2>/dev/null" || true
  echo "--- logcat"
  adb logcat -d -t 500 2>/dev/null | tail -120 || true
}

if [ "$ready" -ne 1 ]; then
  echo "smoke test failed: engine service or port 3080 not ready" >&2
  {
    dump_diagnostics
  } 2>&1 | tee smoke-diagnostics.txt >&2
  exit 1
fi

echo "smoke test passed: DshService foreground and port 3080 listening"
adb shell dumpsys activity services com.dshlite.preview | grep -E 'DshService|isForeground=true' | head -5 || true
