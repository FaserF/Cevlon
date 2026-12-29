# SPDX-License-Identifier: GPL-3.0-only
"""Tier 2 Home Assistant style internal system plugin handlers with atomic JSON persistence."""

from __future__ import annotations

import logging
import os
import time
from copy import deepcopy
from pathlib import Path
from typing import Any

from aiohttp import web

from server.common.atomic_json import atomic_write_json, read_json_safe

from .system_plugins_services import (
    get_live_companion_ws_ids,
    hash_profile_pin,
    verify_profile_pin_digest,
)

log = logging.getLogger("hub.system_plugins_store")

TIER2_SLUGS: frozenset[str] = frozenset(
    {
        "profiles",
        "weather",
        "phone-link",
        "oidc-account-sync",
        "tv-studio",
    }
)

_SUPPORTED_TV_PRESETS = frozenset({"minimal", "media", "smart_home", "kids"})
_FALLBACK_STORE: dict[str, Any] = {}


def _state_path() -> Path:
    return Path(os.environ.get("DATA_DIR", "/data")) / "system_plugins_state.json"


def _default_weather() -> dict[str, Any]:
    return {
        "location": "Unconfigured",
        "temperature_c": None,
        "condition": "unknown",
        "humidity_pct": None,
        "aqi_european": None,
        "last_refresh": 0.0,
    }


def _default_tv_layout() -> dict[str, Any]:
    return {
        "id": "default",
        "preset": "media",
        "columns": 4,
        "show_hero": True,
        "rows": ["continue", "discover", "music"],
    }


def load_system_plugin_store() -> dict[str, Any]:
    """Load the persisted system plugins state dictionary from DATA_DIR."""
    path = _state_path()
    key = str(path)
    raw = read_json_safe(path, default=None)
    if isinstance(raw, dict):
        return raw
    cached = _FALLBACK_STORE.get(key)
    if isinstance(cached, dict):
        return deepcopy(cached)
    return {}


def save_system_plugin_store(store: dict[str, Any]) -> None:
    """Persist the system plugins state dictionary atomically with logged fallback."""
    path = _state_path()
    key = str(path)
    try:
        atomic_write_json(path, store)
        _FALLBACK_STORE.pop(key, None)
    except OSError as exc:
        log.warning("Failed persisting system plugin state to %s: %s", path, exc)
        _FALLBACK_STORE[key] = deepcopy(store)


def _get_tier2_defaults(store: dict[str, Any]) -> dict[str, Any]:
    profile_id = str(store.get("active_profile_id") or "default")
    weather = dict(_default_weather())
    if isinstance(store.get("weather"), dict):
        weather.update(store["weather"])
    phone_link = [d for d in (store.get("phone_link_paired") or []) if isinstance(d, dict)]
    oidc_accounts = [a for a in (store.get("oidc_accounts") or []) if isinstance(a, dict)]
    tv_layout = dict(_default_tv_layout())
    if isinstance(store.get("tv_studio_layout"), dict):
        tv_layout.update(store["tv_studio_layout"])
    return {
        "active_profile_id": profile_id,
        "weather": weather,
        "phone_link_paired": phone_link,
        "oidc_accounts": oidc_accounts,
        "tv_studio_layout": tv_layout,
    }


