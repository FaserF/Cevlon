# SPDX-License-Identifier: GPL-3.0-only
"""Smart Scheduled Summary Digest, repeat-urgency, schedule math & config validation for Focus/DND."""

from __future__ import annotations

import re
import time
import uuid
from datetime import UTC, date, datetime, timedelta
from datetime import time as dtime
from typing import Any
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from .dnd_holidays import is_holiday_hybrid, normalize_region

MAX_DIGEST_QUEUE = 200
MAX_REPEAT_KEYS = 500
MAX_LATE_NIGHT_DAYS = 60

TIME_RE = re.compile(r"^([01]\d|2[0-3]):([0-5]\d)$")
VALID_FILTER_MODES = ("priority", "alarms", "none")
VALID_FOCUS_MODES = ("dnd", "sleep", "cinema", "work", "off")
COMMS_HINTS = {
    "sleep": "Sleeping · Focus active",
    "cinema": "Watching cinema · Focus active",
    "work": "In Focus (Work)",
    "dnd": "Do Not Disturb",
}

DEFAULT_DND_CONFIG: dict[str, Any] = {
    "enabled": False,
    "weekday_start": "22:30",
    "weekday_end": "07:00",
    "weekend_start": "23:59",
    "weekend_end": "09:00",
    "holiday_region": "DE-ALL",
    "use_ha_holidays": True,
    "timezone": "Europe/Berlin",
    "android_filter_mode": "priority",
    "sync_os_dnd": True,
    "bidirectional_os_sync": True,
    "bypass_categories": ["security", "critical", "alarm", "call"],
    "bypass_min_priority": 5,
    "opted_out_devices": [],
    "focus_mode": "dnd",
    "wind_down_minutes": 30,
    "suppress_wellbeing_during_dnd": True,
    "pause_shorts_during_dnd": False,
    "handoff_quiet_volume_cap_pct": 25,
    "calm_home_enabled": True,
    "mindful_pause_seconds": 4,
    "mindful_pause_cooldown_min": 15,
    "visual_calm_tint_enabled": True,
    "standby_charging_night_mode": True,
    "repeat_urgency_breakthrough": True,
    "repeat_urgency_window_sec": 180,
    "scheduled_summary_enabled": False,
    "scheduled_summary_times": ["20:00"],
    "share_focus_status_in_comms": True,
}

_BOOL_KEYS = (
    "enabled", "use_ha_holidays", "sync_os_dnd", "bidirectional_os_sync",
    "suppress_wellbeing_during_dnd", "pause_shorts_during_dnd",
    "calm_home_enabled", "visual_calm_tint_enabled",
    "standby_charging_night_mode", "repeat_urgency_breakthrough",
    "scheduled_summary_enabled", "share_focus_status_in_comms",
)
_INT_CLAMPS = {
    "bypass_min_priority": (1, 6),
    "wind_down_minutes": (0, 180),
    "handoff_quiet_volume_cap_pct": (0, 100),
    "mindful_pause_seconds": (0, 30),
    "mindful_pause_cooldown_min": (1, 240),
    "repeat_urgency_window_sec": (30, 900),
}

_repeat_urgency_history: dict[str, list[float]] = {}


def parse_hhmm(raw: str, fallback: str) -> dtime:
    m = TIME_RE.match(str(raw or "").strip()) or TIME_RE.match(fallback)
    assert m is not None
    return dtime(int(m.group(1)), int(m.group(2)))


def _resolve_tz(tz_name: str) -> ZoneInfo | None:
    try:
        return ZoneInfo(tz_name or "Europe/Berlin")
    except (ZoneInfoNotFoundError, KeyError, ValueError):
        return None


def _eu_dst_offset_hours(utc_naive: datetime) -> int:
    y = utc_naive.year
    mar31 = datetime(y, 3, 31, 1, 0)
    dst_start = mar31 - timedelta(days=(mar31.weekday() + 1) % 7)
    oct31 = datetime(y, 10, 31, 1, 0)
    dst_end = oct31 - timedelta(days=(oct31.weekday() + 1) % 7)
    return 2 if dst_start <= utc_naive < dst_end else 1


