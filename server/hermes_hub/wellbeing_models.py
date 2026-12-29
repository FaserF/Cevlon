# SPDX-License-Identifier: GPL-3.0-only
"""Wellbeing & Eye Care v2 models, presets, v1->v2 calm migration, overrides, and 30d analytics."""

from __future__ import annotations

import copy
import json
import logging
import os
import time
from datetime import datetime, timedelta
from typing import Any

from .config import DATA_DIR

log = logging.getLogger("hub.wellbeing.models")

WELLBEING_HISTORY_FILE = os.path.join(DATA_DIR, "wellbeing_history.json")
REMINDER_TYPES = ("stand_up", "eye_care_20_20_20", "hydration_stretch", "shorts_limit")
ESCALATION_TIERS = ("ambient", "standard", "nagging", "critical_overlay")
PLATFORMS = ("tv", "phone", "windows", "pwa", "desktop", "web")
DEVICE_CLASSES = ("phone", "tv", "desktop", "web")
VALID_SNOOZE_MINUTES = (5, 10, 15, 30)
MAX_HISTORY_DAYS = 30

PRESETS_V2: dict[str, dict[str, Any]] = {
    "off": {
        "enabled": False,
        "circadian_enabled": False,
        "thresholds_min": {"stand_up": 60, "eye_care_20_20_20": 30, "hydration_stretch": 90, "shorts_limit": 45},
        "reminders_enabled": {"stand_up": False, "eye_care_20_20_20": False, "hydration_stretch": False, "shorts_limit": False},
        "snooze_min": 15,
        "daily_cap": 4,
        "max_tier": "standard",
        "escalate_opt_in": False,
        "evening_kelvin": 3800,
        "night_kelvin": 3000,
        "night_dim_pct": 12,
        "escalation_step_min": 15,
    },
    "relaxed": {
        "enabled": True,
        "circadian_enabled": True,
        "thresholds_min": {"stand_up": 60, "eye_care_20_20_20": 30, "hydration_stretch": 90, "shorts_limit": 45},
        "reminders_enabled": {"stand_up": True, "eye_care_20_20_20": True, "hydration_stretch": True, "shorts_limit": True},
        "snooze_min": 15,
        "daily_cap": 4,
        "max_tier": "standard",
        "escalate_opt_in": False,
        "evening_kelvin": 3800,
        "night_kelvin": 3000,
        "night_dim_pct": 12,
        "escalation_step_min": 15,
    },
    "balanced": {
        "enabled": True,
        "circadian_enabled": True,
        "thresholds_min": {"stand_up": 45, "eye_care_20_20_20": 20, "hydration_stretch": 60, "shorts_limit": 30},
        "reminders_enabled": {"stand_up": True, "eye_care_20_20_20": True, "hydration_stretch": True, "shorts_limit": True},
        "snooze_min": 10,
        "daily_cap": 6,
        "max_tier": "standard",
        "escalate_opt_in": False,
        "evening_kelvin": 3600,
        "night_kelvin": 2800,
        "night_dim_pct": 16,
        "escalation_step_min": 10,
    },
    "strict": {
        "enabled": True,
        "circadian_enabled": True,
        "thresholds_min": {"stand_up": 30, "eye_care_20_20_20": 20, "hydration_stretch": 45, "shorts_limit": 20},
        "reminders_enabled": {"stand_up": True, "eye_care_20_20_20": True, "hydration_stretch": True, "shorts_limit": True},
        "snooze_min": 5,
        "daily_cap": 10,
        "max_tier": "nagging",
        "escalate_opt_in": True,
        "evening_kelvin": 3400,
        "night_kelvin": 2600,
        "night_dim_pct": 22,
        "escalation_step_min": 5,
    },
}


def normalize_device_class(raw: str | None) -> str:
    val = str(raw or "phone").strip().lower()
    if val in ("windows", "linux", "desktop", "macos"):
        return "desktop"
    if val in ("pwa", "web", "browser"):
        return "web"
    if val in ("tv", "android_tv", "google_tv"):
        return "tv"
    return "phone"


def today_key(now: float | None = None) -> str:
    ts = time.time() if now is None else float(now)
    return datetime.fromtimestamp(ts).strftime("%Y-%m-%d")


