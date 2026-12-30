#!/usr/bin/env bash
# Unified Android Phone & TV E2E verification script (reusable-android-e2e.yml contract).
# Usage: bash scripts/verify_android_e2e.sh <adb-target> <package-name> <out-dir>
set -euo pipefail

ADB_TARGET="${1:-}"
PACKAGE_NAME="${2:-de.fabiseitz.launcher}"
OUT_DIR="${3:-.e2e-out}"
MAIN_ACTIVITY="${MAIN_ACTIVITY:-${PACKAGE_NAME}/app.flick.tv.MainActivity}"

if [ -z "$ADB_TARGET" ]; then
  echo "Usage: $0 <adb-target> [package-name] [out-dir]" >&2
  exit 2
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
mkdir -p "$OUT_DIR"

IS_RELEASE="false"
if [[ "${GITHUB_REF:-}" == refs/tags/v* ]] || [ "${E2E_TIER:-}" = "release" ] || [ "${E2E_CRAWL_MODE:-}" = "exhaustive" ]; then
  IS_RELEASE="true"
fi

MODE="${E2E_CRAWL_MODE:-$( [ "$IS_RELEASE" = "true" ] && echo "exhaustive" || echo "smoke" )}"
BUDGET="${E2E_CRAWL_BUDGET_SEC:-$( [ "$MODE" = "exhaustive" ] && echo "270" || echo "90" )}"

CRAWL_ARGS=(
  --serial "$ADB_TARGET"
  --package "$PACKAGE_NAME"
  --activity "$MAIN_ACTIVITY"
  --profile auto
  --mode "$MODE"
  --budget-sec "$BUDGET"
  --out "$OUT_DIR/crawl"
  --junit "$OUT_DIR/android-crawl-junit.xml"
  --allowlist "$REPO_ROOT/e2e/crawl_allowlist.json"
)
if [ "$IS_RELEASE" = "true" ]; then
  CRAWL_ARGS+=(--destructive-phase --fail-on "crash,anr,stub,no_op")
fi

echo "[verify-android] Running crawler: mode=$MODE budget=${BUDGET}s release=$IS_RELEASE"
CRAWL_RC=0
python3 "$SCRIPT_DIR/android_ui_crawler.py" "${CRAWL_ARGS[@]}" || CRAWL_RC=$?

adb -s "$ADB_TARGET" shell dumpsys gfxinfo "$PACKAGE_NAME" > "$OUT_DIR/gfxinfo.txt" 2>/dev/null || true
adb -s "$ADB_TARGET" logcat -d -b main,system,crash > "$OUT_DIR/logcat.txt" 2>/dev/null || true
grep -Ei "de\.fabiseitz|flick\.tv|Faserf|AndroidRuntime|FATAL|ANR in |Process.*died|Displayed " "$OUT_DIR/logcat.txt" > "$OUT_DIR/logcat-app.txt" || true

if python3 - "$OUT_DIR/logcat.txt" "$PACKAGE_NAME" <<'PY'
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
  :
else
  exit 1
fi
exit "$CRAWL_RC"
