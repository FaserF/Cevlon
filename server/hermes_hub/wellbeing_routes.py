# SPDX-License-Identifier: GPL-3.0-only
"""Unified cross-device Wellbeing & Eye Care v2 API with SSE, LiveSync, HA context, and 30d analytics."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import time
from typing import Any

from aiohttp import web

from .auth import request_user
from .config import DATA_DIR
from .live_sync import publish_sync_event
from .mobile_link import _check_mobile_auth
from .wellbeing_ha import default_ha_context, fetch_ha_context, reset_ha_cache, trigger_ha_hooks_debounced
from .wellbeing_models import (
    DEVICE_CLASSES,
    ESCALATION_TIERS,
    PRESETS_V2,
    REMINDER_TYPES,
    apply_preset_to_config,
    build_analytics_summary,
    deep_merge_override,
    default_user_state,
    migrate_user_record,
    normalize_device_class,
    record_history_break_event,
    record_history_delta,
    reset_user_history,
    resolve_effective_config,
    rollover_day_if_needed,
)

log = logging.getLogger("hub.wellbeing")
wellbeing_routes = web.RouteTableDef()

WELLBEING_FILE = os.path.join(DATA_DIR, "wellbeing_state.json")
PRESETS = PRESETS_V2

_STATE_CACHE: dict[str, dict[str, Any]] = {}
_SSE_SUBSCRIBERS: dict[str, list[asyncio.Queue[dict[str, Any]]]] = {}


def reset_wellbeing_state() -> None:
    _STATE_CACHE.clear()
    _SSE_SUBSCRIBERS.clear()
    reset_ha_cache()


def _load_store() -> None:
    if _STATE_CACHE or not os.path.isfile(WELLBEING_FILE):
        return
    try:
        with open(WELLBEING_FILE, encoding="utf-8") as fh:
            raw = json.load(fh)
        if isinstance(raw, dict):
            _STATE_CACHE.update({str(k): migrate_user_record(v) for k, v in raw.items() if isinstance(v, dict)})
    except (OSError, ValueError) as exc:
        log.warning("Failed reading wellbeing state: %s", exc)


def _save_store() -> None:
    try:
        os.makedirs(os.path.dirname(WELLBEING_FILE), exist_ok=True)
        tmp = f"{WELLBEING_FILE}.tmp"
        with open(tmp, "w", encoding="utf-8") as fh:
            json.dump(_STATE_CACHE, fh, indent=2, ensure_ascii=False)
        os.replace(tmp, WELLBEING_FILE)
    except OSError as exc:
        log.debug("Failed saving wellbeing state: %s", exc)


def _get_user_record(user_id: str) -> dict[str, Any]:
    _load_store()
    uid = str(user_id or "default")
    if uid not in _STATE_CACHE:
        _STATE_CACHE[uid] = default_user_state()
    rec = _STATE_CACHE[uid]
    if rollover_day_if_needed(rec):
        _save_store()
    return rec


def compute_escalation_tier(
    active_minutes: float,
    threshold_minutes: float,
    *,
    step_minutes: float = 10.0,
    max_tier: str = "standard",
    escalate_opt_in: bool = False,
) -> str | None:
    if threshold_minutes <= 0 or active_minutes < threshold_minutes:
        return None
    idx = min(len(ESCALATION_TIERS) - 1, int((active_minutes - threshold_minutes) // max(1.0, float(step_minutes))))
    raw_max = ESCALATION_TIERS.index(max_tier) if max_tier in ESCALATION_TIERS else 1
    cap_idx = raw_max if escalate_opt_in else min(raw_max, 1)
    return ESCALATION_TIERS[min(idx, cap_idx)]


def evaluate_suppression(config: dict[str, Any], ctx: dict[str, Any]) -> tuple[bool, list[str]]:
    supp = config.get("suppression") or {}
    checks = (
        ("away", "suppress_when_away", "presence_home", False),
        ("cinema", "suppress_in_cinema", "cinema_mode", True),
        ("meeting", "suppress_in_meeting", "in_meeting", True),
        ("dnd", "suppress_when_dnd", "dnd_active", True),
        ("fullscreen_game", "suppress_in_fullscreen", "fullscreen_game", True),
    )
    reasons = [r for r, legacy, field, match in checks if supp.get(r, config.get(legacy, True)) and ctx.get(field) is match]
    return bool(reasons), reasons


def format_duration_minutes(minutes: float) -> str:
    """Format minutes cleanly, switching to hours at >= 60 min (matches repo-template)."""
    safe = max(0, int(round(minutes)))
    if safe < 60:
        return f"{safe} min"
    hours, rem = divmod(safe, 60)
    if rem == 0:
        return "1 hr" if hours == 1 else f"{hours} hrs"
    return f"{hours}h {rem}m"


def build_wellbeing_snapshot(
    user_id: str,
    *,
    platform: str | None = None,
    ha_context: dict[str, Any] | None = None,
    now: float | None = None,
) -> dict[str, Any]:
    rec = _get_user_record(user_id)
    ts = time.time() if now is None else float(now)
    base_cfg = rec["config"]
    eff_cfg = resolve_effective_config(base_cfg, platform)

    by_platform: dict[str, float] = dict.fromkeys(DEVICE_CLASSES, 0.0)
    total_screen_min = 0.0
    for entry in (rec.get("screen_minutes_by_device") or {}).values():
        dclass = normalize_device_class(str(entry.get("platform") or "phone"))
        mins = max(0.0, float(entry.get("minutes") or 0.0))
        by_platform[dclass] = round(by_platform.get(dclass, 0.0) + mins, 2)
        total_screen_min += mins
    total_screen_min = round(total_screen_min, 2)
    shorts_min = round(max(0.0, float(rec.get("shorts_minutes") or 0.0)), 2)

    from .dnd_engine import build_continuity_state, evaluate_dnd_state

    dnd_state = evaluate_dnd_state()
    continuity = build_continuity_state(user_id=str(user_id))
    ha_ctx = ha_context if isinstance(ha_context, dict) else default_ha_context()

    supp_ctx = dict(rec.get("suppression_context") or {})
    if ha_ctx.get("ha_connected"):
        for k, bad_val in (("presence_home", False), ("cinema_mode", True), ("in_meeting", True)):
            if ha_ctx.get(k) is bad_val:
                supp_ctx[k] = bad_val
    if dnd_state["active"] and dnd_state["config"].get("suppress_wellbeing_during_dnd", True):
        supp_ctx["dnd_active"] = True
    pause_until_ms = int((eff_cfg.get("circadian") or {}).get("cinema_pause_until_ms") or 0)
    cinema_paused = pause_until_ms > int(ts * 1000)
    if cinema_paused:
        supp_ctx["cinema_mode"] = True

    suppressed, suppression_reasons = evaluate_suppression(eff_cfg, supp_ctx)
    baselines = rec.get("ack_baseline_minutes") or {}
    daily_counts = rec.get("daily_prompt_counts") or {}
    reminders: dict[str, dict[str, Any]] = {}
    states_list: list[dict[str, Any]] = []

    for rtype in REMINDER_TYPES:
        rpol = (eff_cfg.get("reminders") or {}).get(rtype) or {}
        thresh = float(rpol.get("interval_min") or eff_cfg["thresholds_min"].get(rtype, 30))
        r_enabled = bool(eff_cfg.get("enabled", False)) and bool(rpol.get("enabled", False))
        snooze_until = float((rec.get("snoozed_until") or {}).get(rtype, 0.0))
        is_snoozed = snooze_until > ts
        active_min = round(max(0.0, (shorts_min if rtype == "shorts_limit" else total_screen_min) - float(baselines.get(rtype) or 0.0)), 2)
        daily_cap = int(rpol.get("daily_cap") if rpol.get("daily_cap") is not None else 4)
        prompts_today = int(daily_counts.get(rtype) or 0)
        cap_reached = daily_cap > 0 and prompts_today >= daily_cap
        tier = None if (not r_enabled or suppressed or is_snoozed or cap_reached) else compute_escalation_tier(
            active_min, thresh,
            step_minutes=float(eff_cfg.get("escalation_step_min") or 10.0),
            max_tier=str(rpol.get("max_tier") or eff_cfg.get("max_tier") or "standard"),
            escalate_opt_in=bool(rpol.get("escalate_opt_in", False)),
        )
        reminders[rtype] = {
            "kind": rtype, "enabled": r_enabled, "active_minutes": active_min, "threshold_minutes": thresh,
            "active_duration_label": format_duration_minutes(active_min),
            "threshold_label": format_duration_minutes(thresh),
            "snooze_min": int(rpol.get("snooze_min") or 15), "daily_cap": daily_cap, "prompts_today": prompts_today,
            "tier": tier, "due": tier is not None, "snoozed": is_snoozed,
            "snoozed_until": snooze_until if is_snoozed else 0.0,
            "last_ack_at": float((rec.get("last_ack_at") or {}).get(rtype, 0.0)),
        }
        states_list.append({
            "kind": rtype, "enabled": r_enabled, "interval_minutes": int(thresh), "elapsed_minutes": int(round(active_min)),
            "snooze_until_ms": int(snooze_until * 1000) if is_snoozed else 0,
            "escalation": {"tier": tier or "ambient", "preset": "default", "step_index": 0, "snooze_count": 0, "max_snoozes": 2, "hold_to_dismiss_ms": 0, "reprompt_after_s": 600, "require_ack": False},
        })

    return {
        "ok": True, "user_id": str(user_id), "platform": normalize_device_class(platform) if platform else None,
        "total_screen_minutes": total_screen_min, "shorts_minutes": shorts_min, "by_platform": by_platform,
        "suppressed": suppressed, "suppression_reasons": suppression_reasons,
        "cinema_paused": cinema_paused, "cinema_pause_until_ms": pause_until_ms if cinema_paused else 0,
        "in_wind_down": bool(dnd_state["in_wind_down"]), "late_night_dnd_minutes": float(continuity["late_night_screen_minutes"]),
        "ha_context": ha_ctx, "config": base_cfg, "effective_config": eff_cfg,
        "reminders": reminders, "states": states_list,
        "today_summary": build_analytics_summary(str(user_id), now=ts).get("today"), "updated_at": ts,
    }


async def _broadcast_wellbeing(user_id: str, event_type: str, snapshot: dict[str, Any]) -> None:
    await publish_sync_event(user_id, event_type, snapshot)
    for q in list(_SSE_SUBSCRIBERS.get(user_id, [])):
        try:
            q.put_nowait({"event": event_type, "data": snapshot})
        except asyncio.QueueFull:
            log.debug("Wellbeing SSE queue full for %s", user_id)


def _auth_uid(request: web.Request) -> str | None:
    """Resolve authenticated requests to canonical user ID (never shard mobile devices)."""
    uid = request_user(request)
    if uid:
        return uid
    if _check_mobile_auth(request):
        return str(request.headers.get("X-User-Id") or "default").strip() or "default"
    return None


async def _read_json_safe(request: web.Request) -> dict[str, Any]:
    try:
        data = await request.json() if request.can_read_body else {}
        return data if isinstance(data, dict) else {}
    except (ValueError, TypeError):
        return {}


@wellbeing_routes.get("/api/v1/wellbeing/state")
async def api_wellbeing_state(request: web.Request) -> web.Response:
    uid = _auth_uid(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    ha_ctx = await fetch_ha_context(_get_user_record(uid)["config"])
    return web.json_response(build_wellbeing_snapshot(uid, platform=request.query.get("platform"), ha_context=ha_ctx))


@wellbeing_routes.post("/api/v1/wellbeing/heartbeat")
async def api_wellbeing_heartbeat(request: web.Request) -> web.Response:
    uid = _auth_uid(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    rec = _get_user_record(uid)
    dev_id = str(body.get("device_id") or "default")[:80]
    platform = normalize_device_class(body.get("platform") or "phone")
    delta_min = max(0.0, min(120.0, float(body.get("active_minutes_delta") or 0.0)))
    shorts_delta = max(0.0, min(120.0, float(body.get("shorts_minutes_delta") or 0.0)))
    now = time.time()
    by_dev = rec.setdefault("screen_minutes_by_device", {})
    cur = by_dev.get(dev_id) or {"platform": platform, "minutes": 0.0}
    cur.update({"platform": platform, "minutes": round(float(cur.get("minutes") or 0.0) + delta_min, 2), "last_seen": now})
    by_dev[dev_id] = cur
    rec["shorts_minutes"] = round(float(rec.get("shorts_minutes") or 0.0) + shorts_delta, 2)
    if isinstance(body.get("suppression_context"), dict):
        rec.setdefault("suppression_context", {}).update(body["suppression_context"])
    rec["updated_at"] = now
    record_history_delta(uid, platform, delta_min, shorts_delta, now=now)
    snap = build_wellbeing_snapshot(uid, platform=platform, ha_context=await fetch_ha_context(rec["config"]), now=now)
    hooks_fired: list[str] = []
    for rtype, rinfo in snap["reminders"].items():
        if rinfo.get("due") and rinfo.get("tier"):
            rec.setdefault("daily_prompt_counts", {})[rtype] = int(rec["daily_prompt_counts"].get(rtype) or 0) + 1
            hooks_fired.extend(await trigger_ha_hooks_debounced(rec["config"], rtype, str(rinfo["tier"])))
    _save_store()
    snap["ha_hooks_triggered"] = hooks_fired
    await _broadcast_wellbeing(uid, "wellbeing.heartbeat", snap)
    return web.json_response(snap)


@wellbeing_routes.post("/api/v1/wellbeing/ack")
async def api_wellbeing_ack(request: web.Request) -> web.Response:
    uid = _auth_uid(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    body = await _read_json_safe(request)
    rec = _get_user_record(uid)
    rtype = str(body.get("reminder_type") or body.get("kind") or "all").strip().lower()
    now = time.time()
    total_screen = sum(max(0.0, float(e.get("minutes") or 0.0)) for e in (rec.get("screen_minutes_by_device") or {}).values())
    shorts_total = max(0.0, float(rec.get("shorts_minutes") or 0.0))
    targets = list(REMINDER_TYPES) if rtype == "all" else [t.strip() for t in rtype.split(",") if t.strip() in REMINDER_TYPES]
    for target in targets:
        rec.setdefault("last_ack_at", {})[target] = now
        rec.setdefault("snoozed_until", {})[target] = 0.0
        rec.setdefault("ack_baseline_minutes", {})[target] = shorts_total if target == "shorts_limit" else round(total_screen, 2)
    if targets:
        record_history_break_event(uid, "ack", now=now)
    rec["updated_at"] = now
    _save_store()
    snap = build_wellbeing_snapshot(uid, now=now)
    await _broadcast_wellbeing(uid, "wellbeing.ack", snap)
    return web.json_response(snap)


@wellbeing_routes.post("/api/v1/wellbeing/snooze")
async def api_wellbeing_snooze(request: web.Request) -> web.Response:
    uid = _auth_uid(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    body = await _read_json_safe(request)
    rec = _get_user_record(uid)
    raw_type = str(body.get("reminder_type") or body.get("kind") or "stand_up").strip().lower()
    minutes = max(1, min(1440, int(body.get("minutes") or body.get("snooze_minutes") or 15)))
    now = time.time()
    targets = list(REMINDER_TYPES) if raw_type == "all" else [t.strip() for t in raw_type.split(",") if t.strip() in REMINDER_TYPES]
    for target in targets:
        rec.setdefault("snoozed_until", {})[target] = now + (minutes * 60.0)
    if targets:
        record_history_break_event(uid, "snooze", now=now)
    rec["updated_at"] = now
    _save_store()
    snap = build_wellbeing_snapshot(uid, now=now)
    await _broadcast_wellbeing(uid, "wellbeing.snooze", snap)
    return web.json_response(snap)


@wellbeing_routes.get("/api/v1/wellbeing/config")
async def api_wellbeing_get_config(request: web.Request) -> web.Response:
    uid = _auth_uid(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    return web.json_response({"ok": True, "config": _get_user_record(uid)["config"], "presets": list(PRESETS_V2.keys())})


def _apply_config_patch(cfg: dict[str, Any], body: dict[str, Any]) -> None:
    preset_name = str(body.get("preset") or "").strip().lower()
    if preset_name in PRESETS_V2 or preset_name == "calm_defaults":
        apply_preset_to_config(cfg, preset_name)
    elif preset_name == "custom":
        cfg["preset"] = "custom"
    for key in ("enabled", "tv_edge_dot_enabled", "suppress_in_cinema", "suppress_in_meeting", "suppress_when_away", "suppress_when_dnd", "suppress_in_fullscreen", "max_tier", "escalation_step_min"):
        if key in body:
            cfg[key] = body[key]
    for section in ("circadian", "suppression", "shorts_policy", "ha_entities", "ha_hooks"):
        if isinstance(body.get(section), dict):
            cfg.setdefault(section, {}).update(body[section])
    if isinstance(body.get("suppression"), dict):
        s = cfg["suppression"]
        cfg.update({
            "suppress_in_cinema": bool(s.get("cinema", True)), "suppress_in_meeting": bool(s.get("meeting", True)),
            "suppress_when_away": bool(s.get("away", True)), "suppress_when_dnd": bool(s.get("dnd", True)),
            "suppress_in_fullscreen": bool(s.get("fullscreen_game", True)),
        })
    for rtype, rpatch in (body.get("reminders") or {}).items() if isinstance(body.get("reminders"), dict) else ():
        if rtype in REMINDER_TYPES and isinstance(rpatch, dict):
            cur_r = cfg.setdefault("reminders", {}).setdefault(rtype, {})
            cur_r.update(rpatch)
            if "interval_min" in rpatch:
                clamped = max(1, min(480, int(round(float(rpatch["interval_min"])))))
                cur_r["interval_min"] = clamped
                cfg["thresholds_min"][rtype] = clamped
    for rtype, val in (body.get("thresholds_min") or {}).items() if isinstance(body.get("thresholds_min"), dict) else ():
        if rtype in REMINDER_TYPES:
            clamped = max(1, min(480, int(round(float(val)))))
            cfg["thresholds_min"][rtype] = clamped
            cfg.setdefault("reminders", {}).setdefault(rtype, {})["interval_min"] = clamped
    for plat, patch in (body.get("device_overrides") or {}).items() if isinstance(body.get("device_overrides"), dict) else ():
        if plat in DEVICE_CLASSES and isinstance(patch, dict):
            if not patch:
                cfg.setdefault("device_overrides", {}).pop(plat, None)
            else:
                cfg.setdefault("device_overrides", {})[plat] = deep_merge_override(cfg.get("device_overrides", {}).get(plat) or {}, patch)


@wellbeing_routes.patch("/api/v1/wellbeing/config")
@wellbeing_routes.post("/api/v1/wellbeing/config")
async def api_wellbeing_patch_config(request: web.Request) -> web.Response:
    uid = _auth_uid(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    rec = _get_user_record(uid)
    _apply_config_patch(rec["config"], body)
    rec["updated_at"] = time.time()
    _save_store()
    snap = build_wellbeing_snapshot(uid, ha_context=await fetch_ha_context(rec["config"]))
    await _broadcast_wellbeing(uid, "wellbeing.config_updated", snap)
    return web.json_response(snap)


@wellbeing_routes.post("/api/v1/wellbeing/preset")
async def api_wellbeing_preset(request: web.Request) -> web.Response:
    uid = _auth_uid(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    body = await _read_json_safe(request)
    name = str(body.get("preset") or "relaxed").strip().lower()
    if name not in PRESETS_V2 and name != "calm_defaults":
        return web.json_response({"error": f"unknown preset: {name}"}, status=400)
    rec = _get_user_record(uid)
    apply_preset_to_config(rec["config"], name)
    rec["updated_at"] = time.time()
    _save_store()
    snap = build_wellbeing_snapshot(uid, ha_context=await fetch_ha_context(rec["config"]))
    await _broadcast_wellbeing(uid, "wellbeing.config_updated", snap)
    return web.json_response(snap)


@wellbeing_routes.post("/api/v1/wellbeing/cinema-pause")
async def api_wellbeing_cinema_pause(request: web.Request) -> web.Response:
    uid = _auth_uid(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    body = await _read_json_safe(request)
    rec = _get_user_record(uid)
    now_ms = int(time.time() * 1000)
    circ = rec["config"].setdefault("circadian", {})
    pausing = bool(body["active"]) if "active" in body else (int(circ.get("cinema_pause_until_ms") or 0) <= now_ms)
    dur_min = max(1, min(720, int(body.get("minutes") or 120)))
    circ["cinema_pause_until_ms"] = (now_ms + dur_min * 60_000) if pausing else 0
    rec["updated_at"] = time.time()
    _save_store()
    snap = build_wellbeing_snapshot(uid, ha_context=await fetch_ha_context(rec["config"]))
    await _broadcast_wellbeing(uid, "wellbeing.cinema_pause", snap)
    return web.json_response(snap)


@wellbeing_routes.get("/api/v1/wellbeing/analytics")
async def api_wellbeing_analytics(request: web.Request) -> web.Response:
    uid = _auth_uid(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    return web.json_response(build_analytics_summary(uid))


@wellbeing_routes.post("/api/v1/wellbeing/analytics/reset")
async def api_wellbeing_analytics_reset(request: web.Request) -> web.Response:
    uid = _auth_uid(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    reset_user_history(uid)
    return web.json_response(build_analytics_summary(uid))


@wellbeing_routes.get("/api/v1/wellbeing/stream")
async def api_wellbeing_stream(request: web.Request) -> web.StreamResponse:
    uid = _auth_uid(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    from server.common.aiohttp_bridge import create_stream_response

    resp = create_stream_response(
        request, status=200,
        headers={"Content-Type": "text/event-stream", "Cache-Control": "no-cache", "Connection": "keep-alive"},
    )
    await resp.prepare(request)
    queue: asyncio.Queue[dict[str, Any]] = asyncio.Queue(maxsize=32)
    _SSE_SUBSCRIBERS.setdefault(uid, []).append(queue)
    try:
        await resp.write(f"event: wellbeing.snapshot\ndata: {json.dumps(build_wellbeing_snapshot(uid), ensure_ascii=False)}\n\n".encode())
        while True:
            try:
                msg = await asyncio.wait_for(queue.get(), timeout=25.0)
                await resp.write(f"event: {msg['event']}\ndata: {json.dumps(msg['data'], ensure_ascii=False)}\n\n".encode())
            except TimeoutError:
                await resp.write(b": keepalive\n\n")
    except (ConnectionResetError, asyncio.CancelledError, RuntimeError) as exc:
        log.debug("Ignored expected fallback error: %s", exc)
    finally:
        subs = _SSE_SUBSCRIBERS.get(uid) or []
        if queue in subs:
            subs.remove(queue)
    return resp
