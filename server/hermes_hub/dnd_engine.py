# SPDX-License-Identifier: GPL-3.0-only
"""Cross-platform opt-in Focus / Do Not Disturb (DND) schedule engine, Continuity bus & LiveSync watcher."""

from __future__ import annotations

import asyncio
import contextlib
import json
import logging
import math
import os
from datetime import UTC, date, datetime, timedelta
from typing import Any

from .config import DATA_DIR
from .dnd_digest import (
    COMMS_HINTS,
    DEFAULT_DND_CONFIG,
    VALID_FILTER_MODES,
    VALID_FOCUS_MODES,
    build_smart_digest_summary,
    check_repeat_urgency_in_memory,
    compute_transitions,
    dt_to_utc_ts,
    due_scheduled_summary_slot,
    evening_window,
    merge_and_validate_config,
    prune_late_night_map,
    to_local_dt,
    upsert_digest_queue,
)
from .dnd_holidays import is_holiday_hybrid

__all__ = [
    "DEFAULT_DND_CONFIG",
    "DND_STATE_FILE",
    "VALID_FILTER_MODES",
    "VALID_FOCUS_MODES",
    "apply_dnd_override",
    "build_continuity_state",
    "build_smart_digest_summary",
    "check_repeat_urgency",
    "enqueue_focus_digest",
    "evaluate_dnd_state",
    "flush_focus_digest",
    "get_dnd_config",
    "get_dnd_override",
    "get_focus_digest_preview",
    "get_ha_holiday_dates",
    "record_late_night_minutes",
    "run_dnd_watcher_tick",
    "set_device_opt_out",
    "set_ha_holiday_dates",
    "should_bypass_dnd",
    "start_dnd_scheduler",
    "stop_dnd_scheduler",
    "update_dnd_config",
    "validate_and_merge_config",
]

log = logging.getLogger("hub.dnd")
DND_STATE_FILE = os.path.join(DATA_DIR, "dnd_state.json")

_watcher_task: asyncio.Task[None] | None = None
_last_broadcast_active: bool | None = None
_last_broadcast_reason: str | None = None


def _empty_state() -> dict[str, Any]:
    return {
        "config": dict(DEFAULT_DND_CONFIG),
        "override": None,
        "ha_holidays": [],
        "seq": 0,
        "late_night_screen_minutes": {},
        "digest_queue": [],
        "last_summary_slot": "",
    }


def _load_state() -> dict[str, Any]:
    if not os.path.isfile(DND_STATE_FILE):
        return _empty_state()
    try:
        with open(DND_STATE_FILE, encoding="utf-8") as fh:
            raw = json.load(fh)
        if isinstance(raw, dict):
            return {
                "config": {**DEFAULT_DND_CONFIG, **(raw.get("config") or {})},
                "override": raw.get("override") if isinstance(raw.get("override"), dict) else None,
                "ha_holidays": list(raw.get("ha_holidays") or []),
                "seq": max(0, int(raw.get("seq") or 0)),
                "late_night_screen_minutes": prune_late_night_map(raw.get("late_night_screen_minutes")),
                "digest_queue": list(raw.get("digest_queue") or []),
                "last_summary_slot": str(raw.get("last_summary_slot") or ""),
            }
    except (OSError, ValueError) as exc:
        log.warning("Failed to load %s: %s", DND_STATE_FILE, exc)
    return _empty_state()


def _save_state(state: dict[str, Any]) -> None:
    os.makedirs(os.path.dirname(DND_STATE_FILE), exist_ok=True)
    tmp = f"{DND_STATE_FILE}.tmp"
    with open(tmp, "w", encoding="utf-8") as fh:
        json.dump(state, fh, indent=2, ensure_ascii=False)
    os.replace(tmp, DND_STATE_FILE)


def get_dnd_config() -> dict[str, Any]:
    return dict(_load_state()["config"])


def get_dnd_override() -> dict[str, Any] | None:
    return _load_state().get("override")


