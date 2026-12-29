# SPDX-License-Identifier: GPL-3.0-only
"""Unified v11 capability bridge mapping MCP tools, HA services, and Android @AppFunction IDs.

Conforms strictly to ``shared/ecosystem/capability-bridge.schema.json`` (``faserf-ai-core`` v11).
"""

from __future__ import annotations

from typing import Any

from faserf_ai_core.capabilities import (
    MCP_PROTOCOL_VERSION,
    CapabilitySpec,
    to_android_app_function_spec,
    to_ha_service_schema,
    to_mcp_tool,
    validate_capability_manifest,
)

CAPABILITY_SCHEMA_URL = (
    "https://raw.githubusercontent.com/FaserF/repo-template/main/shared/ecosystem/capability-bridge.schema.json"
)
CAPABILITY_NAMESPACE = "de.faserf.launcher"
DEFAULT_CAPABILITY_VERSION = "11.0.0"
USING_FASERF_AI_CORE = True


ANDROID_SHORT_ID_MAP: dict[str, str] = {
    "run_routine": "de.faserf.launcher.run_routine",
    "tv_remote": "de.faserf.launcher.tv_remote",
    "private_dns": "de.faserf.launcher.private_dns",
    "media_hub": "de.faserf.launcher.media_hub",
    "smarthome": "de.faserf.launcher.smarthome_control",
}

UNIFIED_CAPABILITY_SPECS: tuple[CapabilitySpec, ...] = (
    CapabilitySpec(
        id="de.faserf.launcher.run_routine",
        title="Run Routine",
        description="Trigger a synced Routine Studio automation or Home Assistant scene playbook.",
        parameters={
            "type": "object",
            "properties": {
                "routine_id": {"type": "string", "description": "Routine identifier from Routine Studio."},
                "dry_run": {"type": "boolean", "default": False, "description": "Preview without dispatching."},
            },
            "required": ["routine_id"],
        },
        ha_domain="script",
        ha_service="turn_on",
        locus_tag="faserf.launcher.routines",
        risk_level="medium",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "web", "cli"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.list_routines",
        title="List Routines",
        description="List available Routine Studio rules synced across TV, Pixel, and Hermes Hub.",
        parameters={
            "type": "object",
            "properties": {
                "domain": {"type": "string", "description": "Optional domain filter (e.g. LAUNCHER, CINEMA)."},
                "enabled_only": {"type": "boolean", "default": True},
            },
        },
        ha_domain="script",
        ha_service="reload",
        locus_tag="faserf.launcher.routines",
        risk_level="low",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "web"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.cinema_search",
        title="Cinema Search",
        description="Search Jellyfin/Emby movies, series, and libraries exposed by the Cinema hub.",
        parameters={
            "type": "object",
            "properties": {
                "query": {"type": "string", "description": "Search query title or keyword."},
                "limit": {"type": "integer", "minimum": 1, "maximum": 50, "default": 15},
            },
            "required": ["query"],
        },
        ha_domain="media_player",
        ha_service="browse_media",
        locus_tag="faserf.launcher.cinema",
        risk_level="low",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "desktop", "web"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.cinema_play",
        title="Cinema Play",
        description="Start or resume a Cinema item on the active libmpv or Cast target.",
        parameters={
            "type": "object",
            "properties": {
                "item_id": {"type": "string", "description": "Jellyfin/Emby item ID."},
                "target_device": {"type": "string", "description": "Optional target TV or device name."},
                "position_ms": {"type": "integer", "minimum": 0},
            },
            "required": ["item_id"],
        },
        ha_domain="media_player",
        ha_service="play_media",
        locus_tag="faserf.launcher.cinema",
        risk_level="low",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "desktop", "web"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.cinema_watch_party",
        title="Cinema Watch Party",
        description="Create, join, or inspect synchronized Cinema Watch-Party rooms.",
        parameters={
            "type": "object",
            "properties": {
                "action": {"type": "string", "enum": ["list", "create", "join"], "default": "list"},
                "room_id": {"type": "string", "description": "Existing Watch-Party room identifier."},
                "item_id": {"type": "string", "description": "Optional media item ID for new rooms."},
            },
        },
        ha_domain="media_player",
        ha_service="join",
        locus_tag="faserf.launcher.cinema",
        risk_level="low",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "desktop", "web"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.video_resolve",
        title="Video Hub Resolve",
        description="Resolve a video stream, SponsorBlock segments, or playback metadata via Video Hub.",
        parameters={
            "type": "object",
            "properties": {
                "video_id": {"type": "string", "description": "Video identifier or URL."},
                "include_sponsorblock": {"type": "boolean", "default": True},
            },
            "required": ["video_id"],
        },
        ha_domain="media_player",
        ha_service="play_media",
        locus_tag="faserf.launcher.video",
        risk_level="low",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "desktop", "web"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.smarthome_control",
        title="Smart Home Control",
        description="Execute Home Assistant scenes, entity toggles, or natural-language smart-home commands.",
        parameters={
            "type": "object",
            "properties": {
                "command": {"type": "string", "description": "Natural-language command or entity action."},
                "entity_id": {"type": "string", "description": "Optional explicit Home Assistant entity_id."},
                "service": {"type": "string", "description": "Optional explicit domain.service call."},
            },
        },
        ha_domain="homeassistant",
        ha_service="turn_on",
        locus_tag="faserf.launcher.smarthome",
        risk_level="medium",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "web", "cli"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.timer_schedule",
        title="Schedule Cross-Device Timer",
        description="Schedule, list, or cancel synchronized timers across Pixel, Google TV, and Hermes Hub.",
        parameters={
            "type": "object",
            "properties": {
                "action": {"type": "string", "enum": ["schedule", "list", "cancel"], "default": "schedule"},
                "duration": {"type": "string", "description": "Duration expression such as 10m or 90s."},
                "label": {"type": "string", "description": "Optional timer label."},
                "timer_id": {"type": "string", "description": "Timer ID when cancelling."},
            },
        },
        ha_domain="timer",
        ha_service="start",
        locus_tag="faserf.launcher.timers",
        risk_level="low",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "web"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.tv_remote",
        title="TV Remote Control",
        description="Send D-Pad, media, or launch commands to a paired Google TV 16 launcher.",
        parameters={
            "type": "object",
            "properties": {
                "key": {
                    "type": "string",
                    "enum": ["up", "down", "left", "right", "enter", "back", "home", "play_pause"],
                },
                "device_id": {"type": "string", "description": "Optional target TV identifier."},
            },
            "required": ["key"],
        },
        ha_domain="remote",
        ha_service="send_command",
        locus_tag="faserf.launcher.tv_remote",
        risk_level="low",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "desktop", "web"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.private_dns",
        title="Private DNS Toggle",
        description="Switch Private DNS / ShieldDNS protection mode on the launcher device.",
        parameters={
            "type": "object",
            "properties": {
                "enabled": {"type": "boolean", "description": "Enable or disable Private DNS."},
                "profile": {"type": "string", "description": "Optional DNS profile identifier."},
            },
            "required": ["enabled"],
        },
        ha_domain="switch",
        ha_service="toggle",
        locus_tag="faserf.launcher.network",
        risk_level="medium",
        requires_confirmation=True,
        platforms=("mcp", "ha", "android"),
    ),
    CapabilitySpec(
        id="de.faserf.launcher.media_hub",
        title="Media Hub Playback",
        description="Control unified Music Hub playback, search, queue, and cast targets.",
        parameters={
            "type": "object",
            "properties": {
                "action": {
                    "type": "string",
                    "enum": ["status", "play", "pause", "toggle", "next", "prev", "search"],
                    "default": "status",
                },
                "query": {"type": "string", "description": "Optional search query or track URI."},
            },
        },
        ha_domain="media_player",
        ha_service="media_play",
        locus_tag="faserf.launcher.media_hub",
        risk_level="low",
        requires_confirmation=False,
        platforms=("mcp", "ha", "android", "desktop", "web"),
    ),
)


