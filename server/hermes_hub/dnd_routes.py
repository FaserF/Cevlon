# SPDX-License-Identifier: GPL-3.0-only
"""REST routes for Cross-Platform Opt-In Focus / Do Not Disturb (DND), Smart Digest & Continuity Bus."""

from __future__ import annotations

from datetime import datetime
from typing import Any

from aiohttp import web

from .dnd_engine import (
    _broadcast_dnd_event,
    apply_dnd_override,
    build_continuity_state,
    evaluate_dnd_state,
    flush_focus_digest,
    get_dnd_config,
    get_focus_digest_preview,
    record_late_night_minutes,
    set_device_opt_out,
    update_dnd_config,
)
from .dnd_holidays import GERMAN_REGIONS, REGION_LABELS, list_holidays_json, normalize_region

dnd_routes = web.RouteTableDef()


async def _broadcast_mutation(status: dict[str, Any], *, origin_device_id: str = "", config: dict[str, Any] | None = None) -> None:
    if config is not None:
        await _broadcast_dnd_event("dnd.config_updated", {"config": config}, origin_device_id=origin_device_id)
    await _broadcast_dnd_event("dnd.state_changed", status, origin_device_id=origin_device_id)
    await _broadcast_dnd_event("continuity.state_updated", build_continuity_state(device_id=origin_device_id or None), origin_device_id=origin_device_id)


@dnd_routes.get("/api/dnd/status")
async def handle_dnd_status(request: web.Request) -> web.Response:
    device_id = request.query.get("device_id") or None
    return web.json_response({"ok": True, **evaluate_dnd_state(device_id=device_id)})


@dnd_routes.get("/api/continuity/state")
async def handle_continuity_state(request: web.Request) -> web.Response:
    user_id = request.query.get("user_id") or "default"
    device_id = request.query.get("device_id") or None
    return web.json_response(build_continuity_state(user_id=user_id, device_id=device_id))


@dnd_routes.get("/api/dnd/config")
async def handle_dnd_get_config(_request: web.Request) -> web.Response:
    return web.json_response(
        {
            "ok": True,
            "config": get_dnd_config(),
            "regions": [{"code": r, "label": REGION_LABELS[r]} for r in GERMAN_REGIONS],
        }
    )


@dnd_routes.put("/api/dnd/config")
async def handle_dnd_put_config(request: web.Request) -> web.Response:
    try:
        body: dict[str, Any] = await request.json()
    except ValueError:
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    origin = str(body.pop("origin_device_id", "") or "")
    try:
        cfg = update_dnd_config(body)
    except ValueError as exc:
        return web.json_response({"ok": False, "error": str(exc)}, status=400)
    status = evaluate_dnd_state()
    await _broadcast_mutation(status, origin_device_id=origin, config=cfg)
    return web.json_response({"ok": True, "config": cfg, "status": status})


@dnd_routes.post("/api/dnd/override")
async def handle_dnd_override(request: web.Request) -> web.Response:
    try:
        body: dict[str, Any] = await request.json()
    except ValueError:
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    action = str(body.get("action") or "").strip().lower()
    origin = str(body.get("origin_device_id") or "")
    try:
        status = apply_dnd_override(action, origin_device_id=origin)
    except ValueError as exc:
        return web.json_response({"ok": False, "error": str(exc)}, status=400)
    await _broadcast_mutation(status, origin_device_id=origin)
    return web.json_response({"ok": True, **status})