def get_ha_holiday_dates() -> set[date]:
    out: set[date] = set()
    for raw in _load_state().get("ha_holidays", []):
        with contextlib.suppress(ValueError):
            out.add(date.fromisoformat(str(raw)))
    return out


def set_ha_holiday_dates(dates: set[date]) -> None:
    state = _load_state()
    state["ha_holidays"] = sorted(d.isoformat() for d in dates)
    _save_state(state)


def validate_and_merge_config(patch: dict[str, Any], current: dict[str, Any] | None = None) -> dict[str, Any]:
    return merge_and_validate_config(patch, current or get_dnd_config())


def update_dnd_config(patch: dict[str, Any]) -> dict[str, Any]:
    state = _load_state()
    state["config"] = merge_and_validate_config(patch, state["config"])
    state["seq"] = int(state.get("seq") or 0) + 1
    _save_state(state)
    return dict(state["config"])


def set_device_opt_out(device_id: str, opted_out: bool) -> dict[str, Any]:
    dev = str(device_id or "").strip()
    if not dev:
        raise ValueError("device_id is required")
    state = _load_state()
    devices = set(state["config"].get("opted_out_devices") or [])
    devices.add(dev) if opted_out else devices.discard(dev)
    state["config"]["opted_out_devices"] = sorted(devices)
    state["seq"] = int(state.get("seq") or 0) + 1
    _save_state(state)
    return dict(state["config"])


def evaluate_dnd_state(
    config: dict[str, Any] | None = None,
    override: dict[str, Any] | None = None,
    now_utc: datetime | None = None,
    device_id: str | None = None,
    ha_holidays: set[date] | None = None,
) -> dict[str, Any]:
    """Deterministically evaluate effective Focus/DND status for the given timestamp & device."""
    state = _load_state() if config is None else None
    cfg = {**DEFAULT_DND_CONFIG, **(config if config is not None else state["config"])}  # type: ignore[index]
    ov = override if override is not None else (state.get("override") if state is not None else None)
    dt_utc = now_utc if now_utc is not None else datetime.now(UTC)
    if dt_utc.tzinfo is None:
        dt_utc = dt_utc.replace(tzinfo=UTC)
    now_ts = dt_utc.timestamp()

    tz_name = str(cfg.get("timezone") or "Europe/Berlin")
    local_now = to_local_dt(dt_utc, tz_name)
    today, yesterday, tomorrow = local_now.date(), local_now.date() - timedelta(days=1), local_now.date() + timedelta(days=1)
    local_time = local_now.time()

    effective_ha = ha_holidays if ha_holidays is not None else (get_ha_holiday_dates() if cfg.get("use_ha_holidays", True) else set())
    hol_today, hol_name_today = is_holiday_hybrid(today, cfg["holiday_region"], effective_ha)
    hol_tomorrow, hol_name_tomorrow = is_holiday_hybrid(tomorrow, cfg["holiday_region"], effective_ha)

    y_start, y_end, y_reason = evening_window(yesterday, cfg, effective_ha)
    t_start, t_end, t_reason = evening_window(today, cfg, effective_ha)
    schedule_active, schedule_reason = False, "outside_schedule"
    if y_start > y_end and local_time < y_end:
        schedule_active, schedule_reason = True, y_reason
    elif (t_start > t_end and local_time >= t_start) or (t_start < t_end and t_start <= local_time < t_end):
        schedule_active, schedule_reason = True, t_reason

    next_dt, next_start_dt = compute_transitions(local_now, cfg, effective_ha)
    next_ts = dt_to_utc_ts(next_dt, tz_name)
    next_start_ts = dt_to_utc_ts(next_start_dt, tz_name)
    minutes_until_start = max(0, int(math.ceil((next_start_ts - now_ts) / 60.0)))

    active_override: dict[str, Any] | None = None
    if isinstance(ov, dict) and ov.get("mode") in ("force_on", "force_off"):
        expires_at = ov.get("expires_at")
        if not (isinstance(expires_at, (int, float)) and expires_at <= now_ts):
            active_override = ov

    enabled = bool(cfg.get("enabled", False))
    opted_out = bool(device_id and str(device_id) in set(cfg.get("opted_out_devices") or []))
    if not enabled:
        active, reason = False, "disabled"
    elif opted_out:
        active, reason = False, "device_opt_out"
    elif active_override is not None:
        active = active_override["mode"] == "force_on"
        reason = str(active_override.get("reason") or ("manual_on" if active else "manual_pause"))
    else:
        active, reason = schedule_active, schedule_reason

    wind_down_min = int(cfg.get("wind_down_minutes") or 0)
    in_wind_down = bool(enabled and not opted_out and not active and not schedule_active and wind_down_min > 0 and 0 < minutes_until_start <= wind_down_min)
    focus_mode = str(cfg.get("focus_mode") or "dnd") if active else "off"
    calm_home_active = bool(enabled and not opted_out and cfg.get("calm_home_enabled", True) and (active or in_wind_down))
    visual_calm_active = bool(enabled and not opted_out and cfg.get("visual_calm_tint_enabled", True) and (active or in_wind_down))
    comms_auto_hint = COMMS_HINTS.get(focus_mode, "Do Not Disturb") if (enabled and active and cfg.get("share_focus_status_in_comms", True)) else ""

    return {
        "enabled": enabled, "active": active, "schedule_active": schedule_active, "reason": reason,
        "focus_mode": focus_mode, "in_wind_down": in_wind_down, "minutes_until_start": minutes_until_start,
        "calm_home_active": calm_home_active, "visual_calm_active": visual_calm_active,
        "comms_auto_hint": comms_auto_hint,
        "pending_digest_count": len(state["digest_queue"]) if state is not None else 0,
        "seq": int(state.get("seq", 0)) if state is not None else 0,
        "device_opted_out": opted_out, "override": active_override,
        "next_transition_at": datetime.fromtimestamp(next_ts, tz=UTC).isoformat(),
        "next_transition_ts": next_ts,
        "holiday_today": hol_today, "holiday_name_today": hol_name_today,
        "holiday_tomorrow": hol_tomorrow, "holiday_name_tomorrow": hol_name_tomorrow,
        "active_window": {
            "today_start": t_start.strftime("%H:%M"), "today_end": t_end.strftime("%H:%M"),
            "today_kind": t_reason, "yesterday_end": y_end.strftime("%H:%M"),
        },
        "config": cfg,
    }


