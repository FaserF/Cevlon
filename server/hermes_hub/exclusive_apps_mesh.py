# SPDX-License-Identifier: GPL-3.0-only
"""Account-scoped registry for paired Linux/HA launcher exclusive apps & live-stream hints."""

from __future__ import annotations

import os
import time
from typing import Any

from aiohttp import web

from server.common.atomic_json import atomic_write_json, read_json_safe

from .auth import is_allowed, request_user
from .config import DATA_DIR

REGISTRY_FILE = os.path.join(DATA_DIR, "exclusive_apps_mesh.json")
_REGISTRY: dict[str, dict[str, dict[str, Any]]] = {}
_LOADED_PATH: str | None = None


def _ensure_loaded() -> None:
    global _LOADED_PATH
    if _LOADED_PATH == REGISTRY_FILE:
        return
    raw = read_json_safe(REGISTRY_FILE, default={})
    _REGISTRY.clear()
    if isinstance(raw, dict):
        for acct, devices in raw.items():
            if isinstance(devices, dict):
                _REGISTRY[str(acct)] = {
                    str(did): dict(info) for did, info in devices.items() if isinstance(info, dict)
                }
    _LOADED_PATH = REGISTRY_FILE


def _persist_registry() -> None:
    atomic_write_json(REGISTRY_FILE, _REGISTRY)


def _require_account(request: web.Request) -> str | None:
    uid = request_user(request)
    if not uid:
        return None
    if uid.startswith("local_") or is_allowed(uid):
        return str(uid)
    return None


async def handle_register_exclusive_apps(request: web.Request) -> web.Response:
    """POST /api/v1/mesh/exclusive-apps — register curated Linux-exclusive apps for account discovery."""
    acct = _require_account(request)
    if not acct:
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"ok": False, "error": "Invalid JSON"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"ok": False, "error": "Invalid JSON"}, status=400)
    device_id = str(body.get("device_id", "")).strip()
    if not device_id:
        return web.json_response({"ok": False, "error": "device_id required"}, status=400)
    apps = body.get("apps") if isinstance(body.get("apps"), list) else []
    _ensure_loaded()
    _REGISTRY.setdefault(acct, {})[device_id] = {
        "device_id": device_id,
        "device_name": str(body.get("device_name", device_id)),
        "host": str(body.get("host", "")),
        "port": int(body.get("port", 8765) or 8765),
        "platform": str(body.get("platform", "linux")),
        "hdmi_input": str(body.get("hdmi_input", "hdmi2")),
        "apps": [a for a in apps if isinstance(a, dict) and not str(a.get("id", "")).lower().startswith("switchcraft")],
        "updated_at": int(time.time()),
    }
    _persist_registry()
    return web.json_response({"ok": True, "device_id": device_id, "count": len(apps)})


async def handle_list_exclusive_apps(request: web.Request) -> web.Response:
    """GET /api/v1/mesh/exclusive-apps — list paired Linux launchers & exclusive apps for the same account."""
    acct = _require_account(request)
    if not acct:
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    _ensure_loaded()
    devices = list(_REGISTRY.get(acct, {}).values())
    return web.json_response({"ok": True, "devices": devices})


def register_exclusive_apps_routes(app: web.Application) -> None:
    app.router.add_post("/api/v1/mesh/exclusive-apps", handle_register_exclusive_apps)
    app.router.add_get("/api/v1/mesh/exclusive-apps", handle_list_exclusive_apps)