def to_local_dt(dt_utc: datetime, tz_name: str) -> datetime:
    base = dt_utc if dt_utc.tzinfo is not None else dt_utc.replace(tzinfo=UTC)
    tz = _resolve_tz(tz_name)
    if tz is not None:
        return base.astimezone(tz)
    utc_naive = base.astimezone(UTC).replace(tzinfo=None)
    return utc_naive + timedelta(hours=_eu_dst_offset_hours(utc_naive))


def local_to_utc_ts(local_dt: datetime, tz_name: str) -> float:
    tz = _resolve_tz(tz_name)
    if tz is not None:
        return local_dt.replace(tzinfo=tz).astimezone(UTC).timestamp()
    naive = local_dt.replace(tzinfo=None)
    offset = _eu_dst_offset_hours(naive - timedelta(hours=1))
    return (naive - timedelta(hours=offset)).replace(tzinfo=UTC).timestamp()


def dt_to_utc_ts(dt_val: datetime, tz_name: str) -> float:
    return dt_val.timestamp() if dt_val.tzinfo is not None else local_to_utc_ts(dt_val, tz_name)


def evening_window(evening_date: date, config: dict[str, Any], ha_dates: set[date] | None) -> tuple[dtime, dtime, str]:
    next_day = evening_date + timedelta(days=1)
    is_hol_next, _ = is_holiday_hybrid(next_day, config["holiday_region"], ha_dates)
    if is_hol_next:
        return parse_hhmm(config["weekend_start"], "23:59"), parse_hhmm(config["weekend_end"], "09:00"), "schedule_holiday_eve"
    if evening_date.weekday() in (4, 5):
        return parse_hhmm(config["weekend_start"], "23:59"), parse_hhmm(config["weekend_end"], "09:00"), "schedule_weekend"
    return parse_hhmm(config["weekday_start"], "22:30"), parse_hhmm(config["weekday_end"], "07:00"), "schedule_weekday"


def compute_transitions(local_now: datetime, config: dict[str, Any], ha_dates: set[date] | None) -> tuple[datetime, datetime]:
    starts: list[datetime] = []
    all_bounds: list[datetime] = []
    tz = local_now.tzinfo
    for offset in (-1, 0, 1, 2):
        ev_date = local_now.date() + timedelta(days=offset)
        start_t, end_t, _ = evening_window(ev_date, config, ha_dates)
        start_dt = datetime.combine(ev_date, start_t, tzinfo=tz)
        end_dt = datetime.combine(ev_date + (timedelta(days=1) if start_t > end_t else timedelta(0)), end_t, tzinfo=tz)
        if start_dt > local_now:
            starts.append(start_dt)
            all_bounds.append(start_dt)
        if end_dt > local_now:
            all_bounds.append(end_dt)
    return min(all_bounds), min(starts)


def merge_and_validate_config(patch: dict[str, Any], current: dict[str, Any]) -> dict[str, Any]:
    cfg = {**DEFAULT_DND_CONFIG, **current}
    for key in ("weekday_start", "weekday_end", "weekend_start", "weekend_end"):
        if key in patch:
            val = str(patch[key]).strip()
            if not TIME_RE.match(val):
                raise ValueError(f"Invalid HH:MM time for {key}: {val}")
            cfg[key] = val
    for key in _BOOL_KEYS:
        if key in patch:
            cfg[key] = bool(patch[key])
    for key, (lo, hi) in _INT_CLAMPS.items():
        if key in patch:
            cfg[key] = max(lo, min(hi, int(patch[key])))
    if "holiday_region" in patch:
        cfg["holiday_region"] = normalize_region(str(patch["holiday_region"]))
    if "timezone" in patch:
        cfg["timezone"] = str(patch["timezone"] or "Europe/Berlin").strip()
    if "android_filter_mode" in patch:
        mode = str(patch["android_filter_mode"]).strip().lower()
        if mode not in VALID_FILTER_MODES:
            raise ValueError(f"Invalid android_filter_mode: {mode}")
        cfg["android_filter_mode"] = mode
    if "focus_mode" in patch:
        fmode = str(patch["focus_mode"]).strip().lower()
        if fmode not in VALID_FOCUS_MODES:
            raise ValueError(f"Invalid focus_mode: {fmode}")
        cfg["focus_mode"] = fmode
    if "bypass_categories" in patch and isinstance(patch["bypass_categories"], list):
        cfg["bypass_categories"] = [str(c).strip().lower() for c in patch["bypass_categories"] if str(c).strip()]
    if "opted_out_devices" in patch and isinstance(patch["opted_out_devices"], list):
        cfg["opted_out_devices"] = sorted({str(d).strip() for d in patch["opted_out_devices"] if str(d).strip()})
    if "scheduled_summary_times" in patch and isinstance(patch["scheduled_summary_times"], list):
        cleaned: list[str] = []
        for raw in patch["scheduled_summary_times"]:
            val = str(raw or "").strip()
            if not TIME_RE.match(val):
                raise ValueError(f"Invalid HH:MM time in scheduled_summary_times: {val}")
            cleaned.append(val)
        cfg["scheduled_summary_times"] = sorted(set(cleaned))[:8]
    return cfg