def default_config_v2() -> dict[str, Any]:
    p = PRESETS_V2["off"]
    return {
        "schema_version": 2,
        "preset": "off",
        "enabled": False,
        "tv_edge_dot_enabled": False,
        "max_tier": p["max_tier"],
        "escalation_step_min": p["escalation_step_min"],
        "thresholds_min": dict(p["thresholds_min"]),
        "suppress_in_cinema": True,
        "suppress_in_meeting": True,
        "suppress_when_away": True,
        "suppress_when_dnd": True,
        "suppress_in_fullscreen": True,
        "circadian": {
            "enabled": False,
            "profile": "circadian_3stage",
            "schedule_mode": "ha_sun",
            "day_start_min": 420,
            "evening_start_min": 1110,
            "night_start_min": 1290,
            "wind_down_start_min": 1410,
            "morning_end_min": 390,
            "evening_kelvin": 3800,
            "night_kelvin": 3000,
            "wind_down_kelvin": 2400,
            "night_dim_pct": 12,
            "wind_down_dim_pct": 25,
            "transition_minutes": 20,
            "wind_down_grayscale": False,
            "reading_comfort": False,
            "pause_during_hdr": True,
            "cinema_pause_until_ms": 0,
        },
        "reminders": {
            rtype: {
                "enabled": False,
                "interval_min": int(p["thresholds_min"][rtype]),
                "snooze_min": 15,
                "daily_cap": 4,
                "max_tier": "standard",
                "escalate_opt_in": False,
            }
            for rtype in REMINDER_TYPES
        },
        "suppression": {
            "cinema": True,
            "meeting": True,
            "away": True,
            "dnd": True,
            "fullscreen_game": True,
        },
        "device_overrides": {},
        "shorts_policy": {
            "daily_limit_enabled": False,
            "daily_max_minutes": 30,
            "daily_max_items": 40,
            "session_limit_enabled": False,
            "session_max_minutes": 15,
            "quiet_windows_enabled": False,
            "dopamine_dimming_enabled": False,
        },
        "ha_entities": {
            "sun": "sun.sun",
            "presence": "",
            "cinema": "",
            "meeting": "",
            "co2": "",
            "humidity": "",
            "bias_light": "",
            "room_lights": "",
        },
        "ha_hooks": {
            "enabled": False,
            "light_entity": "",
            "desk_entity": "",
            "tts_entity": "",
            "bias_light_enabled": False,
            "bias_brightness_pct": 15,
            "bias_kelvin": 2700,
        },
    }


def apply_preset_to_config(cfg: dict[str, Any], preset_name: str) -> dict[str, Any]:
    name = "relaxed" if preset_name == "calm_defaults" else preset_name.strip().lower()
    if name not in PRESETS_V2:
        return cfg
    p = PRESETS_V2[name]
    cfg["preset"] = name
    cfg["enabled"] = bool(p["enabled"])
    cfg["max_tier"] = p["max_tier"]
    cfg["escalation_step_min"] = p["escalation_step_min"]
    cfg["thresholds_min"] = dict(p["thresholds_min"])
    cfg.setdefault("circadian", {})
    cfg["circadian"]["enabled"] = bool(p["circadian_enabled"])
    cfg["circadian"]["evening_kelvin"] = int(p["evening_kelvin"])
    cfg["circadian"]["night_kelvin"] = int(p["night_kelvin"])
    cfg["circadian"]["night_dim_pct"] = int(p["night_dim_pct"])
    cfg.setdefault("reminders", {})
    for rtype in REMINDER_TYPES:
        r = cfg["reminders"].setdefault(rtype, {})
        r["enabled"] = bool(p["reminders_enabled"][rtype])
        r["interval_min"] = int(p["thresholds_min"][rtype])
        r["snooze_min"] = int(p["snooze_min"])
        r["daily_cap"] = int(p["daily_cap"])
        r["max_tier"] = p["max_tier"]
        r["escalate_opt_in"] = bool(p["escalate_opt_in"])
    if name == "off":
        cfg["shorts_policy"]["daily_limit_enabled"] = False
    elif name in ("balanced", "strict"):
        cfg["shorts_policy"]["daily_limit_enabled"] = True
        cfg["shorts_policy"]["daily_max_minutes"] = int(p["thresholds_min"]["shorts_limit"])
    return cfg


