#!/usr/bin/env bash
# Smoke-test an x86_64 APK on a connected emulator: install, launch, wait for
# the foreground engine service and its localhost Web UI port.
set -euo pipefail

apk="${1:?usage: emulator-smoke.sh <x86_64-apk>}"
adb wait-for-device
adb install -t "$apk"
adb shell input keyevent KEYCODE_WAKEUP || true
adb shell wm dismiss-keyguard || true
adb shell am start -n com.dshlite.preview/.MainActivity

ready=0
# Software-emulated (TCG) CI runners can need several minutes for the first
# runtime extraction and engine start; allow up to 10 minutes.
for _ in $(seq 1 120); do
  sleep 5
  services="$(adb shell dumpsys activity services com.dshlite.preview 2>/dev/null || true)"
  port="$(adb shell "cat /proc/net/tcp 2>/dev/null | grep -i ':0C08 ' || true")"
  if printf '%s\n' "$services" | grep -q 'DshService' &&
     printf '%s\n' "$services" | grep -q 'isForeground=true' &&
     printf '%s\n' "$port" | grep -q ':0C08'; then
    ready=1
    break
  fi
done

if [ "$ready" -ne 1 ]; then
  echo "smoke test failed: engine service or port 3080 not ready" >&2
  adb logcat -d -t 500 2>/dev/null | tail -120 >&2 || true
  exit 1
fi

echo "smoke test passed: DshService foreground and port 3080 listening"
adb shell dumpsys activity services com.dshlite.preview | grep -E 'DshService|isForeground=true' | head -5 || true
