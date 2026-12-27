"""Async HTTP client and helpers for the native Hermes faserf-agy-suite plugin API."""

from __future__ import annotations

import asyncio
import logging
import os
from typing import Any

import aiohttp
from aiohttp import web

log = logging.getLogger("hub.hermes_plugin_client")

PLUGIN_PREFIX = "/api/plugins/faserf-agy-suite"
_BG_WEBHOOK_TASKS: set[asyncio.Task[tuple[bool, int, dict[str, Any]]]] = set()
_NODE_ACTION_MAP: dict[str, str] = {
    "start": "wake",
    "stop": "stop",
    "handoff": "resume",
    "refresh": "refresh",
}


def resolve_hermes_plugin_base() -> tuple[str, dict[str, str]]:
    """Return (base_url, headers) for the Hermes plugin API without hardcoding hosts."""
    base_url = (
        (os.getenv("HERMES_PLUGIN_API_URL") or os.getenv("HERMES_DASHBOARD_URL") or os.getenv("HERMES_URL") or "")
        .strip()
        .rstrip("/")
    )
    if not base_url:
        return "", {}
    token = (
        os.getenv("HERMES_API_KEY")
        or os.getenv("HERMES_DASHBOARD_TOKEN")
        or os.getenv("API_SERVER_KEY")
        or os.getenv("HERMES_KEY")
        or ""
    ).strip()
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
        headers["X-Hermes-Token"] = token
    return base_url, headers


async def plugin_request(
    method: str,
    path: str,
    payload: dict[str, Any] | None = None,
    *,
    timeout_sec: float = 10.0,
) -> tuple[bool, int, dict[str, Any]]:
    """Call `/api/plugins/faserf-agy-suite/{path}` and return (ok, status, json_dict)."""
    base_url, headers = resolve_hermes_plugin_base()
    if not base_url:
        return False, 503, {"ok": False, "error": "hermes_plugin_not_configured"}
    url = f"{base_url}{PLUGIN_PREFIX}/{path.lstrip('/')}"
    req_kwargs: dict[str, Any] = {"headers": headers}
    if payload is not None and method.upper() not in ("GET", "HEAD"):
        req_kwargs["json"] = payload
    try:
        async with (
            aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=timeout_sec)) as session,
            session.request(method.upper(), url, **req_kwargs) as resp,
        ):
            try:
                data = await resp.json(content_type=None)
            except (aiohttp.ContentTypeError, ValueError) as _exc:
                data = {"ok": resp.status < 400, "status": resp.status}
            if not isinstance(data, dict):
                data = {"ok": resp.status < 400, "data": data}
            return resp.status < 400, resp.status, data
    except (aiohttp.ClientError, TimeoutError, OSError) as exc:
        log.warning("Hermes plugin %s %s failed: %s", method.upper(), path, exc)
        return False, 502, {"ok": False, "error": str(exc)}


def fire_plugin_webhook(path: str, payload: dict[str, Any], *, timeout: float = 6.0) -> bool:
    """Schedule a fire-and-forget POST to the Hermes plugin API on the running event loop."""
    if not resolve_hermes_plugin_base()[0]:
        return False
    try:
        loop = asyncio.get_running_loop()
    except RuntimeError:
        log.debug("Skipping Hermes plugin webhook %s outside event loop", path)
        return False
    task = loop.create_task(plugin_request("POST", path, payload, timeout_sec=timeout))
    _BG_WEBHOOK_TASKS.add(task)
    task.add_done_callback(_BG_WEBHOOK_TASKS.discard)
    return True


async def delegate_node_action(node: str, action: str) -> web.Response | None:
    """Forward wake/stop/handoff/refresh node actions to the Hermes plugin when configured."""
    if action not in _NODE_ACTION_MAP or not resolve_hermes_plugin_base()[0]:
        return None
    _ok, status, data = await plugin_request(
        "POST",
        f"fleet/{node}/{_NODE_ACTION_MAP[action]}",
        {},
        timeout_sec=20.0,
    )
    return web.json_response(
        {**data, "node": node, "action": action, "delegated": True},
        status=status if status >= 200 else 502,
    )


async def delegate_account_switch(nodes: list[str], account: str) -> bool:
    """Ask the Hermes plugin to rotate the specified nodes to account; True if any succeeded."""
    if not resolve_hermes_plugin_base()[0] or not nodes:
        return False
    any_ok = False
    for node in nodes:
        ok, _status, _data = await plugin_request(
            "POST",
            "quota/rotate",
            {"node": node, "account": account},
            timeout_sec=20.0,
        )
        if ok:
            any_ok = True
    return any_ok


async def proxy_telegram_control_config(method: str, request: web.Request | None = None) -> web.Response:
    """Proxy GET/PATCH /api/agy/telegram-control/config to the Hermes plugin config endpoint."""
    payload: dict[str, Any] | None = None
    if method.upper() == "PATCH" and request is not None:
        try:
            body = await request.json()
        except (ValueError, aiohttp.ContentTypeError) as _exc:
            return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
        if not isinstance(body, dict):
            return web.json_response({"ok": False, "error": "invalid_payload"}, status=400)
        payload = body
    _ok, status, data = await plugin_request(method, "config", payload, timeout_sec=10.0)
    return web.json_response(data, status=status)
