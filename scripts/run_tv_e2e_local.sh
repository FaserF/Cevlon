#!/usr/bin/env bash
# On-demand headless Android TV E2E runner (KVM android-tv x86_64 AVD).
# Never leaves the emulator running unless --keep is explicitly passed.
# Note: when running inside Docker without /dev/kvm mounted, invoke via a sibling
# container with --device /dev/kvm and X11/GL libs (libx11-6 libpulse0 libnss3 libgl1 ...).
# Usage:
#   bash scripts/run_tv_e2e_local.sh --apk path/to/Cevlon-tv-universal-debug.apk
#   bash scripts/run_tv_e2e_local.sh --target 127.0.0.1:5555 --apk path/to/app.apk
set -euo pipefail

APK_PATH=""
TARGET=""
PACKAGE_NAME="de.fabiseitz.launcher"
MAIN_ACTIVITY="de.fabiseitz.launcher/app.flick.tv.MainActivity"
API_LEVEL="36"
OUT_DIR=".e2e-out-tv"
MIN_FREE_GB=6
KEEP_EMULATOR="false"
FORCE_DISK="false"
DPAD_KEYS="22 20 19"
SEND_BACK_AFTER_CAPTURE="false"
VERIFY_SCRIPT=""

while [ "$#" -gt 0 ]; do
  case "$1" in
    --apk) APK_PATH="$2"; shift 2 ;;
    --target) TARGET="$2"; shift 2 ;;
    --package) PACKAGE_NAME="$2"; shift 2 ;;
    --activity) MAIN_ACTIVITY="$2"; shift 2 ;;
    --api-level) API_LEVEL="$2"; shift 2 ;;
    --out-dir) OUT_DIR="$2"; shift 2 ;;
    --dpad-keys) DPAD_KEYS="$2"; shift 2 ;;
    --verify-script) VERIFY_SCRIPT="$2"; shift 2 ;;
    --send-back) SEND_BACK_AFTER_CAPTURE="true"; shift ;;
    --keep) KEEP_EMULATOR="true"; shift ;;
    --force) FORCE_DISK="true"; shift ;;
    -h|--help)
      sed -n '2,6p' "$0"
      exit 0
      ;;
    *) echo "Unknown flag: $1" >&2; exit 2 ;;
  esac
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
TEMPLATE_DIR="${FASERF_TEMPLATE_DIR:-$REPO_ROOT/../repo-template}"
BOOT_SCRIPT="$TEMPLATE_DIR/scripts/android_e2e_boot.sh"
PROV_SCRIPT="$TEMPLATE_DIR/docker/virtual-android/provision-android.sh"

SDK_DIR="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [ -n "$SDK_DIR" ] && [ -d "$SDK_DIR/platform-tools" ]; then
  export PATH="$SDK_DIR/platform-tools:$SDK_DIR/emulator:$SDK_DIR/cmdline-tools/latest/bin:$PATH"
fi

mkdir -p "$OUT_DIR"

if [ ! -f "$BOOT_SCRIPT" ] || [ ! -f "$PROV_SCRIPT" ]; then
  echo "ERROR: repo-template scripts not found at $TEMPLATE_DIR (set FASERF_TEMPLATE_DIR)." >&2
  exit 1
fi

if [ -z "$TARGET" ]; then
  if [ ! -e /dev/kvm ]; then
    echo "ERROR: /dev/kvm not available; cannot start headless Android TV emulator." >&2
    exit 1
  fi
  AVAIL_KB="$(df -Pk "$HOME" 2>/dev/null | awk 'NR==2{print $4}' || echo 0)"
  AVAIL_GB=$(( AVAIL_KB / 1024 / 1024 ))
  if [ "$AVAIL_GB" -lt "$MIN_FREE_GB" ] && [ "$FORCE_DISK" != "true" ]; then
    echo "ERROR: Only ${AVAIL_GB} GB free on filesystem hosting \$HOME (< ${MIN_FREE_GB} GB required for android-tv;x86_64 image/AVD). Free space or pass --force." >&2
    exit 1
  fi
fi

cleanup() {
  if [ -z "$TARGET" ] && [ "$KEEP_EMULATOR" != "true" ] && [ -f /tmp/faserf-emulator.pid ]; then
    echo "[tv-e2e] Stopping on-demand emulator..."
    kill "$(cat /tmp/faserf-emulator.pid)" 2>/dev/null || true
    rm -f /tmp/faserf-emulator.pid
  fi
}
trap cleanup EXIT

export GITHUB_OUTPUT="$OUT_DIR/boot_outputs.txt"
: > "$GITHUB_OUTPUT"
INPUT_ADB_TARGET="$TARGET" \
DEVICE_PROFILE="tv" \
EMULATOR_API_LEVEL="$API_LEVEL" \
ENABLE_EMULATOR_FALLBACK="true" \
CONTINUE_UNAVAILABLE="false" \
bash "$BOOT_SCRIPT"

AVAILABLE="$(awk -F= '/^available=/{print $2}' "$GITHUB_OUTPUT" | tail -n 1)"
BACKEND="$(awk -F= '/^backend=/{print $2}' "$GITHUB_OUTPUT" | tail -n 1)"
ADB_TARGET="$(awk -F= '/^target=/{print $2}' "$GITHUB_OUTPUT" | tail -n 1)"

if [ "$AVAILABLE" != "true" ] || [ -z "$ADB_TARGET" ]; then
  echo "ERROR: Android TV backend did not become ready." >&2
  exit 1
fi
echo "[tv-e2e] Ready: target=$ADB_TARGET backend=$BACKEND"

echo "[tv-e2e] Waiting for PackageManager readiness..."
for _ in $(seq 1 30); do
  if adb -s "$ADB_TARGET" shell pm path android >/dev/null 2>&1; then
    break
  fi
  sleep 2
