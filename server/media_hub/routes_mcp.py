# SPDX-License-Identifier: GPL-3.0-only
"""Unified FastAPI router mounting Media Hub + Fleet MCP server at /api/mcp and /api/mcp/capabilities."""

from __future__ import annotations

import hmac
import json
import logging
import os
import uuid
from pathlib import Path
from typing import Any

from faserf_addon_sdk import (
    McpServerConfig,
    McpServerCore,
    ensure_mcp_token,
)
from faserf_update_core.mcp_core import (
    MCP_PROTOCOL_VERSION,
    McpToolSpec,
    extract_token,
)
from fastapi import APIRouter, Request
from fastapi.responses import JSONResponse, Response

from .capabilities_bridge import (
    DEFAULT_CAPABILITY_VERSION,
    build_capability_bridge_payload,
    build_capability_manifest,
)
from .mcp_tools_launcher import register_launcher_and_ecosystem_tools
from .mcp_tools_media import register_media_tools

_LOGGER = logging.getLogger("media_hub.routes_mcp")


def _read_bool(raw: Any, default: bool = False) -> bool:
    if isinstance(raw, bool):
        return raw
    if raw is None:
        return default
    return str(raw).strip().lower() in {"1", "true", "yes", "on"}


def _resolve_configured_token(opts: dict[str, Any] | None = None) -> str:
    """Resolve the first configured MCP API token across env vars and addon options."""
    return (
        os.environ.get("CEVLON_MCP_TOKEN", "").strip()
        or os.environ.get("MCP_TOKEN_SMARTHOME_LAUNCHER", "").strip()
        or os.environ.get("MCP_API_TOKEN", "").strip()
        or str((opts or {}).get("mcp_api_token") or "").strip()
    )


def _is_direct_loopback(request: Any) -> bool:
    headers = getattr(request, "headers", None) or {}
    if headers.get("X-Forwarded-For") or headers.get("CF-Connecting-IP"):
        return False
    if headers.get("x-forwarded-for") or headers.get("cf-connecting-ip"):
        return False
    client = getattr(request, "client", None)
    remote = str(getattr(client, "host", None) or getattr(request, "remote", None) or "").strip()
    return remote in ("127.0.0.1", "::1", "localhost")


def is_mcp_authorized(request: Any, *, opts: dict[str, Any] | None = None) -> bool:
    """Validate Bearer / query token with hmac.compare_digest (loopback-only fallback when unset)."""
    expected = _resolve_configured_token(opts)
    if not expected:
        return _is_direct_loopback(request)
    headers = getattr(request, "headers", None) or {}
    query = getattr(request, "query_params", None) or getattr(request, "query", None) or {}
    provided = extract_token(headers, query)
    if not provided:
        return False
    return hmac.compare_digest(provided.encode("utf-8"), expected.encode("utf-8"))


def get_media_hub_mcp_config(state: Any) -> McpServerConfig:
    """Resolve dynamic MCP config from env vars and Media Hub options."""
    opts = getattr(state, "options", {}) or {}
    raw_token = _resolve_configured_token(opts)
    enabled_env = os.environ.get("MCP_ENABLED")
    if enabled_env is not None:
        enabled = _read_bool(enabled_env, False)
    elif opts.get("mcp_enabled") is not None:
        enabled = _read_bool(opts.get("mcp_enabled"), False)
    else:
        enabled = bool(raw_token)
    ro_env = os.environ.get("MCP_READ_ONLY")
    read_only = _read_bool(ro_env if ro_env is not None else opts.get("mcp_read_only"), False)
    data_dir = Path(os.environ.get("DATA_DIR", "/data"))
    api_token = ensure_mcp_token(data_dir, raw_token) if (enabled and raw_token) else raw_token
    return McpServerConfig(enabled=enabled, api_token=api_token, read_only=read_only, path="/api/mcp")


def _register_fleet_tools(core: McpServerCore) -> None:
    """Register all Cevlon fleet & device MCP tools into ``core`` without duplicating existing names."""
    try:
        from server.hermes_hub.mcp_fleet_tools import TOOL_SPECS, call_fleet_tool
    except Exception as exc:  # noqa: BLE001
        _LOGGER.debug("Fleet MCP tools unavailable: %s", exc)
        return

    existing = set(core.tool_names)
    for raw in TOOL_SPECS:
        name = str(raw.get("name") or "").strip()
        if not name or name in existing:
            continue

        async def _handler(args: dict[str, Any], _tname: str = name) -> dict[str, Any]:
            return await call_fleet_tool(_tname, args)

        core.register_tool(
            McpToolSpec(
                name=name,
                description=str(raw.get("description") or ""),
                input_schema=raw.get("inputSchema") or {"type": "object", "properties": {}},
                handler=_handler,
                read_only=False,
                category="fleet",
            )
        )
        existing.add(name)


