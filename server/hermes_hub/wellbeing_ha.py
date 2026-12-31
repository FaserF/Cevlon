# SPDX-License-Identifier: GPL-3.0-only
"""TTL-cached Home Assistant context reader & debounced wellbeing hook runner."""

from __future__ import annotations

import contextlib
import logging
import os
import time
from datetime import datetime
from typing import Any

import aiohttp

from .config import HA_INTERNAL_URL

log = logging.getLogger("hub.wellbeing.ha")

CACHE_TTL_SEC = 60.0
HOOK_COOLDOWN_SEC = 600.0

_HA_CTX_CACHE: dict[str, tuple[float, dict[str, Any]]] = {}
_HOOK_LAST_FIRED: dict[str, float] = {}


def reset_ha_cache() -> None:
    _HA_CTX_CACHE.clear()
    _HOOK_LAST_FIRED.clear()


def _ha_token() -> str:
    return (os.getenv("HASS_TOKEN") or os.getenv("HA_TOKEN") or os.getenv("HOME_ASSISTANT_TOKEN") or "").strip()


def _iso_to_local_min(raw: str | None) -> int | None:
    if not raw:
        return None
    try:
        dt = datetime.fromisoformat(str(raw).replace("Z", "+00:00")).astimezone()
        return dt.hour * 60 + dt.minute
    except (ValueError, TypeError):
        return None


def default_ha_context() -> dict[str, Any]:
    hour = datetime.now().hour
    return {
        "is_dark_outside": hour >= 18 or hour < 7,
        "sunset_min": None,
        "sunrise_min": None,
        "presence_home": True,
        "cinema_mode": False,
        "in_meeting": False,
        "suggest_ventilation": False,
        "ha_connected": False,
    }


async def fetch_ha_context(config: dict[str, Any], *, force: bool = False) -> dict[str, Any]:
    """Fetch sun.sun + configured presence/cinema/meeting/CO2/humidity states with 60s TTL cache."""
    entities = config.get("ha_entities") or {}
    cache_key = "|".join(str(entities.get(k) or "") for k in ("sun", "presence", "cinema", "meeting", "co2", "humidity"))
    now = time.time()
    cached = _HA_CTX_CACHE.get(cache_key)
    if not force and cached and (now - cached[0]) < CACHE_TTL_SEC:
        return dict(cached[1])

    ctx = default_ha_context()
    token = _ha_token()
    if not token or not HA_INTERNAL_URL:
        return ctx

    headers = {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}
    sun_id = str(entities.get("sun") or "sun.sun").strip()
    targets = {
        "sun": sun_id,
        "presence": str(entities.get("presence") or "").strip(),
        "cinema": str(entities.get("cinema") or "").strip(),
        "meeting": str(entities.get("meeting") or "").strip(),
        "co2": str(entities.get("co2") or "").strip(),
        "humidity": str(entities.get("humidity") or "").strip(),
    }
    try:
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=2.5)) as session:
            for key, ent_id in targets.items():
                if not ent_id:
                    continue
                async with session.get(f"{HA_INTERNAL_URL}/api/states/{ent_id}", headers=headers) as resp:
                    if resp.status != 200:
                        continue
                    data = await resp.json()
                    ctx["ha_connected"] = True
                    st = str(data.get("state") or "").lower()
                    attrs = data.get("attributes") or {}
                    if key == "sun":
                        ctx["is_dark_outside"] = st == "below_horizon"
                        ctx["sunset_min"] = _iso_to_local_min(attrs.get("next_setting"))
                        ctx["sunrise_min"] = _iso_to_local_min(attrs.get("next_rising"))
                    elif key == "presence":
                        ctx["presence_home"] = st in ("home", "on", "true")
                    elif key == "cinema":
                        ctx["cinema_mode"] = st in ("on", "playing", "true", "cinema")
                    elif key == "meeting":
                        ctx["in_meeting"] = st in ("on", "busy", "in_meeting", "true")
                    elif key == "co2":
                        with contextlib.suppress(ValueError):
                            if float(st) > 1000.0:
                                ctx["suggest_ventilation"] = True
                    elif key == "humidity":
                        with contextlib.suppress(ValueError):
                            if float(st) > 62.0:
                                ctx["suggest_ventilation"] = True
    except (aiohttp.ClientError, OSError, TimeoutError) as exc:
        log.debug("HA wellbeing context fetch skipped: %s", exc)

    _HA_CTX_CACHE[cache_key] = (now, dict(ctx))
    return ctx


_TTS_LABELS: dict[str, str] = {
    "stand_up": "Time to stand up and stretch briefly.",
    "eye_care_20_20_20": "Time for a 20-20-20 eye break. Look into the distance for 20 seconds.",
    "hydration_stretch": "Time for a glass of water and a quick shoulder stretch.",
    "shorts_limit": "You have reached your Shorts limit. Time for a mindful break.",
}


async def trigger_ha_hooks_debounced(config: dict[str, Any], reminder_type: str, tier: str) -> list[str]:
    """Debounced optional HA light/desk/TTS hook triggers (min 10m cooldown per reminder+tier)."""
    hooks = config.get("ha_hooks") or {}
    token = _ha_token()
    if not hooks.get("enabled") or not token or not HA_INTERNAL_URL:
        return []
    key = f"{reminder_type}:{tier}"
    now = time.time()
    if (now - _HOOK_LAST_FIRED.get(key, 0.0)) < HOOK_COOLDOWN_SEC:
        return []

    calls: list[tuple[str, str, dict[str, Any]]] = []
    if hooks.get("light_entity") and tier in ("nagging", "critical_overlay"):
        calls.append(("light", "turn_on", {"entity_id": hooks["light_entity"], "flash": "short"}))
    if hooks.get("desk_entity") and reminder_type == "stand_up" and tier in ("standard", "nagging", "critical_overlay"):
        calls.append(("cover", "open_cover", {"entity_id": hooks["desk_entity"]}))
    if hooks.get("tts_entity") and tier == "critical_overlay":
        tts_msg = _TTS_LABELS.get(reminder_type, f"Time for a wellbeing break: {reminder_type.replace('_', ' ')}.")
        calls.append(("tts", "speak", {"entity_id": hooks["tts_entity"], "message": tts_msg}))
    if not calls:
        return []

    triggered: list[str] = []
    headers = {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}
    try:
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=3.0)) as session:
            for domain, svc, payload in calls:
                async with session.post(f"{HA_INTERNAL_URL}/api/services/{domain}/{svc}", headers=headers, json=payload) as resp:
                    if 200 <= resp.status < 300:
                        triggered.append(f"{domain}.{svc}")
        if triggered:
            _HOOK_LAST_FIRED[key] = now
    except (aiohttp.ClientError, OSError, TimeoutError) as exc:
        log.debug("HA wellbeing hook skipped: %s", exc)
    return triggered
