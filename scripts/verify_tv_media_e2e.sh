#!/usr/bin/env bash
# Reusable Android TV 16 (API 36) D-pad Media/Music/Cinema E2E verification script.
# Compatible with reusable-android-e2e.yml `verify_script` contract:
#   bash scripts/verify_tv_media_e2e.sh <adb-target> <package-name> <out-dir>
set -euo pipefail

ADB_TARGET="${1:-}"
PACKAGE_NAME="${2:-de.fabiseitz.launcher}"
OUT_DIR="${3:-.e2e-out}"
MAIN_ACTIVITY="${MAIN_ACTIVITY:-${PACKAGE_NAME}/app.flick.tv.MainActivity}"

if [ -z "$ADB_TARGET" ]; then
  echo "Usage: $0 <adb-target> [package-name] [out-dir]" >&2
  exit 2
fi

mkdir -p "$OUT_DIR"

adb_s() {
  adb -s "$ADB_TARGET" "$@"
}

dump_ui() {
  local name="$1"
  adb_s shell uiautomator dump /sdcard/tv_ui.xml >/dev/null 2>&1 || true
  adb_s shell cat /sdcard/tv_ui.xml > "$OUT_DIR/${name}.xml" 2>/dev/null || : > "$OUT_DIR/${name}.xml"
}

capture_shot() {
  local name="$1"
  local dest="$OUT_DIR/${name}.png"
  adb_s exec-out screencap -p 2>/dev/null | python3 -c '
import sys
data = sys.stdin.buffer.read()
magic = b"\x89PNG\r\n\x1a\n"
idx = data.find(magic)
if idx < 0:
    sys.exit(1)
sys.stdout.buffer.write(data[idx:])
' > "$dest" || rm -f "$dest"
}

press_key() {
  local key="$1"
  local wait_s="${2:-1}"
  adb_s shell input keyevent "$key" >/dev/null 2>&1 || true
  sleep "$wait_s"
}

echo "[verify-tv] Collecting Android TV OS properties..."
{
  echo "release=$(adb_s shell getprop ro.build.version.release | tr -d '\r\n')"
  echo "sdk=$(adb_s shell getprop ro.build.version.sdk | tr -d '\r\n')"
  echo "abi=$(adb_s shell getprop ro.product.cpu.abi | tr -d '\r\n')"
  echo "model=$(adb_s shell getprop ro.product.model | tr -d '\r\n')"
  adb_s shell pm list features 2>/dev/null | grep -E "android\.hardware\.type\.television|android\.software\.leanback" | tr -d '\r' || true
} > "$OUT_DIR/tv_props.txt"
cat "$OUT_DIR/tv_props.txt"

if ! grep -Eq "android\.hardware\.type\.television|android\.software\.leanback" "$OUT_DIR/tv_props.txt"; then
  echo "[verify-tv] WARN: target does not advertise television/leanback feature" >&2
fi

echo "[verify-tv] Waiting for $PACKAGE_NAME process..."
APP_PID=""
for _ in $(seq 1 15); do
  APP_PID="$(adb_s shell pidof "$PACKAGE_NAME" 2>/dev/null | tr -d '\r\n' || true)"
  if [ -n "$APP_PID" ]; then
    break
  fi
  sleep 2
done
if [ -z "$APP_PID" ]; then
  echo "[verify-tv] Launching $MAIN_ACTIVITY..."
  adb_s shell am start -W -n "$MAIN_ACTIVITY" > "$OUT_DIR/am_start.txt" 2>&1 || true
  sleep 6
  APP_PID="$(adb_s shell pidof "$PACKAGE_NAME" 2>/dev/null | tr -d '\r\n' || true)"
fi
printf '%s\n' "$APP_PID" > "$OUT_DIR/app_pid.txt"
if [ -z "$APP_PID" ]; then
  adb_s logcat -d -b main,system,crash > "$OUT_DIR/logcat.txt" 2>/dev/null || true
  echo "ERROR: $PACKAGE_NAME is not running (PID empty)." >&2
  exit 1