def reset_repeat_urgency_cache() -> None:
    """Clear in-memory repeat-urgency history (primarily for tests)."""
    _repeat_urgency_history.clear()


def normalize_source_key(source_key: str | None) -> str:
    return str(source_key or "").strip().lower()[:160]


def check_repeat_urgency_in_memory(
    source_key: str, *, enabled: bool = True, window_sec: float = 180.0, now_ts: float | None = None
) -> bool:
    """Return True if the same normalized source alerts 2+ times within `window_sec`."""
    norm = normalize_source_key(source_key)
    if not norm or not enabled:
        return False
    ts = time.time() if now_ts is None else float(now_ts)
    cutoff = ts - max(1.0, float(window_sec))
    entries = [t for t in _repeat_urgency_history.get(norm, []) if t >= cutoff]
    entries.append(ts)
    _repeat_urgency_history[norm] = entries[-20:]
    if len(_repeat_urgency_history) > MAX_REPEAT_KEYS:
        for k in [k for k, vals in _repeat_urgency_history.items() if not vals or vals[-1] < cutoff]:
            _repeat_urgency_history.pop(k, None)
    return len(entries) >= 2


def format_slot_label(slot_label: str) -> str:
    raw = str(slot_label or "").strip()
    if raw.lower() == "focus_end":
        return "Focus Summary"
    if not raw or raw.lower() == "manual":
        return "Summary"
    if TIME_RE.match(raw):
        return f"Summary ({raw})"
    return "Summary"


def normalize_digest_item(item: dict[str, Any]) -> dict[str, Any]:
    category = str(item.get("category") or "general").strip().lower() or "general"
    app = str(item.get("app_name") or item.get("app") or item.get("package_name") or "").strip() or category.title()
    title = str(item.get("title") or "").strip()[:160]
    body = str(item.get("body") or item.get("message") or "").strip()[:400]
    source_key = normalize_source_key(item.get("source_key") or f"{app}:{category}:{title[:40]}")
    replace_key = str(item.get("replace_key") or item.get("key") or "").strip()[:160]
    try:
        priority = max(1, min(6, int(item.get("priority", 3))))
    except (TypeError, ValueError):
        priority = 3
    try:
        created_at = float(item.get("created_at") or time.time())
    except (TypeError, ValueError):
        created_at = time.time()
    return {
        "id": str(item.get("id") or f"dig_{uuid.uuid4().hex[:8]}").strip(),
        "title": title, "body": body, "category": category, "app": app,
        "priority": priority, "source_key": source_key, "replace_key": replace_key,
        "count": max(1, int(item.get("count") or 1)),
        "delivery_reason": str(item.get("delivery_reason") or "focus").strip(),
        "created_at": created_at,
    }


