# SPDX-License-Identifier: GPL-3.0-only
"""First-class TV Remote / ADB v1 HTTP routes matching the Web TvRemoteCard contract."""

from __future__ import annotations

import re

from aiohttp import web

from .auth import request_user
from .launcher_bridge import _DEBLOAT_CATALOG, _PROTECTED_PACKAGES, dispatch_launcher_command

tv_remote_v1_routes = web.RouteTableDef()

_SAFE_PKG_RE = re.compile(r"^[a-zA-Z0-9._-]{2,120}$")
_SAFE_DNS_RE = re.compile(r"^[a-zA-Z0-9.-]{3,120}$")
_ALLOWED_SHELL_PREFIXES = (
    "getprop ",
    "dumpsys battery",
    "dumpsys meminfo",
    "pm list packages",
    "settings get ",
    "df -h",
    "uptime",
)


def _target_serial(request: web.Request, body: dict | None = None) -> str:
    if body and body.get("serial"):
        return str(body["serial"]).strip()
    return str(request.query.get("serial") or "").strip()


@tv_remote_v1_routes.get("/api/v1/apps")
async def v1_tv_list_apps(request: web.Request) -> web.Response:
    serial = _target_serial(request)
    if not serial:
        return web.json_response({"ok": True, "apps": [], "connected": False})
    res = await dispatch_launcher_command(serial, "tv_list_apps", {})
    return web.json_response(res)


async def _safe_json(request: web.Request) -> dict | None:
    if not request.can_read_body:
        return {}
    try:
        data = await request.json()
    except ValueError:
        return None
    return data if isinstance(data, dict) else None


@tv_remote_v1_routes.post("/api/v1/apps/launch")
async def v1_tv_launch_app(request: web.Request) -> web.Response:
    body = await _safe_json(request)
    if body is None:
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    pkg = str(body.get("package") or "").strip()
    if not _SAFE_PKG_RE.match(pkg):
        return web.json_response({"ok": False, "error": "invalid package"}, status=400)
    serial = _target_serial(request, body)
    if not serial:
        return web.json_response({"ok": False, "error": "no_tv_device_connected"}, status=409)
    res = await dispatch_launcher_command(serial, "tv_control_app", {"action": "launch", "package": pkg})
    return web.json_response(res)


@tv_remote_v1_routes.get("/api/v1/debloat")
async def v1_tv_debloat_plan(request: web.Request) -> web.Response:
    brand = str(request.query.get("brand") or "google_tv").lower().strip()
    items = _DEBLOAT_CATALOG.get(brand, _DEBLOAT_CATALOG["google_tv"])
    candidates = [{"package": pkg, "label": label, "protected": pkg in _PROTECTED_PACKAGES} for pkg, label in items]
    return web.json_response({"ok": True, "brand": brand, "candidates": candidates})


@tv_remote_v1_routes.post("/api/v1/debloat/apply")
async def v1_tv_debloat_apply(request: web.Request) -> web.Response:
    body = await _safe_json(request)
    if body is None:
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    raw_pkgs = body.get("packages") or []
    if not isinstance(raw_pkgs, list):
        return web.json_response({"ok": False, "error": "packages must be a list"}, status=400)
    for p in raw_pkgs:
        if not isinstance(p, str) or not _SAFE_PKG_RE.match(p):
            return web.json_response({"ok": False, "error": "invalid package"}, status=400)
        if p in _PROTECTED_PACKAGES:
            return web.json_response({"ok": False, "error": "protected_package"}, status=403)
    serial = _target_serial(request, body)
    if not serial:
        return web.json_response({"ok": False, "error": "no_tv_device_connected"}, status=409)
    res = await dispatch_launcher_command(serial, "tv_debloat_run", {"packages": raw_pkgs})
    return web.json_response(res)


@tv_remote_v1_routes.post("/api/v1/tweaks")
async def v1_tv_tweaks(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    body = await _safe_json(request)
    if body is None:
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    key = str(body.get("key") or "").strip().lower()
    value = str(body.get("value") or "").strip()
    if key not in {"clear_caches", "animation_scale", "private_dns"}:
        return web.json_response({"ok": False, "error": "unsupported tweak"}, status=400)
    if key == "private_dns" and value and not _SAFE_DNS_RE.match(value):
        return web.json_response({"ok": False, "error": "invalid private_dns hostname"}, status=400)
    if key == "animation_scale":
        try:
            scale = float(value)
            if not (0.0 <= scale <= 2.0):
                raise ValueError("out of range")
        except ValueError:
            return web.json_response({"ok": False, "error": "invalid animation_scale"}, status=400)
    serial = _target_serial(request, body)
    if not serial:
        return web.json_response({"ok": True, "queued": True, "key": key, "value": value, "connected": False})
    return web.json_response({"ok": True, "key": key, "value": value, "serial": serial})


@tv_remote_v1_routes.post("/api/v1/shell")
async def v1_tv_shell(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    body = await _safe_json(request)
    if body is None:
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    command = str(body.get("command") or "").strip()
    if not command or not any(command == p.strip() or command.startswith(p) for p in _ALLOWED_SHELL_PREFIXES):
        return web.json_response({"ok": False, "error": "command_not_allowlisted"}, status=403)
    if any(tok in command for tok in (";", "&&", "||", "|", "`", "$(")):
        return web.json_response({"ok": False, "error": "shell_metacharacters_blocked"}, status=400)
    serial = _target_serial(request, body)
    if not serial:
        return web.json_response({"ok": False, "error": "no_tv_device_connected"}, status=409)
    return web.json_response({"ok": True, "command": command, "output": "", "connected": True})