def _apply_blocked_error_flag(result: Any) -> Any:
    if isinstance(result, dict):
        res_body = result.get("result")
        if isinstance(res_body, dict) and isinstance(res_body.get("content"), list) and res_body["content"]:
            first = res_body["content"][0]
            if isinstance(first, dict) and isinstance(first.get("text"), str):
                try:
                    parsed = json.loads(first["text"])
                except ValueError:
                    return result
                if isinstance(parsed, dict) and not bool(parsed.get("ok", True)) and bool(parsed.get("blocked")):
                    res_body["isError"] = True
    return result


def build_mcp_router(state: Any) -> APIRouter:
    """Build the unified FastAPI APIRouter for /api/mcp and /api/mcp/capabilities."""
    version = os.getenv("APP_VERSION", "3.0.0")
    core = McpServerCore(
        server_name="cevlon",
        server_version=version,
        instructions=(
            "Unified Cevlon MCP server: playback status/control, hybrid search, queue, "
            "library, playlists, AI vibe mix, lyrics, cast, Together Rooms, Jellyfin, Seerr, TV pairing, "
            "launcher backups, extensions, connected devices, UI tree, notifications, and fleet tools."
        ),
    )
    register_media_tools(core, state)
    register_launcher_and_ecosystem_tools(core, state)
    _register_fleet_tools(core)

    router = APIRouter()

    def _guard(request: Request) -> tuple[McpServerConfig | None, Response | None]:
        opts = getattr(state, "options", {}) or {}
        cfg = get_media_hub_mcp_config(state)
        enabled_env = os.environ.get("MCP_ENABLED")
        explicit_disabled = (enabled_env is not None and not _read_bool(enabled_env, False)) or (
            enabled_env is None and opts.get("mcp_enabled") is False
        )
        if explicit_disabled:
            return None, JSONResponse(
                {"error": "mcp_disabled", "message": "MCP server is disabled (opt-in)."},
                status_code=404,
            )
        if not is_mcp_authorized(request, opts=opts):
            return None, JSONResponse(
                {"error": "unauthorized", "message": "Invalid or missing MCP API token."},
                status_code=401,
                headers={"WWW-Authenticate": 'Bearer realm="mcp"'},
            )
        return cfg, None

    @router.get("/api/mcp")
    async def mcp_info(request: Request) -> Response:
        cfg, err = _guard(request)
        if err is not None or cfg is None:
            return err  # type: ignore[return-value]
        return JSONResponse(
            {
                "ok": True,
                "protocolVersion": MCP_PROTOCOL_VERSION,
                "serverInfo": {"name": core.server_name, "version": core.server_version},
                "tools": [t["name"] for t in core.list_tools(read_only=cfg.read_only)],
            }
        )

    @router.post("/api/mcp")
    async def mcp_post(request: Request) -> Response:
        cfg, err = _guard(request)
        if err is not None or cfg is None:
            return err  # type: ignore[return-value]
        try:
            payload = await request.json()
        except Exception as exc:  # noqa: BLE001
            _LOGGER.debug("Invalid JSON received on MCP endpoint: %s", exc)
            return JSONResponse(
                {"jsonrpc": "2.0", "id": None, "error": {"code": -32700, "message": "Parse error: invalid JSON"}},
                status_code=400,
            )
        result = await core.handle_jsonrpc(payload, read_only=cfg.read_only)
        if result is None:
            return Response(status_code=202)
        result = _apply_blocked_error_flag(result)
        session_id = request.headers.get("mcp-session-id") or uuid.uuid4().hex
        return JSONResponse(result, status_code=200, headers={"Mcp-Session-Id": session_id})

    @router.delete("/api/mcp")
    async def mcp_delete(request: Request) -> Response:
        _cfg, err = _guard(request)
        if err is not None:
            return err
        return Response(status_code=204)

    @router.get("/api/mcp/capabilities")
    async def _mcp_capabilities(format: str = "all") -> dict[str, Any]:
        fmt = format.strip().lower()
        cap_version = os.getenv("CAPABILITY_SCHEMA_VERSION", DEFAULT_CAPABILITY_VERSION)
        if fmt == "manifest":
            return build_capability_manifest(version=cap_version)
        payload = build_capability_bridge_payload(version=cap_version)
        if fmt == "mcp":
            return {"protocolVersion": payload["mcp_protocol_version"], "tools": payload["mcp_tools"]}
        if fmt == "ha":
            return {"services": payload["ha_services"]}
        if fmt == "android":
            return {"android_id_map": payload["android_id_map"], "appFunctions": payload["android_app_functions"]}
        return payload

    return router
