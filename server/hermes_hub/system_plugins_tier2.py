"""Tier 2 Home Assistant style internal system plugin handlers for Cevlon Hub."""

from __future__ import annotations

import time
from typing import Any

from aiohttp import web

TIER2_SLUGS: frozenset[str] = frozenset(
    {
        "profiles",
        "weather",
        "phone-link",
        "oidc-account-sync",
        "tv-studio",
    }
)

_ACTIVE_PROFILE_ID = "default"
_WEATHER_STATE: dict[str, Any] = {
    "location": "Unconfigured",
    "temperature_c": None,
    "condition": "unknown",
    "humidity_pct": None,
    "aqi_european": None,
    "last_refresh": 0.0,
}
_PHONE_LINK_PAIRED: list[dict[str, Any]] = []
_OIDC_ACCOUNTS: list[dict[str, Any]] = []
_TV_STUDIO_LAYOUT: dict[str, Any] = {
    "id": "default",
    "preset": "media",
    "columns": 4,
    "show_hero": True,
    "rows": ["continue", "discover", "music"],
}
_SUPPORTED_TV_PRESETS = frozenset({"minimal", "media", "smart_home", "kids"})


def read_tier2_state(slug: str) -> dict[str, Any] | None:
    if slug == "profiles":
        return {
            "slug": slug,
            "entities": {
                "sensor.cevlon_active_profile": _ACTIVE_PROFILE_ID,
                "binary_sensor.cevlon_kids_mode_active": False,
                "sensor.cevlon_profile_count": 1,
            },
            "active_profile_id": _ACTIVE_PROFILE_ID,
        }
    if slug == "weather":
        return {
            "slug": slug,
            "entities": {
                "weather.cevlon_home": _WEATHER_STATE["condition"],
                "sensor.cevlon_weather_temperature": _WEATHER_STATE["temperature_c"],
                "sensor.cevlon_weather_aqi": _WEATHER_STATE["aqi_european"],
            },
            "weather": dict(_WEATHER_STATE),
        }
    if slug == "phone-link":
        return {
            "slug": slug,
            "entities": {
                "sensor.cevlon_phone_link_devices": len(_PHONE_LINK_PAIRED),
                "binary_sensor.cevlon_phone_link_connected": len(_PHONE_LINK_PAIRED) > 0,
            },
            "paired_devices": list(_PHONE_LINK_PAIRED),
        }
    if slug == "oidc-account-sync":
        expired = [a["provider"] for a in _OIDC_ACCOUNTS if a.get("status") != "active"]
        return {
            "slug": slug,
            "entities": {
                "sensor.cevlon_oidc_linked_accounts": len(_OIDC_ACCOUNTS),
                "sensor.cevlon_oidc_token_health": "ok" if not expired else "expiring",
            },
            "expired_providers": expired,
            "accounts": list(_OIDC_ACCOUNTS),
        }
    if slug == "tv-studio":
        return {
            "slug": slug,
            "entities": {
                "sensor.cevlon_tv_studio_preset": _TV_STUDIO_LAYOUT["preset"],
                "sensor.cevlon_tv_studio_columns": _TV_STUDIO_LAYOUT["columns"],
            },
            "layout": dict(_TV_STUDIO_LAYOUT),
            "supported_presets": sorted(_SUPPORTED_TV_PRESETS),
        }
    return None


