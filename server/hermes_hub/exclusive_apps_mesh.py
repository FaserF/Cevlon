# SPDX-License-Identifier: GPL-3.0-only
"""Account-scoped registry for paired Linux/HA launcher exclusive apps & live-stream hints."""

from __future__ import annotations

import time
from typing import Any

from aiohttp import web

_REGISTRY: dict[str, dict[str, dict[str, Any]]] = {}


def _account_key(request: web.Request) -> str:
    user = request.get("user") or request.get("account_id") or "default"
    return str(user)


async def handle_register_exclusive_apps(request: web.Request) -> web.Response:
    """POST /api/v1/mesh/exclusive-apps — register curated Linux-exclusive apps for account discovery."""
    try:
        body = await request.json()
    except Exception:
        return web.json_response({"ok": False, "error": "Invalid JSON"}, status=400)
    device_id = str(body.get("device_id", "")).strip()
    if not device_id:
        return web.json_response({"ok": False, "error": "device_id required"}, status=400)
    apps = body.get("apps") if isinstance(body.get("apps"), list) else []
    acct = _account_key(request)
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
    return web.json_response({"ok": True, "device_id": device_id, "count": len(apps)})


async def handle_list_exclusive_apps(request: web.Request) -> web.Response:
    """GET /api/v1/mesh/exclusive-apps — list paired Linux launchers & exclusive apps for the same account."""
    acct = _account_key(request)
    devices = list(_REGISTRY.get(acct, {}).values())
    return web.json_response({"ok": True, "devices": devices})


def register_exclusive_apps_routes(app: web.Application) -> None:
    app.router.add_post("/api/v1/mesh/exclusive-apps", handle_register_exclusive_apps)
    app.router.add_get("/api/v1/mesh/exclusive-apps", handle_list_exclusive_apps)
