"""Unified Cevlon MCP device, ADB, phone, TV, QA/E2E, and Windows tool specs & dispatcher.

Proxies exclusively to the Home Assistant ``cevlon`` integration MCP endpoint
(``CEVLON_HA_MCP_URL`` / ``CEVLON_HA_MCP_TOKEN``). Zero external ADB sockets.
"""

from __future__ import annotations

from typing import Any

from .launcher_bridge import _call_launcher_mcp

DEVICE_TOOL_SPECS: list[dict[str, Any]] = [
    {
        "name": "cevlon_list_devices",
        "description": "List all Cevlon Android TV, Phone, Virtual Android, and Windows devices with online state, foreground app, and privileged flag.",
        "inputSchema": {"type": "object", "properties": {"device": {"type": "string"}}},
    },
    {
        "name": "cevlon_adb_command",
        "description": "Execute an ADB shell command on Virtual Android, Wohnzimmer TV, or Pixel exclusively via Cevlon Companion self-ADB/Shizuku (Pixel gated unless telegram_approved=true).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "command": {"type": "string"},
                "telegram_approved": {"type": "boolean"},
            },
            "required": ["command"],
        },
    },
    {
        "name": "cevlon_screenshot",
        "description": "Capture a base64 PNG screenshot from Virtual Android, Wohnzimmer TV, or Pixel via Cevlon Companion (replaces adb screencap).",
        "inputSchema": {
            "type": "object",
            "properties": {"device": {"type": "string"}, "telegram_approved": {"type": "boolean"}},
        },
    },
    {
        "name": "cevlon_ui_tree",
        "description": "Dump redacted Android Accessibility UI hierarchy / uiautomator XML tree via Cevlon Companion (read-only).",
        "inputSchema": {
            "type": "object",
            "properties": {"device": {"type": "string"}, "max_nodes": {"type": "integer"}},
        },
    },
    {
        "name": "cevlon_ui_action",
        "description": "Perform Android UI actions (tap, swipe, scroll, click, long_click, set_text, type, back, home) via Cevlon Accessibility / self-ADB.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "action": {"type": "string"},
                "params": {"type": "object"},
                "telegram_approved": {"type": "boolean"},
            },
            "required": ["action"],
        },
    },
    {
        "name": "cevlon_logcat",
        "description": "Fetch bounded, redacted Android ADB logcat lines via Cevlon Companion.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "lines": {"type": "integer"},
                "tag": {"type": "string"},
                "filter": {"type": "string"},
                "telegram_approved": {"type": "boolean"},
            },
        },
    },
    {
        "name": "cevlon_install_apk",
        "description": "Install an APK by URL or device path via Cevlon Companion (replaces adb install).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "url": {"type": "string"},
                "telegram_approved": {"type": "boolean"},
            },
            "required": ["url"],
        },
    },
    {
        "name": "cevlon_list_apps",
        "description": "List installed Android apps/packages via Cevlon Companion (pm list packages).",
        "inputSchema": {"type": "object", "properties": {"device": {"type": "string"}}},
    },
    {
        "name": "cevlon_launch_app",
        "description": "Launch an Android app by package name via Cevlon.",
        "inputSchema": {
            "type": "object",
            "properties": {"device": {"type": "string"}, "package": {"type": "string"}},
            "required": ["package"],
        },
    },
    {
        "name": "cevlon_stop_app",
        "description": "Force-stop an Android app by package name via Cevlon.",
        "inputSchema": {
            "type": "object",
            "properties": {"device": {"type": "string"}, "package": {"type": "string"}},
            "required": ["package"],
        },
    },
    {
        "name": "cevlon_uninstall_app",
        "description": "Uninstall or disable an Android app package via Cevlon (replaces adb uninstall).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "package": {"type": "string"},
                "telegram_approved": {"type": "boolean"},
            },
            "required": ["package"],
        },
    },
    {
        "name": "cevlon_send_remote_key",
        "description": "Send a remote keycode / ADB keyevent (DPAD_UP, HOME, BACK, ENTER, PLAY_PAUSE, VOLUME_UP).",
        "inputSchema": {
            "type": "object",
            "properties": {"device": {"type": "string"}, "key": {"type": "string"}},
            "required": ["key"],
        },
    },
    {
        "name": "cevlon_media_control",
        "description": "Send media transport command (play|pause|stop|next|previous|volume_up|volume_down|mute).",
        "inputSchema": {
            "type": "object",
            "properties": {"device": {"type": "string"}, "action": {"type": "string"}},
            "required": ["action"],
        },
    },
    {
        "name": "cevlon_files_transfer",
        "description": "List, download, upload, or delete files on an Android device via Cevlon (replaces adb push/pull/ls).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "operation": {"type": "string"},
                "path": {"type": "string"},
                "content_base64": {"type": "string"},
                "telegram_approved": {"type": "boolean"},
            },
            "required": ["operation"],
        },
    },
    {
        "name": "cevlon_debloat",
        "description": "List, apply, or undo Android TV debloat packages.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "action": {"type": "string"},
                "packages": {"type": "array", "items": {"type": "string"}},
                "telegram_approved": {"type": "boolean"},
            },
        },
    },
    {
        "name": "cevlon_set_tweak",
        "description": "Set a Cevlon Companion tweak (private_dns, animation_scale, clear_caches).",
        "inputSchema": {
            "type": "object",
            "properties": {"device": {"type": "string"}, "key": {"type": "string"}, "value": {}},
            "required": ["key", "value"],
        },
    },
    {
        "name": "cevlon_device_vitals",
        "description": "Get live Android battery %, charging, WiFi/Tailscale, CPU/RAM, foreground app, and local ADB readiness.",
        "inputSchema": {"type": "object", "properties": {"device": {"type": "string"}}},
    },
    {
        "name": "cevlon_phone_notifications",
        "description": "List, dismiss, or reply to Android notifications (dismiss/reply gated on Pixel).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "action": {"type": "string"},
                "key": {"type": "string"},
                "text": {"type": "string"},
                "limit": {"type": "integer"},
                "telegram_approved": {"type": "boolean"},
            },
        },
    },
    {
        "name": "cevlon_phone_sms",
        "description": "List SMS/threads or send SMS (send strictly gated on Pixel unless telegram_approved=true).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "action": {"type": "string"},
                "to": {"type": "string"},
                "body": {"type": "string"},
                "limit": {"type": "integer"},
                "telegram_approved": {"type": "boolean"},
            },
        },
    },
    {
        "name": "cevlon_phone_calls",
        "description": "List call logs or place a call (calling strictly gated on Pixel unless telegram_approved=true).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "action": {"type": "string"},
                "number": {"type": "string"},
                "limit": {"type": "integer"},
                "telegram_approved": {"type": "boolean"},
            },
        },
    },
    {
        "name": "cevlon_phone_control",
        "description": "Control Android hardware: ring_device, set_dnd, set_ringer, set_volume, set_torch, get_clipboard, set_clipboard.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "action": {"type": "string"},
                "params": {"type": "object"},
                "telegram_approved": {"type": "boolean"},
            },
            "required": ["action"],
        },
    },
    # Autonomous Virtual Android & CI E2E QA tools
    {
        "name": "cevlon_wait_for_node",
        "description": "QA/E2E: Poll Android UI tree until a selector (text, desc, or res_id) appears or timeout expires.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "selector_key": {"type": "string"},
                "selector_value": {"type": "string"},
                "timeout_ms": {"type": "integer"},
                "interval_ms": {"type": "integer"},
            },
            "required": ["selector_value"],
        },
    },
    {
        "name": "cevlon_crash_check",
        "description": "QA/E2E: Check Android crashes/ANRs/dropbox and recent fatal error logcat (optionally clear logcat).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "clear_logcat": {"type": "boolean"},
                "telegram_approved": {"type": "boolean"},
            },
        },
    },
    {
        "name": "cevlon_launch_intent",
        "description": "QA/E2E: Launch an Android component, action, or deep-link URI with am start -W and report startup TotalTime ms.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "component": {"type": "string"},
                "action": {"type": "string"},
                "uri": {"type": "string"},
                "package": {"type": "string"},
                "telegram_approved": {"type": "boolean"},
            },
        },
    },
    {
        "name": "cevlon_app_reset",
        "description": "QA/E2E: Clear app data/state via pm clear (refuses protected system/launcher packages).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "package": {"type": "string"},
                "telegram_approved": {"type": "boolean"},
            },
            "required": ["package"],
        },
    },
    {
        "name": "cevlon_app_permissions",
        "description": "QA/E2E: Grant/revoke Android runtime permissions or appops allow/deny.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "action": {"type": "string"},
                "package": {"type": "string"},
                "permission": {"type": "string"},
                "telegram_approved": {"type": "boolean"},
            },
            "required": ["action", "package", "permission"],
        },
    },
    {
        "name": "cevlon_screen_record",
        "description": "QA/E2E: Capture a bounded MP4 screen recording or multi-frame PNG burst from Virtual Android / TV.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "mode": {"type": "string"},
                "seconds": {"type": "integer"},
                "frames": {"type": "integer"},
                "interval_ms": {"type": "integer"},
                "telegram_approved": {"type": "boolean"},
            },
        },
    },
    {
        "name": "cevlon_perf_profile",
        "description": "QA/E2E: Collect meminfo PSS MB, gfxinfo janky frames %, and device vitals for a package.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "package": {"type": "string"},
                "telegram_approved": {"type": "boolean"},
            },
        },
    },
    # TCL & Windows passthrough
    {
        "name": "cevlon_tcl_control",
        "description": "TCL TV control (audit, optimize, audio_only, audio_output, settings).",
        "inputSchema": {
            "type": "object",
            "properties": {"device": {"type": "string"}, "action": {"type": "string"}, "params": {"type": "object"}},
            "required": ["action"],
        },
    },
    {
        "name": "cevlon_windows_action",
        "description": "Windows Desktop Companion v2 proxy (powershell, screenshot, input, window, file, notify, system).",
        "inputSchema": {
            "type": "object",
            "properties": {"device": {"type": "string"}, "action": {"type": "string"}, "params": {"type": "object"}},
            "required": ["action"],
        },
    },
    # Local Focus / DND & Continuity controls
    {
        "name": "cevlon_dnd_status",
        "description": "Get cross-platform Focus/DND schedule state, wind-down, active mode, digest queue count, and continuity status.",
        "inputSchema": {
            "type": "object",
            "properties": {"device": {"type": "string"}},
        },
    },
    {
        "name": "cevlon_dnd_control",
        "description": "Control Focus/DND overrides (on|off|on_1h|on_2h|pause_30m|until_next|clear) or flush digest (flush_digest).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "device": {"type": "string"},
                "action": {"type": "string"},
                "slot_label": {"type": "string"},
            },
            "required": ["action"],
        },
    },
]