def dispatch_tier2_action(slug: str, action: str, body: dict[str, Any]) -> web.Response:
    global _ACTIVE_PROFILE_ID
    if slug == "profiles":
        if action == "profiles.switch":
            pid = str(body.get("profile_id") or "").strip()
            if not pid:
                return web.json_response({"ok": False, "error": "missing profile_id"}, status=400)
            _ACTIVE_PROFILE_ID = pid
            return web.json_response({"ok": True, "active_profile_id": _ACTIVE_PROFILE_ID})
        if action in {"profiles.lock", "profiles.list"}:
            return web.json_response({"ok": True, "action": action, "active_profile_id": _ACTIVE_PROFILE_ID})
        if action == "profiles.verify_pin":
            pin = str(body.get("pin") or "")
            valid_fmt = len(pin) == 4 and pin.isdigit()
            return web.json_response({"ok": valid_fmt, "pin_format_valid": valid_fmt}, status=200 if valid_fmt else 400)
    if slug == "weather":
        if action == "weather.refresh":
            _WEATHER_STATE["last_refresh"] = time.time()
            return web.json_response({"ok": True, "weather": dict(_WEATHER_STATE)})
        if action == "weather.set_location":
            loc = str(body.get("location") or "").strip()
            if not loc:
                return web.json_response({"ok": False, "error": "missing location"}, status=400)
            _WEATHER_STATE["location"] = loc
            _WEATHER_STATE["last_refresh"] = time.time()
            return web.json_response({"ok": True, "weather": dict(_WEATHER_STATE)})
    if slug == "phone-link":
        if action in {"phone_link.ring", "phone_link.clipboard_set", "phone_link.status"}:
            return web.json_response({"ok": True, "action": action, "paired_count": len(_PHONE_LINK_PAIRED)})
        if action == "phone_link.pair":
            device_id = str(body.get("device_id") or "").strip()
            if not device_id:
                return web.json_response({"ok": False, "error": "missing device_id"}, status=400)
            if all(d["device_id"] != device_id for d in _PHONE_LINK_PAIRED):
                _PHONE_LINK_PAIRED.append({"device_id": device_id, "paired_at": time.time()})
            return web.json_response({"ok": True, "paired_devices": list(_PHONE_LINK_PAIRED)})
    if slug == "oidc-account-sync":
        if action == "oidc_sync.sync_all":
            return web.json_response({"ok": True, "linked_count": len(_OIDC_ACCOUNTS), "status": "synced"})
        if action == "oidc_sync.link":
            provider = str(body.get("provider") or "").strip().lower()
            subject = str(body.get("subject") or "").strip()
            if not provider or not subject:
                return web.json_response({"ok": False, "error": "missing provider or subject"}, status=400)
            _OIDC_ACCOUNTS[:] = [a for a in _OIDC_ACCOUNTS if a["provider"] != provider]
            _OIDC_ACCOUNTS.append(
                {"provider": provider, "subject": subject, "status": "active", "synced_at": time.time()}
            )
            return web.json_response({"ok": True, "accounts": list(_OIDC_ACCOUNTS)})
        if action == "oidc_sync.unlink":
            provider = str(body.get("provider") or "").strip().lower()
            before = len(_OIDC_ACCOUNTS)
            _OIDC_ACCOUNTS[:] = [a for a in _OIDC_ACCOUNTS if a["provider"] != provider]
            if len(_OIDC_ACCOUNTS) == before:
                return web.json_response({"ok": False, "error": f"provider not linked: {provider}"}, status=404)
            return web.json_response({"ok": True, "unlinked": provider})
    if slug == "tv-studio":
        if action == "tv_studio.apply_preset":
            preset = str(body.get("preset") or "").strip().lower()
            if preset not in _SUPPORTED_TV_PRESETS:
                return web.json_response({"ok": False, "error": "invalid preset"}, status=400)
            _TV_STUDIO_LAYOUT["preset"] = preset
            return web.json_response({"ok": True, "layout": dict(_TV_STUDIO_LAYOUT)})
        if action == "tv_studio.update_layout":
            cols = body.get("columns")
            if cols is not None:
                try:
                    c_int = int(cols)
                except TypeError, ValueError:
                    return web.json_response({"ok": False, "error": "invalid columns"}, status=400)
                if not 2 <= c_int <= 8:
                    return web.json_response({"ok": False, "error": "columns must be between 2 and 8"}, status=400)
                _TV_STUDIO_LAYOUT["columns"] = c_int
            if "show_hero" in body:
                _TV_STUDIO_LAYOUT["show_hero"] = bool(body["show_hero"])
            return web.json_response({"ok": True, "layout": dict(_TV_STUDIO_LAYOUT)})
        if action == "tv_studio.reset":
            _TV_STUDIO_LAYOUT.update(
                {"preset": "media", "columns": 4, "show_hero": True, "rows": ["continue", "discover", "music"]}
            )
            return web.json_response({"ok": True, "layout": dict(_TV_STUDIO_LAYOUT)})
    return web.json_response({"ok": False, "error": f"unknown action '{action}' for '{slug}'"}, status=404)