def read_tier2_state(slug: str) -> dict[str, Any] | None:
    state = _get_tier2_defaults(load_system_plugin_store())
    if slug == "profiles":
        pid = state["active_profile_id"]
        return {
            "slug": slug,
            "entities": {
                "sensor.cevlon_active_profile": pid,
                "binary_sensor.cevlon_kids_mode_active": pid == "kids",
                "sensor.cevlon_profile_count": 1,
            },
            "active_profile_id": pid,
        }
    if slug == "weather":
        weather = state["weather"]
        return {
            "slug": slug,
            "entities": {
                "weather.cevlon_home": weather["condition"],
                "sensor.cevlon_weather_temperature": weather["temperature_c"],
                "sensor.cevlon_weather_aqi": weather["aqi_european"],
            },
            "weather": weather,
        }
    if slug == "phone-link":
        paired = state["phone_link_paired"]
        live_ids = get_live_companion_ws_ids()
        return {
            "slug": slug,
            "entities": {
                "sensor.cevlon_phone_link_devices": len(paired),
                "binary_sensor.cevlon_phone_link_connected": len(live_ids) > 0,
            },
            "status": "online" if live_ids else "offline",
            "connected_peers": live_ids,
            "paired_devices": paired,
        }
    if slug == "oidc-account-sync":
        accounts = state["oidc_accounts"]
        expired = [a["provider"] for a in accounts if a.get("status") != "active"]
        return {
            "slug": slug,
            "entities": {
                "sensor.cevlon_oidc_linked_accounts": len(accounts),
                "sensor.cevlon_oidc_token_health": "ok" if not expired else "expiring",
            },
            "expired_providers": expired,
            "accounts": accounts,
        }
    if slug == "tv-studio":
        layout = state["tv_studio_layout"]
        return {
            "slug": slug,
            "entities": {
                "sensor.cevlon_tv_studio_preset": layout["preset"],
                "sensor.cevlon_tv_studio_columns": layout["columns"],
            },
            "layout": layout,
            "supported_presets": sorted(_SUPPORTED_TV_PRESETS),
        }
    return None


