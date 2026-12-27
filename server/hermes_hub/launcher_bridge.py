"""Launcher-only MCP bridge replacing direct Hub ADB sockets and CLI execution.

All Android / TV / Virtual Android actions route exclusively through the SmartHome Launcher
HA integration MCP endpoint (``smarthome-launcher``) or MCPHub ``$smart``. Zero ``adb``
binary calls, zero ``:5555`` TCP connections, zero hardcoded private hostnames.
"""

from __future__ import annotations

import asyncio
import json
import logging
import os
from typing import Any

import aiohttp

log = logging.getLogger("hub.launcher_bridge")

_DEBLOAT_CATALOG: dict[str, list[tuple[str, str]]] = {
    "google_tv": [
        ("com.google.android.videos", "Google TV Movies"),
        ("com.google.android.music", "Google Play Music"),
        ("com.google.android.feedback", "Market Feedback Agent"),
    ],
    "tcl": [
        ("com.tcl.partner.custom", "TCL Partner Customization"),
        ("com.tcl.tvweishi", "TCL TV Guard"),
        ("com.tcl.browser", "TCL Browser"),
    ],
    "sony": [
        ("com.sony.dtv.braviashop", "Sony Bravia Shop"),
        ("com.sony.dtv.demos", "Sony Retail Demo"),
    ],
    "amazon": [
        ("com.amazon.device.sale.service", "Amazon Offers"),
        ("com.amazon.hedwig", "Fire TV Telemetry"),
    ],
}

_PROTECTED_PACKAGES = frozenset(
    {
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.tv.settings",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "de.fabiseitz.hermeslink",
        "de.fabiseitz.hermeslink.tv",
        "de.fabiseitz.launcher",
    }
)


def _resolve_mcp_endpoint() -> tuple[str, str, bool, str]:
    """Return ``(url, token, use_mcphub_wrapper, tool_prefix)`` from env."""
    direct_url = os.getenv("CEVLON_HA_MCP_URL", "").strip() or os.getenv("SMARTHOME_LAUNCHER_MCP_URL", "").strip()
    if direct_url:
        tok = os.getenv("CEVLON_HA_MCP_TOKEN", "").strip() or os.getenv("SMARTHOME_LAUNCHER_MCP_TOKEN", "").strip()
        return direct_url, tok, False, ""
    mcphub_url = os.getenv("MCPHUB_URL", "").strip()
    if mcphub_url:
        tok = os.getenv("MCPHUB_TOKEN", "").strip()
        return mcphub_url, tok, True, "cevlon-"
    ha_url = os.getenv("HA_URL", "").strip().rstrip("/")
    if ha_url:
        tok = os.getenv("CEVLON_HA_MCP_TOKEN", "").strip() or os.getenv("SMARTHOME_LAUNCHER_MCP_TOKEN", "").strip()
        return f"{ha_url}/api/cevlon/mcp", tok, False, ""
    return "", "", False, ""


def _parse_mcp_response(raw: str) -> dict[str, Any]:
    text = raw.strip()
    if not text:
        return {}
    if text.startswith("{"):
        parsed = json.loads(text)
        return parsed if isinstance(parsed, dict) else {}
    last: dict[str, Any] = {}
    for line in text.splitlines():
        if line.startswith("data:"):
            chunk = line[5:].strip()
            if chunk.startswith("{"):
                parsed = json.loads(chunk)
                if isinstance(parsed, dict):
                    last = parsed
    return last


def _extract_payload(result: dict[str, Any]) -> dict[str, Any]:
    content = result.get("content")
    if isinstance(content, list):
        for item in content:
            if isinstance(item, dict) and item.get("type") == "text":
                raw_text = str(item.get("text") or "").strip()
                if raw_text.startswith("{"):
                    try:
                        parsed = json.loads(raw_text)
                        if isinstance(parsed, dict):
                            return parsed
                    except ValueError as exc:
                        log.debug("Non-JSON MCP text payload: %s", exc)
                return {"ok": not bool(result.get("isError")), "text": raw_text}
    if "ok" in result:
        return result
    return {"ok": not bool(result.get("isError")), "result": result}