done

PROV_ARGS=(--target "$ADB_TARGET" --package "$PACKAGE_NAME" --home-activity "$MAIN_ACTIVITY")
if [ -n "$APK_PATH" ]; then
  PROV_ARGS+=(--apk "$APK_PATH")
fi
bash "$PROV_SCRIPT" "${PROV_ARGS[@]}"

if [ "$BACKEND" = "kvm-emulator" ] && [ "${TV_E2E_SETTLE_SECONDS:-20}" -gt 0 ]; then
  echo "[tv-e2e] Waiting ${TV_E2E_SETTLE_SECONDS:-20}s for emulator first-boot services to settle..."
  sleep "${TV_E2E_SETTLE_SECONDS:-20}"
fi

adb -s "$ADB_TARGET" logcat -G 8M >/dev/null 2>&1 || true
adb -s "$ADB_TARGET" logcat -c || true
adb -s "$ADB_TARGET" shell am start -W -n "$MAIN_ACTIVITY" > "$OUT_DIR/am_start.txt" 2>&1 || true
cat "$OUT_DIR/am_start.txt"
sleep 8

# Capture launch state & full crash/system logcat BEFORE any BACK/navigation keys.
adb -s "$ADB_TARGET" shell pidof "$PACKAGE_NAME" > "$OUT_DIR/app_pid.txt" 2>&1 || true
adb -s "$ADB_TARGET" shell dumpsys window 2>/dev/null | grep -E "mCurrentFocus|mFocusedApp" > "$OUT_DIR/focus.txt" || true
adb -s "$ADB_TARGET" exec-out screencap -p 2>/dev/null | python3 -c '
import sys
d = sys.stdin.buffer.read()
i = d.find(b"\x89PNG\r\n\x1a\n")
if i < 0: sys.exit(1)
sys.stdout.buffer.write(d[i:])
' > "$OUT_DIR/tv-e2e-screen-launch.png" || rm -f "$OUT_DIR/tv-e2e-screen-launch.png"

for keycode in $DPAD_KEYS; do
  adb -s "$ADB_TARGET" shell input keyevent "$keycode" || true
  sleep 1
done

if command -v faserf-ctl >/dev/null 2>&1 && [ -d "$REPO_ROOT/e2e/flows/android" ]; then
  faserf-ctl --target adb --serial "$ADB_TARGET" --package "$PACKAGE_NAME" \
    run "$REPO_ROOT/e2e/flows/android/01_tv_profile_dpad.yaml" \
    --out "$OUT_DIR/ctl" --junit "$OUT_DIR/tv-ctl-junit.xml"
fi

if [ -z "$VERIFY_SCRIPT" ] && [ -f "$REPO_ROOT/scripts/verify_android_e2e.sh" ]; then
  VERIFY_SCRIPT="$REPO_ROOT/scripts/verify_android_e2e.sh"
elif [ -z "$VERIFY_SCRIPT" ] && [ -f "$REPO_ROOT/scripts/verify_tv_media_e2e.sh" ]; then
  VERIFY_SCRIPT="$REPO_ROOT/scripts/verify_tv_media_e2e.sh"
fi

if [ -n "$VERIFY_SCRIPT" ] && [ -f "$VERIFY_SCRIPT" ]; then
  echo "[tv-e2e] Running verify script: $VERIFY_SCRIPT"
  MAIN_ACTIVITY="$MAIN_ACTIVITY" bash "$VERIFY_SCRIPT" "$ADB_TARGET" "$PACKAGE_NAME" "$OUT_DIR"
else
  adb -s "$ADB_TARGET" shell dumpsys gfxinfo "$PACKAGE_NAME" > "$OUT_DIR/gfxinfo.txt" 2>/dev/null || true
  adb -s "$ADB_TARGET" exec-out screencap -p 2>/dev/null | python3 -c '
import sys
d = sys.stdin.buffer.read()
i = d.find(b"\x89PNG\r\n\x1a\n")
if i < 0: sys.exit(1)
sys.stdout.buffer.write(d[i:])
' > "$OUT_DIR/tv-e2e-screen.png" || rm -f "$OUT_DIR/tv-e2e-screen.png"
  adb -s "$ADB_TARGET" logcat -d -b main,system,crash > "$OUT_DIR/logcat.txt" 2>/dev/null || true
  grep -Ei "de\.fabiseitz|flick\.tv|AndroidRuntime|FATAL|ANR in |Process.*died|Displayed " "$OUT_DIR/logcat.txt" > "$OUT_DIR/logcat-app.txt" || true
fi

if [ "$SEND_BACK_AFTER_CAPTURE" = "true" ]; then
  adb -s "$ADB_TARGET" shell input keyevent 4 || true
fi

if ! python3 - "$OUT_DIR/logcat.txt" "$PACKAGE_NAME" <<'PY'
import re, sys
log_text = open(sys.argv[1], encoding="utf-8", errors="replace").read()
pkg = sys.argv[2]
blocks = re.split(r"(?=FATAL EXCEPTION:|ANR in )", log_text)
bad = [b for b in blocks[1:] if pkg in b[:600]]
if bad:
    sys.stderr.write(f"ERROR: Crash or ANR for {pkg} detected:\n" + bad[0][:800] + "\n")
    sys.exit(1)
PY
then
  exit 1
fi
if [ ! -s "$OUT_DIR/app_pid.txt" ]; then
  echo "ERROR: $PACKAGE_NAME process not running after launch (see $OUT_DIR/am_start.txt, $OUT_DIR/focus.txt, $OUT_DIR/logcat-app.txt)" >&2
  exit 1
fi

echo "[tv-e2e] PASSED ($BACKEND @ $ADB_TARGET) — artifacts in $OUT_DIR"