fi

adb_s shell dumpsys window 2>/dev/null | grep -E "mCurrentFocus|mFocusedApp" > "$OUT_DIR/focus.txt" || true

# Skip first-run welcome wizard if shown (strictly via D-pad).
dump_ui "00-initial"
if grep -q "Welcome to Cevlon" "$OUT_DIR/00-initial.xml"; then
  echo "[verify-tv] First-run wizard detected; dismissing via D-pad..."
  press_key KEYCODE_DPAD_DOWN 1
  press_key KEYCODE_DPAD_LEFT 1
  press_key KEYCODE_DPAD_CENTER 3
  dump_ui "00-post-wizard"
  if grep -q "Welcome to Cevlon" "$OUT_DIR/00-post-wizard.xml"; then
    # Fallback: tab through focusable controls to Skip/Continue button.
    press_key KEYCODE_TAB 1
    press_key KEYCODE_ENTER 3
  fi
fi

# 1. Home screen capture & UI tree assertion.
press_key KEYCODE_HOME 3
dump_ui "01-home"
capture_shot "01-home"
if ! grep -q "$PACKAGE_NAME" "$OUT_DIR/01-home.xml"; then
  echo "[verify-tv] Re-focusing $MAIN_ACTIVITY for Home capture..."
  adb_s shell am start -W -n "$MAIN_ACTIVITY" >/dev/null 2>&1 || true
  sleep 4
  dump_ui "01-home"
  capture_shot "01-home"
fi

if [ ! -s "$OUT_DIR/01-home.xml" ] || ! grep -q "node " "$OUT_DIR/01-home.xml"; then
  echo "ERROR: Home UI hierarchy is empty." >&2
  exit 1
fi

# Helper: attempt to focus a tab/label via D-pad sweep and open it.
focus_and_open_label() {
  local label="$1"
  local out_name="$2"
  local max_steps="${3:-10}"
  for _ in $(seq 1 "$max_steps"); do
    dump_ui "${out_name}-scan"
    if grep -E "text=\"${label}\"|content-desc=\"${label}\"" "$OUT_DIR/${out_name}-scan.xml" | grep -q 'focused="true"'; then
      press_key KEYCODE_DPAD_CENTER 3
      dump_ui "$out_name"
      capture_shot "$out_name"
      return 0
    fi
    press_key KEYCODE_DPAD_RIGHT 1
  done
  capture_shot "$out_name"
  dump_ui "$out_name"
  return 1
}

# 2. Music hub + Tools / Signal Path check (D-pad only).
echo "[verify-tv] Navigating to Music hub via D-pad..."
press_key KEYCODE_DPAD_UP 1
if focus_and_open_label "Music" "02-music" 8; then
  echo "[verify-tv] Music screen opened."
  if focus_and_open_label "Tools" "02-music-tools" 8; then
    echo "[verify-tv] Music Tools dialog opened."
    press_key KEYCODE_BACK 2
  fi
  press_key KEYCODE_DPAD_DOWN 1
  if focus_and_open_label "Signal" "02-music-signal" 6; then
    echo "[verify-tv] Signal Path dialog opened."
    press_key KEYCODE_BACK 2
  fi
else
  echo "[verify-tv] Music tab not reached directly via top D-pad sweep; capturing state."
  press_key KEYCODE_DPAD_DOWN 1
  capture_shot "02-music"
fi

# 3. Cinema hub check (D-pad only).
echo "[verify-tv] Navigating to Cinema hub via D-pad..."
press_key KEYCODE_HOME 2
press_key KEYCODE_DPAD_UP 1
if focus_and_open_label "Cinema" "03-cinema" 8; then
  echo "[verify-tv] Cinema screen opened."
  press_key KEYCODE_DPAD_DOWN 1
  capture_shot "03-cinema-content"
