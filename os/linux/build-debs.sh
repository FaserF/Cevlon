#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Thin wrapper invoking centralized FaserF/repo-template Linux TV OS .deb builder.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
TEMPLATE_DIR="${REPO_TEMPLATE_DIR:-$ROOT/../repo-template}"
APP_VERSION="${APP_VERSION:-$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["version"].split("-")[0])' "$ROOT/app-identity.json")}"
export APP_SLUG="cevlon-launcher"
export SESSION_SLUG="cevlon-tv-session"
export APP_NAME="Cevlon"
export APP_VERSION
exec bash "$TEMPLATE_DIR/linux-tvos/packaging/build-debs.sh" "$@"