def default_user_state() -> dict[str, Any]:
    return {
        "config": default_config_v2(),
        "day_key": today_key(),
        "screen_minutes_by_device": {},
        "shorts_minutes": 0.0,
        "ack_baseline_minutes": dict.fromkeys(REMINDER_TYPES, 0.0),
        "daily_prompt_counts": dict.fromkeys(REMINDER_TYPES, 0),
        "last_ack_at": dict.fromkeys(REMINDER_TYPES, 0.0),
        "snoozed_until": dict.fromkeys(REMINDER_TYPES, 0.0),
        "suppression_context": {
            "presence_home": True,
            "cinema_mode": False,
            "in_meeting": False,
            "fullscreen_game": False,
        },
        "updated_at": time.time(),
    }


def _clamp_int(val: Any, lo: int, hi: int, fallback: int) -> int:
    try:
        return max(lo, min(hi, int(round(float(val)))))
    except (ValueError, TypeError):
        return fallback


def migrate_user_record(raw: dict[str, Any]) -> dict[str, Any]:
    """Migrate legacy v1 state to v2, preserving thresholds and clamping nagging defaults to calm."""
    base = default_user_state()
    if not isinstance(raw, dict):
        return base
    old_cfg = raw.get("config") if isinstance(raw.get("config"), dict) else {}
    is_v2 = int(old_cfg.get("schema_version") or 1) >= 2
    cfg = copy.deepcopy(base["config"])

    for k in ("preset", "enabled", "tv_edge_dot_enabled", "escalation_step_min", "suppress_in_cinema", "suppress_in_meeting", "suppress_when_away", "suppress_when_dnd", "suppress_in_fullscreen"):
        if k in old_cfg:
            cfg[k] = old_cfg[k]
    if is_v2:
        cfg["max_tier"] = old_cfg.get("max_tier") if old_cfg.get("max_tier") in ESCALATION_TIERS else "standard"
        for section in ("circadian", "suppression", "shorts_policy", "ha_entities", "ha_hooks"):
            if isinstance(old_cfg.get(section), dict):
                cfg[section].update(old_cfg[section])
        if isinstance(old_cfg.get("device_overrides"), dict):
            cfg["device_overrides"] = copy.deepcopy(old_cfg["device_overrides"])
        if isinstance(old_cfg.get("reminders"), dict):
            for rtype in REMINDER_TYPES:
                if isinstance(old_cfg["reminders"].get(rtype), dict):
                    cfg["reminders"][rtype].update(old_cfg["reminders"][rtype])
    else:
        # Clamp legacy v1 auto-default nagging down to calm standard unless explicitly strict.
        was_strict = str(old_cfg.get("preset") or "").lower() == "strict"
        cfg["max_tier"] = "nagging" if was_strict else "standard"
        if old_cfg.get("preset") == "gentle":
            cfg["preset"] = "relaxed"
        old_thresh = old_cfg.get("thresholds_min") if isinstance(old_cfg.get("thresholds_min"), dict) else {}
        for rtype in REMINDER_TYPES:
            if rtype in old_thresh:
                mins = _clamp_int(old_thresh[rtype], 1, 480, cfg["thresholds_min"][rtype])
                cfg["thresholds_min"][rtype] = mins
                cfg["reminders"][rtype]["interval_min"] = mins
            cfg["reminders"][rtype]["enabled"] = bool(old_cfg.get("enabled", False))
            cfg["reminders"][rtype]["max_tier"] = cfg["max_tier"]
            cfg["reminders"][rtype]["escalate_opt_in"] = was_strict
        if isinstance(old_cfg.get("ha_entities"), dict):
            cfg["ha_entities"].update(old_cfg["ha_entities"])
        if isinstance(old_cfg.get("ha_hooks"), dict):
            cfg["ha_hooks"].update(old_cfg["ha_hooks"])
        cfg["suppression"]["cinema"] = bool(old_cfg.get("suppress_in_cinema", True))
        cfg["suppression"]["meeting"] = bool(old_cfg.get("suppress_in_meeting", True))
        cfg["suppression"]["away"] = bool(old_cfg.get("suppress_when_away", True))
        cfg["suppression"]["dnd"] = bool(old_cfg.get("suppress_when_dnd", True))
    cfg["schema_version"] = 2
    for rtype in REMINDER_TYPES:
        cfg["thresholds_min"][rtype] = int(cfg["reminders"][rtype].get("interval_min") or cfg["thresholds_min"][rtype])

    base["config"] = cfg
    base["day_key"] = str(raw.get("day_key") or today_key())
    base["screen_minutes_by_device"] = raw.get("screen_minutes_by_device") if isinstance(raw.get("screen_minutes_by_device"), dict) else {}
    base["shorts_minutes"] = float(raw.get("shorts_minutes") or 0.0)
    for map_key in ("ack_baseline_minutes", "daily_prompt_counts", "last_ack_at", "snoozed_until"):
        if isinstance(raw.get(map_key), dict):
            base[map_key].update(raw[map_key])
    if isinstance(raw.get("suppression_context"), dict):
        base["suppression_context"].update(raw["suppression_context"])
    base["updated_at"] = float(raw.get("updated_at") or time.time())
    return base