def dispatch_tier2_action(slug: str, action: str, body: dict[str, Any]) -> web.Response:
    store = load_system_plugin_store()
    state = _get_tier2_defaults(store)

    if slug == "profiles":
        if action == "profiles.switch":
            pid = str(body.get("profile_id") or "").strip()
            if not pid:
                return web.json_response({"ok": False, "error": "missing profile_id"}, status=400)
            store["active_profile_id"] = pid
            save_system_plugin_store(store)
            return web.json_response({"ok": True, "active_profile_id": pid})
        if action in {"profiles.lock", "profiles.list"}:
            return web.json_response({"ok": True, "action": action, "active_profile_id": state["active_profile_id"]})
        if action == "profiles.set_pin":
            pid = str(body.get("profile_id") or state["active_profile_id"] or "default").strip()
            pin = str(body.get("pin") or "")
            if not (pin.isdigit() and 4 <= len(pin) <= 8):
                return web.json_response({"ok": False, "error": "invalid_pin_format"}, status=400)
            pin_map = dict(store.get("profile_pin_hashes") or {})
            pin_map[pid] = hash_profile_pin(pin)
            store["profile_pin_hashes"] = pin_map
            save_system_plugin_store(store)
            return web.json_response({"ok": True, "profile_id": pid, "pin_configured": True})
        if action == "profiles.verify_pin":
            pid = str(body.get("profile_id") or state["active_profile_id"] or "default").strip()
            pin = str(body.get("pin") or "")
            pin_map = store.get("profile_pin_hashes") if isinstance(store.get("profile_pin_hashes"), dict) else {}
            stored_hash = str(pin_map.get(pid) or store.get("profile_pin_hash") or "").strip()
            if not stored_hash:
                return web.json_response(
                    {"ok": False, "verified": False, "error": "pin_not_configured"},
                    status=400,
                )
            if not (pin.isdigit() and 4 <= len(pin) <= 8):
                return web.json_response(
                    {"ok": False, "verified": False, "error": "invalid_pin_format"},
                    status=400,
                )
            if verify_profile_pin_digest(pin, stored_hash):
                return web.json_response({"ok": True, "verified": True, "profile_id": pid})
            return web.json_response({"ok": False, "verified": False, "error": "invalid_pin"}, status=403)

    if slug == "weather":
        weather = state["weather"]
        if action == "weather.refresh":
            return web.json_response({"ok": False, "status": "unconfigured", "weather": weather})
        if action == "weather.set_location":
            loc = str(body.get("location") or "").strip()
            if not loc:
                return web.json_response({"ok": False, "error": "missing location"}, status=400)
            weather["location"] = loc
            if body.get("latitude", body.get("lat")) not in (None, ""):
                try:
                    weather["latitude"] = float(body.get("latitude", body.get("lat")))
                except (TypeError, ValueError):
                    return web.json_response({"ok": False, "error": "invalid latitude"}, status=400)
            if body.get("longitude", body.get("lon")) not in (None, ""):
                try:
                    weather["longitude"] = float(body.get("longitude", body.get("lon")))
                except (TypeError, ValueError):
                    return web.json_response({"ok": False, "error": "invalid longitude"}, status=400)
            weather["last_refresh"] = time.time()
            store["weather"] = weather
            save_system_plugin_store(store)
            return web.json_response({"ok": True, "weather": weather})

    if slug == "phone-link":
        paired = state["phone_link_paired"]
        live_ids = get_live_companion_ws_ids()
        if action == "phone_link.status":
            return web.json_response(
                {
                    "ok": True,
                    "action": action,
                    "status": "online" if live_ids else "offline",
                    "paired_count": len(paired),
                    "connected_count": len(live_ids),
                    "connected_peers": live_ids,
                }
            )
        if action in {"phone_link.ring", "phone_link.clipboard_set"}:
            return web.json_response(
                {
                    "ok": False,
                    "action": action,
                    "status": "offline",
                    "dispatched": 0,
                    "paired_count": len(paired),
                    "connected_count": len(live_ids),
                    "error": "no_connected_peers",
                }
            )
        if action == "phone_link.pair":
            device_id = str(body.get("device_id") or "").strip()
            if not device_id:
                return web.json_response({"ok": False, "error": "missing device_id"}, status=400)
            if all(d.get("device_id") != device_id for d in paired):
                paired.append({"device_id": device_id, "paired_at": time.time()})
                store["phone_link_paired"] = paired
                save_system_plugin_store(store)
            return web.json_response({"ok": True, "paired_devices": paired})

    if slug == "oidc-account-sync":
        accounts = state["oidc_accounts"]
        if action == "oidc_sync.sync_all":
            return web.json_response({"ok": True, "linked_count": len(accounts), "status": "synced"})
        if action == "oidc_sync.link":
            provider = str(body.get("provider") or "").strip().lower()
            subject = str(body.get("subject") or "").strip()
            if not provider or not subject:
                return web.json_response({"ok": False, "error": "missing provider or subject"}, status=400)
            accounts = [a for a in accounts if a.get("provider") != provider]
            accounts.append({"provider": provider, "subject": subject, "status": "active", "synced_at": time.time()})
            store["oidc_accounts"] = accounts
            save_system_plugin_store(store)
            return web.json_response({"ok": True, "accounts": accounts})
        if action == "oidc_sync.unlink":
            provider = str(body.get("provider") or "").strip().lower()
            remaining = [a for a in accounts if a.get("provider") != provider]
            if len(remaining) == len(accounts):
                return web.json_response({"ok": False, "error": f"provider not linked: {provider}"}, status=404)
            store["oidc_accounts"] = remaining
            save_system_plugin_store(store)
            return web.json_response({"ok": True, "unlinked": provider})

    if slug == "tv-studio":
        layout = state["tv_studio_layout"]
        if action == "tv_studio.apply_preset":
            preset = str(body.get("preset") or "").strip().lower()
            if preset not in _SUPPORTED_TV_PRESETS:
                return web.json_response({"ok": False, "error": "invalid preset"}, status=400)
            layout["preset"] = preset
            store["tv_studio_layout"] = layout
            save_system_plugin_store(store)
            return web.json_response({"ok": True, "layout": layout})
        if action == "tv_studio.update_layout":
            cols = body.get("columns")
            if cols is not None:
                try:
                    c_int = int(cols)
                except TypeError, ValueError:
                    return web.json_response({"ok": False, "error": "invalid columns"}, status=400)
                if not 2 <= c_int <= 8:
                    return web.json_response({"ok": False, "error": "columns must be between 2 and 8"}, status=400)
                layout["columns"] = c_int
            if "show_hero" in body:
                layout["show_hero"] = bool(body["show_hero"])
            store["tv_studio_layout"] = layout
            save_system_plugin_store(store)
            return web.json_response({"ok": True, "layout": layout})
        if action == "tv_studio.reset":
            layout = _default_tv_layout()
            store["tv_studio_layout"] = layout
            save_system_plugin_store(store)
            return web.json_response({"ok": True, "layout": layout})

    return web.json_response({"ok": False, "error": f"unknown action '{action}' for '{slug}'"}, status=404)