def apply_dnd_override(action: str, origin_device_id: str = "", now_utc: datetime | None = None) -> dict[str, Any]:
    """Apply a synced manual override preset (`on|off|on_1h|on_2h|pause_30m|until_next|clear`)."""
    act = str(action or "").strip().lower()
    dt_utc = now_utc if now_utc is not None else datetime.now(UTC)
    if dt_utc.tzinfo is None:
        dt_utc = dt_utc.replace(tzinfo=UTC)
    now_ts = dt_utc.timestamp()

    state = _load_state()
    status_before = evaluate_dnd_state(state["config"], None, now_utc=dt_utc)
    next_ts = float(status_before["next_transition_ts"])
    presets: dict[str, tuple[str, float | None, bool, str]] = {
        "on": ("force_on", None, False, "manual_on"),
        "off": ("force_off", None, False, "manual_off"),
        "on_1h": ("force_on", now_ts + 3600, False, "manual_on_1h"),
        "on_2h": ("force_on", now_ts + 7200, False, "manual_on_2h"),
        "pause_30m": ("force_off", now_ts + 1800, False, "manual_pause_30m"),
        "until_next": ("force_on" if not status_before["schedule_active"] else "force_off", next_ts, True, "manual_until_next"),
        "force_on_until_next": ("force_on", next_ts, True, "os_sync_toggle"),
        "force_off_until_next": ("force_off", next_ts, True, "os_sync_toggle"),
    }
    if act == "clear":
        state["override"] = None
    elif act in presets:
        mode, expires_at, until_next, reason = presets[act]
        state["override"] = {"mode": mode, "expires_at": expires_at, "until_next_transition": until_next, "reason": reason, "origin_device_id": origin_device_id, "created_at": now_ts}
    else:
        raise ValueError(f"Unsupported DND override action: {act}")
    state["seq"] = int(state.get("seq") or 0) + 1
    _save_state(state)
    return evaluate_dnd_state(now_utc=dt_utc)