def deep_merge_override(base: dict[str, Any], override: dict[str, Any]) -> dict[str, Any]:
    out = copy.deepcopy(base)
    for k, v in override.items():
        if isinstance(v, dict) and isinstance(out.get(k), dict):
            out[k] = deep_merge_override(out[k], v)
        else:
            out[k] = copy.deepcopy(v)
    return out


def resolve_effective_config(cfg: dict[str, Any], platform: str | None) -> dict[str, Any]:
    if not platform:
        return copy.deepcopy(cfg)
    dclass = normalize_device_class(platform)
    overrides = (cfg.get("device_overrides") or {}).get(dclass)
    if not isinstance(overrides, dict) or not overrides:
        return copy.deepcopy(cfg)
    merged = deep_merge_override(cfg, overrides)
    for rtype in REMINDER_TYPES:
        merged["thresholds_min"][rtype] = int(merged["reminders"][rtype].get("interval_min") or merged["thresholds_min"][rtype])
    return merged


def rollover_day_if_needed(rec: dict[str, Any], now: float | None = None) -> bool:
    dk = today_key(now)
    if rec.get("day_key") == dk:
        return False
    rec["day_key"] = dk
    rec["screen_minutes_by_device"] = {}
    rec["shorts_minutes"] = 0.0
    rec["ack_baseline_minutes"] = dict.fromkeys(REMINDER_TYPES, 0.0)
    rec["daily_prompt_counts"] = dict.fromkeys(REMINDER_TYPES, 0)
    return True


def _load_history() -> dict[str, dict[str, dict[str, Any]]]:
    if not os.path.isfile(WELLBEING_HISTORY_FILE):
        return {}
    try:
        with open(WELLBEING_HISTORY_FILE, encoding="utf-8") as fh:
            raw = json.load(fh)
        return raw if isinstance(raw, dict) else {}
    except (OSError, ValueError) as exc:
        log.debug("Failed reading wellbeing history: %s", exc)
        return {}


def _save_history(data: dict[str, dict[str, dict[str, Any]]]) -> None:
    try:
        os.makedirs(os.path.dirname(WELLBEING_HISTORY_FILE), exist_ok=True)
        tmp = f"{WELLBEING_HISTORY_FILE}.tmp"
        with open(tmp, "w", encoding="utf-8") as fh:
            json.dump(data, fh, indent=2, ensure_ascii=False)
        os.replace(tmp, WELLBEING_HISTORY_FILE)
    except OSError as exc:
        log.debug("Failed saving wellbeing history: %s", exc)


def _empty_day(dk: str) -> dict[str, Any]:
    return {
        "date": dk,
        "total_minutes": 0.0,
        "shorts_minutes": 0.0,
        "by_platform": dict.fromkeys(DEVICE_CLASSES, 0.0),
        "breaks_acked": 0,
        "breaks_snoozed": 0,
        "hourly_minutes": [0.0] * 24,
    }