@dnd_routes.post("/api/dnd/os-sync")
async def handle_dnd_os_sync(request: web.Request) -> web.Response:
    try:
        body: dict[str, Any] = await request.json()
    except ValueError:
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    device_id = str(body.get("device_id") or "unknown")
    desired_active = bool(body.get("active", False))
    cfg = get_dnd_config()
    if not cfg.get("enabled") or not cfg.get("bidirectional_os_sync", True):
        return web.json_response({"ok": True, "ignored": True, **evaluate_dnd_state(device_id=device_id)})
    if device_id in set(cfg.get("opted_out_devices") or []):
        return web.json_response({"ok": True, "ignored": True, "reason": "device_opt_out", **evaluate_dnd_state(device_id=device_id)})
    current = evaluate_dnd_state(device_id=device_id)
    if bool(current["active"]) == desired_active:
        return web.json_response({"ok": True, "unchanged": True, **current})
    if bool(current["schedule_active"]) == desired_active:
        status = apply_dnd_override("clear", origin_device_id=device_id)
    else:
        action = "force_on_until_next" if desired_active else "force_off_until_next"
        status = apply_dnd_override(action, origin_device_id=device_id)
    await _broadcast_mutation(status, origin_device_id=device_id)
    return web.json_response({"ok": True, **status})


@dnd_routes.post("/api/dnd/device-opt-out")
async def handle_dnd_device_opt_out(request: web.Request) -> web.Response:
    try:
        body: dict[str, Any] = await request.json()
    except ValueError:
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    device_id = str(body.get("device_id") or "").strip()
    opted_out = bool(body.get("opted_out", False))
    try:
        cfg = set_device_opt_out(device_id, opted_out)
    except ValueError as exc:
        return web.json_response({"ok": False, "error": str(exc)}, status=400)
    status = evaluate_dnd_state(device_id=device_id)
    await _broadcast_mutation(status, origin_device_id=device_id, config=cfg)
    return web.json_response({"ok": True, "config": cfg, "status": status})


@dnd_routes.get("/api/dnd/digest")
async def handle_dnd_get_digest(request: web.Request) -> web.Response:
    slot_label = str(request.query.get("slot_label") or "preview").strip()
    return web.json_response({"ok": True, **get_focus_digest_preview(slot_label=slot_label)})


@dnd_routes.post("/api/dnd/digest/flush")
async def handle_dnd_flush_digest(request: web.Request) -> web.Response:
    try:
        body: dict[str, Any] = await request.json()
    except ValueError:
        body = {}
    slot_label = str(body.get("slot_label") or "manual").strip()
    origin = str(body.get("origin_device_id") or "")
    digest = flush_focus_digest(slot_label=slot_label)
    await _broadcast_dnd_event("dnd.digest_ready", digest, origin_device_id=origin)
    await _broadcast_dnd_event("continuity.state_updated", build_continuity_state(device_id=origin or None), origin_device_id=origin)
    return web.json_response({"ok": True, **digest})


@dnd_routes.post("/api/dnd/late-night-minutes")
async def handle_dnd_late_night_minutes(request: web.Request) -> web.Response:
    try:
        body: dict[str, Any] = await request.json()
    except ValueError:
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    try:
        minutes = float(body.get("minutes", 0.0))
    except (TypeError, ValueError):
        return web.json_response({"ok": False, "error": "invalid_minutes"}, status=400)
    date_str = str(body.get("date") or "").strip() or None
    origin = str(body.get("origin_device_id") or "")
    res = record_late_night_minutes(minutes, date_str=date_str)
    await _broadcast_dnd_event("continuity.state_updated", build_continuity_state(device_id=origin or None), origin_device_id=origin)
    return web.json_response(res)


@dnd_routes.get("/api/dnd/holidays")
async def handle_dnd_holidays(request: web.Request) -> web.Response:
    raw_year = request.query.get("year")
    try:
        year = int(raw_year) if raw_year else datetime.now().year
    except ValueError:
        return web.json_response({"ok": False, "error": "invalid_year"}, status=400)
    region = normalize_region(request.query.get("region") or get_dnd_config().get("holiday_region", "DE-ALL"))
    return web.json_response(
        {
            "ok": True,
            "year": year,
            "region": region,
            "holidays": list_holidays_json(year, region),
            "regions": [{"code": r, "label": REGION_LABELS[r]} for r in GERMAN_REGIONS],
        }
    )