def upsert_digest_queue(queue: list[dict[str, Any]], item: dict[str, Any]) -> tuple[list[dict[str, Any]], dict[str, Any]]:
    norm = normalize_digest_item(item)
    dedup_sig = (norm["source_key"], norm["title"], norm["body"][:80])
    updated = list(queue)
    for existing in updated:
        if norm["replace_key"] and existing.get("app") == norm["app"] and existing.get("replace_key") == norm["replace_key"]:
            existing["title"] = norm["title"]
            existing["body"] = norm["body"]
            existing["priority"] = max(int(existing.get("priority") or 1), norm["priority"])
            existing["created_at"] = max(float(existing.get("created_at") or 0.0), norm["created_at"])
            existing["count"] = max(1, int(existing.get("count") or 1))
            return updated[-MAX_DIGEST_QUEUE:], dict(existing)
        if existing.get("id") == norm["id"] or (
            existing.get("source_key"), existing.get("title"), str(existing.get("body") or "")[:80]
        ) == dedup_sig:
            existing["count"] = int(existing.get("count") or 1) + norm["count"]
            existing["priority"] = max(int(existing.get("priority") or 1), norm["priority"])
            existing["created_at"] = max(float(existing.get("created_at") or 0.0), norm["created_at"])
            return updated[-MAX_DIGEST_QUEUE:], dict(existing)
    updated.append(norm)
    return updated[-MAX_DIGEST_QUEUE:], norm


def build_smart_digest_summary(items: list[dict[str, Any]], slot_label: str = "manual") -> dict[str, Any]:
    """Group queued alerts by app/category, rank highlights, and produce a concise digest."""
    grouped: dict[str, dict[str, Any]] = {}
    normalized = [normalize_digest_item(it) for it in items if isinstance(it, dict)]
    total_count = 0
    for it in normalized:
        cnt = int(it.get("count") or 1)
        total_count += cnt
        gkey = it["app"] or it["category"].title()
        bucket = grouped.setdefault(gkey, {"group": gkey, "category": it["category"], "count": 0, "max_priority": 0, "items": []})
        bucket["count"] += cnt
        bucket["max_priority"] = max(bucket["max_priority"], it["priority"])
        bucket["items"].append(it)
    groups = sorted(grouped.values(), key=lambda g: (-int(g["max_priority"]), -int(g["count"]), str(g["group"]).lower()))
    for g in groups:
        g["items"] = sorted(g["items"], key=lambda x: (-int(x["priority"]), -float(x["created_at"])))[:10]
    highlights = sorted(normalized, key=lambda x: (-int(x["priority"]), -float(x["created_at"])))[:5]
    slot_title = format_slot_label(slot_label)
    if total_count == 0:
        headline = f"{slot_title} · No queued notifications"
        summary = "All quiet during this window."
    else:
        g_word = "app" if len(groups) == 1 else "apps"
        u_word = "update" if total_count == 1 else "updates"
        headline = f"{slot_title} · {total_count} {u_word} across {len(groups)} {g_word}"
        summary = ", ".join(f"{g['group']} ({g['count']})" for g in groups[:4])
        if len(groups) > 4:
            summary = f"{summary} +{len(groups) - 4}"
        if highlights and highlights[0].get("title"):
            summary = f"{summary} — Top: {highlights[0]['title']}"
    return {
        "slot_label": slot_label, "slot_title": slot_title, "total_count": total_count, "group_count": len(groups),
        "groups": groups, "highlights": highlights, "headline": headline,
        "summary": summary, "generated_at": time.time(),
    }


def due_scheduled_summary_slot(local_now: datetime, config: dict[str, Any], last_summary_slot: str) -> tuple[str, str] | None:
    if not config.get("scheduled_summary_enabled", False):
        return None
    now_sec = local_now.hour * 3600 + local_now.minute * 60 + local_now.second
    date_iso = local_now.date().isoformat()
    for raw in config.get("scheduled_summary_times") or []:
        slot = str(raw or "").strip()
        if not TIME_RE.match(slot):
            continue
        hh, mm = int(slot[:2]), int(slot[3:])
        if 0 <= (now_sec - (hh * 3600 + mm * 60)) < 120:
            slot_key = f"{date_iso}@{slot}"
            if slot_key != str(last_summary_slot or ""):
                return slot, slot_key
    return None


def prune_late_night_map(raw_map: dict[str, Any] | None) -> dict[str, float]:
    if not isinstance(raw_map, dict):
        return {}
    cleaned: dict[str, float] = {}
    for k, v in raw_map.items():
        try:
            cleaned[str(k)] = round(max(0.0, float(v)), 2)
        except (TypeError, ValueError):
            continue
    keys = sorted(cleaned.keys())[-MAX_LATE_NIGHT_DAYS:]
    return {k: cleaned[k] for k in keys}