def should_bypass_dnd(category: str = "general", priority: int = 3, config: dict[str, Any] | None = None) -> bool:
    cfg = config if config is not None else get_dnd_config()
    min_prio = int(cfg.get("bypass_min_priority", 5))
    cats = {str(c).strip().lower() for c in (cfg.get("bypass_categories") or [])}
    return int(priority) >= min_prio or str(category or "").strip().lower() in cats


def check_repeat_urgency(source_key: str, now_ts: float | None = None, config: dict[str, Any] | None = None) -> bool:
    cfg = config if config is not None else get_dnd_config()
    return check_repeat_urgency_in_memory(
        source_key,
        enabled=bool(cfg.get("repeat_urgency_breakthrough", True)),
        window_sec=float(cfg.get("repeat_urgency_window_sec", 180)),
        now_ts=now_ts,
    )


def enqueue_focus_digest(item: dict[str, Any]) -> dict[str, Any]:
    state = _load_state()
    state["digest_queue"], stored = upsert_digest_queue(state["digest_queue"], item)
    _save_state(state)
    return stored


def get_focus_digest_preview(slot_label: str = "preview") -> dict[str, Any]:
    state = _load_state()
    summary = build_smart_digest_summary(state["digest_queue"], slot_label=slot_label)
    summary["last_summary_slot"] = state.get("last_summary_slot", "")
    summary["pending_count"] = len(state["digest_queue"])
    return summary


def flush_focus_digest(slot_label: str = "manual", *, is_scheduled: bool = False, slot_key: str | None = None) -> dict[str, Any]:
    state = _load_state()
    summary = build_smart_digest_summary(state["digest_queue"], slot_label=slot_label)
    summary["flushed_count"] = len(state["digest_queue"])
    state["digest_queue"] = []
    if is_scheduled or slot_key:
        state["last_summary_slot"] = str(slot_key or slot_label)
    summary["last_summary_slot"] = state.get("last_summary_slot", "")
    _save_state(state)
    return summary


def record_late_night_minutes(minutes: float, date_str: str | None = None) -> dict[str, Any]:
    delta = max(0.0, min(720.0, float(minutes)))
    state = _load_state()
    tz_name = str(state["config"].get("timezone") or "Europe/Berlin")
    day = str(date_str or to_local_dt(datetime.now(UTC), tz_name).date().isoformat()).strip()
    hist = prune_late_night_map(state.get("late_night_screen_minutes"))
    hist[day] = round(hist.get(day, 0.0) + delta, 2)
    state["late_night_screen_minutes"] = prune_late_night_map(hist)
    _save_state(state)
    return {"ok": True, "date": day, "minutes": state["late_night_screen_minutes"][day], "late_night_screen_minutes": state["late_night_screen_minutes"]}