def build_capability_manifest(version: str = DEFAULT_CAPABILITY_VERSION) -> dict[str, Any]:
    """Return the canonical ``capability-bridge.schema.json`` manifest dictionary."""
    return {
        "$schema": CAPABILITY_SCHEMA_URL,
        "version": version,
        "namespace": CAPABILITY_NAMESPACE,
        "description": (
            "Unified Cevlon capability bridge for Gemini (@AppFunction on Pixel 10 Pro), "
            "Home Assistant Assist, Google TV 16, and Hermes MCP."
        ),
        "capabilities": [spec.to_dict() for spec in UNIFIED_CAPABILITY_SPECS],
    }


def build_capability_bridge_payload(version: str = DEFAULT_CAPABILITY_VERSION) -> dict[str, Any]:
    """Return the full cross-platform capability projection payload for ``/api/mcp/capabilities``."""
    manifest = build_capability_manifest(version=version)
    validation_errors = validate_capability_manifest(manifest)
    return {
        "schema_version": version,
        "mcp_protocol_version": MCP_PROTOCOL_VERSION,
        "using_faserf_ai_core": USING_FASERF_AI_CORE,
        "validation_errors": validation_errors,
        "android_id_map": dict(ANDROID_SHORT_ID_MAP),
        "manifest": manifest,
        "mcp_tools": [to_mcp_tool(spec) for spec in UNIFIED_CAPABILITY_SPECS],
        "ha_services": [to_ha_service_schema(spec) for spec in UNIFIED_CAPABILITY_SPECS],
        "android_app_functions": [to_android_app_function_spec(spec) for spec in UNIFIED_CAPABILITY_SPECS],
    }


__all__ = [
    "ANDROID_SHORT_ID_MAP",
    "CAPABILITY_NAMESPACE",
    "CAPABILITY_SCHEMA_URL",
    "DEFAULT_CAPABILITY_VERSION",
    "MCP_PROTOCOL_VERSION",
    "UNIFIED_CAPABILITY_SPECS",
    "USING_FASERF_AI_CORE",
    "build_capability_bridge_payload",
    "build_capability_manifest",
    "validate_capability_manifest",
]