async def _call_launcher_mcp(
    short_tool: str,
    arguments: dict[str, Any] | None = None,
    *,
    timeout_s: float = 30.0,
) -> dict[str, Any]:
    url, token, use_wrapper, prefix = _resolve_mcp_endpoint()
    if not url:
        return {"ok": False, "error": "smarthome_launcher_mcp_unconfigured"}

    full_name = f"{prefix}{short_tool}" if prefix and not short_tool.startswith(prefix) else short_tool
    headers = {
        "Content-Type": "application/json",
        "Accept": "application/json, text/event-stream",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"

    rpc_name = "mcphub_call_tool" if use_wrapper else full_name
    rpc_args = {"tool_name": full_name, "arguments": dict(arguments or {})} if use_wrapper else dict(arguments or {})
    body = {
        "jsonrpc": "2.0",
        "id": 1,
        "method": "tools/call",
        "params": {"name": rpc_name, "arguments": rpc_args},
    }
    try:
        async with (
            aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=timeout_s)) as session,
            session.post(url, json=body, headers=headers) as resp,
        ):
            raw = await resp.text()
            if resp.status >= 400:
                return {"ok": False, "error": f"HTTP {resp.status}: {raw[:200]}"}
            parsed = _parse_mcp_response(raw)
    except (aiohttp.ClientError, TimeoutError, OSError) as exc:
        return {"ok": False, "error": f"launcher_mcp_unreachable: {exc}"}

    if "error" in parsed:
        return {"ok": False, "error": str(parsed["error"])[:240]}
    return _extract_payload(parsed.get("result") or {})


async def list_launcher_devices() -> list[dict[str, Any]]:
    """List devices registered in the Home Assistant SmartHome Launcher integration."""
    res = await _call_launcher_mcp("launcher_list_devices", {})
    if not res.get("ok"):
        return []
    devices = res.get("devices")
    return devices if isinstance(devices, list) else []


async def dispatch_launcher_command(
    device: str,
    action: str,
    params: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Translate Hub TV/remote actions to ``smarthome-launcher`` MCP calls."""
    p = dict(params or {})
    act = action.strip().lower()
    dev = device.strip()
    approved = bool(p.get("telegram_approved", False))

    if act == "tv_list_apps":
        return await _call_launcher_mcp("launcher_list_apps", {"device": dev})
    if act == "tv_control_app":
        sub = str(p.get("action") or "launch").lower()
        pkg = str(p.get("package") or "")
        tool = "launcher_stop_app" if sub in {"stop", "kill", "force_stop"} else "launcher_launch_app"
        return await _call_launcher_mcp(tool, {"device": dev, "package": pkg})
    if act == "tv_debloat_run":
        pkgs = p.get("packages") or []
        return await _call_launcher_mcp(
            "launcher_debloat",
            {"device": dev, "action": "apply", "packages": pkgs, "telegram_approved": approved},
        )
    if act == "tv_tweak" and str(p.get("tweak") or "").lower() == "screenshot":
        return await _call_launcher_mcp(
            "launcher_screenshot",
            {"device": dev, "telegram_approved": approved},
        )
    if act == "tv_tweak":
        return await _call_launcher_mcp(
            "launcher_set_tweak",
            {"device": dev, "key": str(p.get("key") or p.get("tweak") or ""), "value": p.get("value")},
        )
    if act in {"shell", "adb_shell"}:
        return await _call_launcher_mcp(
            "launcher_adb_command",
            {"device": dev, "command": str(p.get("command") or ""), "telegram_approved": approved},
        )
    if act in {"key", "keyevent"}:
        return await _call_launcher_mcp(
            "launcher_send_remote_key",
            {"device": dev, "key": str(p.get("key") or p.get("keycode") or "")},
        )
    if act in {"ui_tree", "ui_dump"}:
        return await _call_launcher_mcp("launcher_ui_tree", {"device": dev})
    if act in {"tap", "swipe", "scroll", "click", "long_click", "set_text", "ui_action"}:
        return await _call_launcher_mcp(
            "launcher_ui_action",
            {"device": dev, "action": str(p.get("action") or act), "params": p, "telegram_approved": approved},
        )
    return await _call_launcher_mcp(
        "launcher_ui_action",
        {"device": dev, "action": act, "params": p, "telegram_approved": approved},
    )


def dispatch_launcher_command_sync(
    device: str,
    action: str,
    params: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Convenience wrapper for sync contexts."""
    return asyncio.run(dispatch_launcher_command(device, action, params))