def _prune_user_history(user_days: dict[str, dict[str, Any]], now: float | None = None) -> dict[str, dict[str, Any]]:
    cutoff = (datetime.fromtimestamp(time.time() if now is None else now) - timedelta(days=MAX_HISTORY_DAYS - 1)).strftime("%Y-%m-%d")
    return {d: v for d, v in user_days.items() if d >= cutoff}


def record_history_delta(user_id: str, platform: str, active_delta: float, shorts_delta: float, *, now: float | None = None) -> None:
    if active_delta <= 0 and shorts_delta <= 0:
        return
    ts = time.time() if now is None else float(now)
    dk = today_key(ts)
    hour = datetime.fromtimestamp(ts).hour
    dclass = normalize_device_class(platform)
    data = _load_history()
    user_days = _prune_user_history(data.get(user_id) or {}, now=ts)
    day = user_days.get(dk) or _empty_day(dk)
    day["total_minutes"] = round(float(day.get("total_minutes") or 0.0) + max(0.0, active_delta), 2)
    day["shorts_minutes"] = round(float(day.get("shorts_minutes") or 0.0) + max(0.0, shorts_delta), 2)
    by_p = day.setdefault("by_platform", dict.fromkeys(DEVICE_CLASSES, 0.0))
    by_p[dclass] = round(float(by_p.get(dclass) or 0.0) + max(0.0, active_delta), 2)
    hours = day.setdefault("hourly_minutes", [0.0] * 24)
    if len(hours) == 24:
        hours[hour] = round(float(hours[hour]) + max(0.0, active_delta), 2)
    user_days[dk] = day
    data[user_id] = user_days
    _save_history(data)


def record_history_break_event(user_id: str, event: str, *, now: float | None = None) -> None:
    ts = time.time() if now is None else float(now)
    dk = today_key(ts)
    data = _load_history()
    user_days = _prune_user_history(data.get(user_id) or {}, now=ts)
    day = user_days.get(dk) or _empty_day(dk)
    if event == "ack":
        day["breaks_acked"] = int(day.get("breaks_acked") or 0) + 1
    elif event == "snooze":
        day["breaks_snoozed"] = int(day.get("breaks_snoozed") or 0) + 1
    user_days[dk] = day
    data[user_id] = user_days
    _save_history(data)


def build_analytics_summary(user_id: str, *, now: float | None = None) -> dict[str, Any]:
    ts = time.time() if now is None else float(now)
    dk = today_key(ts)
    data = _load_history()
    user_days = _prune_user_history(data.get(user_id) or {}, now=ts)
    days = [user_days[d] for d in sorted(user_days.keys())]
    today = user_days.get(dk) or _empty_day(dk)
    cutoff_7d = (datetime.fromtimestamp(ts) - timedelta(days=6)).strftime("%Y-%m-%d")
    total_7d = round(sum(float(d.get("total_minutes") or 0.0) for d in days if d.get("date", "") >= cutoff_7d), 2)
    total_30d = round(sum(float(d.get("total_minutes") or 0.0) for d in days), 2)
    hourly_totals = [0.0] * 24
    acked = 0
    snoozed = 0
    for d in days:
        acked += int(d.get("breaks_acked") or 0)
        snoozed += int(d.get("breaks_snoozed") or 0)
        hrs = d.get("hourly_minutes") or []
        if len(hrs) == 24:
            for i in range(24):
                hourly_totals[i] += float(hrs[i] or 0.0)
    peak_hour = max(range(24), key=lambda i: hourly_totals[i]) if any(hourly_totals) else 20
    compliance = round((acked / (acked + snoozed)) * 100.0, 1) if (acked + snoozed) > 0 else 100.0
    return {
        "ok": True,
        "days": days,
        "today": today,
        "total_7d_minutes": total_7d,
        "total_30d_minutes": total_30d,
        "avg_daily_minutes": round(total_30d / max(1, len(days)), 2),
        "peak_hour": peak_hour,
        "break_compliance_pct": compliance,
    }


def reset_user_history(user_id: str) -> None:
    data = _load_history()
    if user_id in data:
        del data[user_id]
        _save_history(data)