DEVICE_TOOL_NAMES = frozenset(spec["name"] for spec in DEVICE_TOOL_SPECS)

_TCL_MAP = {
    "audit": "cevlon_tcl_audit",
    "optimize": "cevlon_tcl_optimize",
    "audio_only": "cevlon_tcl_audio_only",
    "audio_output": "cevlon_tcl_audio_output",
    "settings": "cevlon_open_tcl_settings",
}

_WIN_MAP = {
    "powershell": "windows_powershell",
    "screenshot": "windows_screenshot",
    "input": "windows_input",
    "window": "windows_window_action",
    "file": "windows_file_op",
    "notify": "windows_notify",
    "system": "windows_system_action",
}


async def call_device_tool(name: str, args: dict[str, Any]) -> dict[str, Any]:
    """Forward a ``cevlon_*`` device/ADB/phone/QA tool call to the HA ``cevlon`` MCP (or handle DND locally)."""
    if name == "cevlon_dnd_status":
        from .dnd_engine import build_continuity_state, evaluate_dnd_state

        dev = args.get("device") or None
        return {"ok": True, "dnd": evaluate_dnd_state(device_id=dev), "continuity": build_continuity_state(device_id=dev)}
    if name == "cevlon_dnd_control":
        from .dnd_engine import _broadcast_dnd_event, apply_dnd_override, build_continuity_state, flush_focus_digest

        act = str(args.get("action") or "").strip().lower()
        dev = str(args.get("device") or "")
        if act == "flush_digest":
            digest = flush_focus_digest(slot_label=str(args.get("slot_label") or "mcp"))
            await _broadcast_dnd_event("dnd.digest_ready", digest, origin_device_id=dev)
            return {"ok": True, "digest": digest}
        try:
            status = apply_dnd_override(act, origin_device_id=dev)
        except ValueError as exc:
            return {"ok": False, "error": str(exc)}
        await _broadcast_dnd_event("dnd.state_changed", status, origin_device_id=dev)
        await _broadcast_dnd_event("continuity.state_updated", build_continuity_state(device_id=dev or None), origin_device_id=dev)
        return {"ok": True, **status}
    if name == "cevlon_tcl_control":
        act = str(args.get("action") or "audit").lower()
        target = _TCL_MAP.get(act, "cevlon_tcl_audit")
        params = dict(args.get("params") or {})
        if args.get("device"):
            params["device"] = args["device"]
        return await _call_launcher_mcp(target, params)
    if name == "cevlon_windows_action":
        act = str(args.get("action") or "screenshot").lower()
        target = _WIN_MAP.get(act, "windows_screenshot")
        params = dict(args.get("params") or {})
        if args.get("device"):
            params["device"] = args["device"]
        return await _call_launcher_mcp(target, params)
    return await _call_launcher_mcp(name, args)
