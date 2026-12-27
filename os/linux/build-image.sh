#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Thin wrapper invoking centralized FaserF/repo-template Universal x86_64 UEFI TV OS image builder.
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
TEMPLATE_DIR="${REPO_TEMPLATE_DIR:-$ROOT/../repo-template}"
APP_VERSION="${APP_VERSION:-$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["version"].split("-")[0])' "$ROOT/app-identity.json")}"
export APP_VERSION
export LOGO_PNG="${LOGO_PNG:-$ROOT/docs/assets/logo.png}"
exec bash "$TEMPLATE_DIR/linux-tvos/image/build-tvos-image.sh" "$@"