else
  echo "[verify-tv] Cinema tab not reached directly via top D-pad sweep; trying Media..."
  press_key KEYCODE_DPAD_LEFT 1
  focus_and_open_label "Media" "03-cinema" 8 || true
fi

# 4. Return Home, final snapshot, gfxinfo & strict logcat hygiene gate.
press_key KEYCODE_HOME 2
capture_shot "04-final"
adb_s shell dumpsys media_session > "$OUT_DIR/media_session.txt" 2>/dev/null || true
adb_s shell dumpsys gfxinfo "$PACKAGE_NAME" > "$OUT_DIR/gfxinfo.txt" 2>/dev/null || true
adb_s logcat -d -b main,system,crash > "$OUT_DIR/logcat.txt" 2>/dev/null || true
grep -Ei "de\.fabiseitz|flick\.tv|Faserf|AndroidRuntime|FATAL|ANR in |Process.*died|Displayed " "$OUT_DIR/logcat.txt" > "$OUT_DIR/logcat-app.txt" || true

APP_PID_END="$(adb_s shell pidof "$PACKAGE_NAME" 2>/dev/null | tr -d '\r\n' || true)"
printf '%s\n' "$APP_PID_END" > "$OUT_DIR/app_pid.txt"

FAIL_REASONS=()
if [ -z "$APP_PID_END" ]; then
  FAIL_REASONS+=("process_died")
fi
if ! python3 - "$OUT_DIR/logcat.txt" "$PACKAGE_NAME" <<'PY'
import re, sys
log_text = open(sys.argv[1], encoding="utf-8", errors="replace").read()
pkg = sys.argv[2]
blocks = re.split(r"(?=FATAL EXCEPTION:|ANR in )", log_text)
bad = [b for b in blocks[1:] if pkg in b[:600]]
if bad:
    sys.exit(1)
PY
then
  FAIL_REASONS+=("fatal_or_anr")
fi
HTTP_401_COUNT="$(grep -Ec "ServerHandoffClient.*(401|403)" "$OUT_DIR/logcat.txt" || true)"
if [ "${HTTP_401_COUNT:-0}" -gt 2 ]; then
  FAIL_REASONS+=("handoff_401_spam=${HTTP_401_COUNT}")
fi
if grep -Eq "OmniRoute recommendations JSON parse failed" "$OUT_DIR/logcat.txt"; then
  FAIL_REASONS+=("omniroute_json_parse_failed")
fi
if grep -Eq "FLAG_ACTIVITY_NEW_TASK" "$OUT_DIR/logcat.txt"; then
  FAIL_REASONS+=("flag_activity_new_task_crash")
fi

# Clean temporary scan XMLs so artifact stays compact.
rm -f "$OUT_DIR"/*-scan.xml

if [ "${TV_E2E_RUN_CRAWLER:-true}" = "true" ] && [ -f "$(dirname "${BASH_SOURCE[0]}")/android_ui_crawler.py" ]; then
  echo "[verify-tv] Running TV UI crawler (mode=${E2E_CRAWL_MODE:-smoke})..."
  python3 "$(dirname "${BASH_SOURCE[0]}")/android_ui_crawler.py" \
    --serial "$ADB_TARGET" \
    --package "$PACKAGE_NAME" \
    --activity "$MAIN_ACTIVITY" \
    --profile tv \
    --mode "${E2E_CRAWL_MODE:-smoke}" \
    --out "$OUT_DIR/crawl" \
    --junit "$OUT_DIR/tv-crawl-junit.xml" \
    --allowlist "$(dirname "${BASH_SOURCE[0]}")/../e2e/crawl_allowlist.json" || FAIL_REASONS+=("ui_crawler_failed")
fi

if [ "${#FAIL_REASONS[@]}" -gt 0 ]; then
  echo "ERROR: TV E2E verification failed: ${FAIL_REASONS[*]}" >&2
  exit 1
fi

echo "[verify-tv] PASSED on $ADB_TARGET (PID=$APP_PID_END, 401_count=${HTTP_401_COUNT:-0})"