def build_continuity_state(user_id: str = "default", device_id: str | None = None) -> dict[str, Any]:
    state = _load_state()
    dnd = evaluate_dnd_state(device_id=device_id)
    cfg = dnd["config"]
    today_key = to_local_dt(datetime.now(UTC), str(cfg.get("timezone") or "Europe/Berlin")).date().isoformat()
    late_hist = prune_late_night_map(state.get("late_night_screen_minutes"))
    return {
        "ok": True, "user_id": str(user_id or "default"), "device_id": device_id,
        "seq": int(state.get("seq", 0)),
        "focus": {
            "enabled": dnd["enabled"], "active": dnd["active"], "focus_mode": dnd["focus_mode"],
            "reason": dnd["reason"], "in_wind_down": dnd["in_wind_down"],
            "minutes_until_start": dnd["minutes_until_start"],
            "calm_home_active": dnd["calm_home_active"], "visual_calm_active": dnd["visual_calm_active"],
            "next_transition_at": dnd["next_transition_at"], "override": dnd["override"],
        },
        "comms_auto_hint": dnd["comms_auto_hint"],
        "wellbeing_suppressed": bool(dnd["active"] and cfg.get("suppress_wellbeing_during_dnd", True)),
        "pause_shorts_during_dnd": bool(dnd["active"] and cfg.get("pause_shorts_during_dnd", False)),
        "handoff_quiet_volume_cap_pct": int(cfg.get("handoff_quiet_volume_cap_pct", 25)),
        "pending_digest_count": int(dnd["pending_digest_count"]),
        "scheduled_summary_enabled": bool(cfg.get("scheduled_summary_enabled", False)),
        "scheduled_summary_times": list(cfg.get("scheduled_summary_times", ["20:00"])),
        "late_night_screen_minutes": late_hist.get(today_key, 0.0),
        "late_night_history": late_hist,
    }


async def _broadcast_dnd_event(event_type: str, payload: dict[str, Any], origin_device_id: str = "") -> None:
    try:
        from .live_sync import publish_sync_event

        await publish_sync_event("default", event_type, payload, origin_device_id=origin_device_id)
    except Exception as exc:
        log.debug("DND live_sync broadcast skipped: %s", exc)


async def run_dnd_watcher_tick(now_utc: datetime | None = None) -> dict[str, Any]:
    global _last_broadcast_active, _last_broadcast_reason
    dt_utc = now_utc if now_utc is not None else datetime.now(UTC)
    status = evaluate_dnd_state(now_utc=dt_utc)
    cur_active, cur_reason = bool(status["active"]), str(status["reason"])
    events: list[str] = []

    if _last_broadcast_active is None:
        _last_broadcast_active, _last_broadcast_reason = cur_active, cur_reason
    elif cur_active != _last_broadcast_active or cur_reason != _last_broadcast_reason:
        was_active = _last_broadcast_active
        _last_broadcast_active, _last_broadcast_reason = cur_active, cur_reason
        await _broadcast_dnd_event("dnd.state_changed", status)
        await _broadcast_dnd_event("continuity.state_updated", build_continuity_state())
        events.extend(("dnd.state_changed", "continuity.state_updated"))
        if was_active and not cur_active and int(status.get("pending_digest_count") or 0) > 0:
            await _broadcast_dnd_event("dnd.digest_ready", flush_focus_digest(slot_label="focus_end"))
            events.append("dnd.digest_ready")

    state = _load_state()
    local_now = to_local_dt(dt_utc, str(state["config"].get("timezone") or "Europe/Berlin"))
    due = due_scheduled_summary_slot(local_now, state["config"], state.get("last_summary_slot", ""))
    if due is not None:
        slot_hhmm, slot_key = due
        digest = flush_focus_digest(slot_label=slot_hhmm, is_scheduled=True, slot_key=slot_key)
        if digest["total_count"] > 0:
            await _broadcast_dnd_event("dnd.digest_ready", digest)
            events.append("dnd.digest_ready")
    return {"status": status, "events": events}


async def _watcher_loop() -> None:
    while True:
        try:
            await run_dnd_watcher_tick()
        except Exception as exc:
            log.debug("DND watcher tick error: %s", exc)
        await asyncio.sleep(30)


def start_dnd_scheduler() -> None:
    global _watcher_task
    if _watcher_task is None or _watcher_task.done():
        _watcher_task = asyncio.create_task(_watcher_loop())


async def stop_dnd_scheduler() -> None:
    global _watcher_task
    if _watcher_task is not None and not _watcher_task.done():
        _watcher_task.cancel()
        with contextlib.suppress(asyncio.CancelledError):
            await _watcher_task
    _watcher_task = None
