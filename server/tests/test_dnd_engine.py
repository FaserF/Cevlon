# SPDX-License-Identifier: GPL-3.0-only
"""Tests for Track B: Focus/DND engine, holiday-eve rules, smart digest, wellbeing synergy & REST bus."""

from __future__ import annotations

import asyncio
from datetime import UTC, date, datetime
from pathlib import Path
from unittest.mock import AsyncMock, patch
from zoneinfo import ZoneInfo

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from server.hermes_hub import dnd_engine, notification_router, notifications, wellbeing_routes
from server.hermes_hub.dnd_digest import reset_repeat_urgency_cache
from server.hermes_hub.dnd_holidays import easter_sunday
from server.hermes_hub.dnd_routes import dnd_routes
from server.hermes_hub.mcp_cevlon_device_tools import DEVICE_TOOL_NAMES, call_device_tool
from server.hermes_hub.routes_routines import generate_automation_rule_fallback

BERLIN = ZoneInfo("Europe/Berlin")


def _berlin_utc(y: int, m: int, d: int, hh: int, mm: int, ss: int = 0) -> datetime:
    return datetime(y, m, d, hh, mm, ss, tzinfo=BERLIN).astimezone(UTC)


@pytest.fixture(autouse=True)
def _isolate_dnd_state(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(dnd_engine, "DND_STATE_FILE", str(tmp_path / "dnd_state.json"))
    monkeypatch.setattr(dnd_engine, "_last_broadcast_active", None)
    monkeypatch.setattr(dnd_engine, "_last_broadcast_reason", None)
    monkeypatch.setattr(notification_router, "PREFS_FILE", str(tmp_path / "prefs.json"))
    monkeypatch.setattr(notification_router, "INBOX_FILE", str(tmp_path / "inbox.json"))
    monkeypatch.setattr(wellbeing_routes, "WELLBEING_FILE", str(tmp_path / "wellbeing.json"))
    wellbeing_routes.reset_wellbeing_state()
    reset_repeat_urgency_cache()


def test_weekday_weekend_boundaries_and_crossover() -> None:
    cfg = {**dnd_engine.DEFAULT_DND_CONFIG, "enabled": True}
    # Wednesday 2026-04-08 (weekday)
    assert dnd_engine.evaluate_dnd_state(cfg, now_utc=_berlin_utc(2026, 4, 8, 22, 29))["active"] is False
    s_on = dnd_engine.evaluate_dnd_state(cfg, now_utc=_berlin_utc(2026, 4, 8, 22, 30))
    assert s_on["active"] is True and s_on["reason"] == "schedule_weekday"
    # Thursday 06:59 still active from Wednesday crossover; 07:00 ends
    assert dnd_engine.evaluate_dnd_state(cfg, now_utc=_berlin_utc(2026, 4, 9, 6, 59))["active"] is True
    assert dnd_engine.evaluate_dnd_state(cfg, now_utc=_berlin_utc(2026, 4, 9, 7, 0))["active"] is False
    # Friday 2026-04-10 (weekend eve -> 23:59..09:00)
    assert dnd_engine.evaluate_dnd_state(cfg, now_utc=_berlin_utc(2026, 4, 10, 23, 58))["active"] is False
    fri_on = dnd_engine.evaluate_dnd_state(cfg, now_utc=_berlin_utc(2026, 4, 10, 23, 59))
    assert fri_on["active"] is True and fri_on["reason"] == "schedule_weekend"
    # Saturday 08:59 active, 09:00 inactive
    assert dnd_engine.evaluate_dnd_state(cfg, now_utc=_berlin_utc(2026, 4, 11, 8, 59))["active"] is True
    assert dnd_engine.evaluate_dnd_state(cfg, now_utc=_berlin_utc(2026, 4, 11, 9, 0))["active"] is False
    # Sunday evening 22:30 -> weekday schedule (Mon is workday)
    assert dnd_engine.evaluate_dnd_state(cfg, now_utc=_berlin_utc(2026, 4, 12, 22, 30))["reason"] == "schedule_weekday"


def test_holiday_eve_rules_easter_monday_and_fronleichnam() -> None:
    easter_2026 = easter_sunday(2026)  # 2026-04-05; Easter Monday = 2026-04-06
    cfg_all = {**dnd_engine.DEFAULT_DND_CONFIG, "enabled": True, "holiday_region": "DE-ALL"}
    # Easter Sunday 23:00 -> holiday-eve weekend window (not yet 23:59)
    es = dnd_engine.evaluate_dnd_state(cfg_all, now_utc=_berlin_utc(easter_2026.year, easter_2026.month, easter_2026.day, 23, 0))
    assert es["active"] is False and es["holiday_tomorrow"] is True and es["active_window"]["today_kind"] == "schedule_holiday_eve"
    assert dnd_engine.evaluate_dnd_state(cfg_all, now_utc=_berlin_utc(2026, 4, 6, 8, 30))["active"] is True

    # Fronleichnam 2026 = 2026-06-04 (Thursday); eve = Wednesday 2026-06-03
    cfg_by = {**dnd_engine.DEFAULT_DND_CONFIG, "enabled": True, "holiday_region": "DE-BY"}
    wed_eve = _berlin_utc(2026, 6, 3, 23, 0)
    st_by = dnd_engine.evaluate_dnd_state(cfg_by, now_utc=wed_eve)
    st_all = dnd_engine.evaluate_dnd_state(cfg_all, now_utc=wed_eve)
    assert st_by["active"] is False and st_by["holiday_tomorrow"] is True and st_by["active_window"]["today_kind"] == "schedule_holiday_eve"
    assert st_all["active"] is True and st_all["holiday_tomorrow"] is False and st_all["reason"] == "schedule_weekday"


def test_wind_down_and_calm_signals() -> None:
    cfg = {**dnd_engine.DEFAULT_DND_CONFIG, "enabled": True, "wind_down_minutes": 30, "focus_mode": "sleep"}
    st_before = dnd_engine.evaluate_dnd_state(cfg, now_utc=_berlin_utc(2026, 4, 8, 21, 59))
    assert st_before["in_wind_down"] is False and st_before["minutes_until_start"] == 31
    assert st_before["calm_home_active"] is False and st_before["visual_calm_active"] is False

    st_wd = dnd_engine.evaluate_dnd_state(cfg, now_utc=_berlin_utc(2026, 4, 8, 22, 0))
    assert st_wd["in_wind_down"] is True and st_wd["minutes_until_start"] == 30
    assert st_wd["calm_home_active"] is True and st_wd["visual_calm_active"] is True

    st_act = dnd_engine.evaluate_dnd_state(cfg, now_utc=_berlin_utc(2026, 4, 8, 22, 30))
    assert st_act["active"] is True and st_act["in_wind_down"] is False and st_act["focus_mode"] == "sleep"
    assert "Sleeping" in st_act["comms_auto_hint"]


def test_overrides_expiration_and_monotonic_seq() -> None:
    dnd_engine.update_dnd_config({"enabled": True, "focus_mode": "work"})
    s0 = dnd_engine.evaluate_dnd_state()
    assert s0["seq"] == 1

    base = _berlin_utc(2026, 4, 8, 14, 0)
    s_on = dnd_engine.apply_dnd_override("on_1h", origin_device_id="pixel", now_utc=base)
    assert s_on["active"] is True and s_on["reason"] == "manual_on_1h" and s_on["seq"] == 2
    # Expires after 60m
    s_exp = dnd_engine.evaluate_dnd_state(now_utc=_berlin_utc(2026, 4, 8, 15, 1))
    assert s_exp["active"] is False and s_exp["override"] is None

    # Night pause_30m expires back into active schedule
    night = _berlin_utc(2026, 4, 8, 23, 0)
    s_pause = dnd_engine.apply_dnd_override("pause_30m", origin_device_id="tv", now_utc=night)
    assert s_pause["active"] is False and s_pause["seq"] == 3
    assert dnd_engine.evaluate_dnd_state(now_utc=_berlin_utc(2026, 4, 8, 23, 31))["active"] is True

    # until_next, on, off, clear
    s_un = dnd_engine.apply_dnd_override("until_next", now_utc=base)
    assert s_un["active"] is True and s_un["seq"] == 4
    s_on_m = dnd_engine.apply_dnd_override("on", now_utc=base)
    assert s_on_m["active"] is True and s_on_m["seq"] == 5
    s_off_m = dnd_engine.apply_dnd_override("off", now_utc=base)
    assert s_off_m["active"] is False and s_off_m["seq"] == 6
    s_clr = dnd_engine.apply_dnd_override("clear", now_utc=base)
    assert s_clr["override"] is None and s_clr["seq"] == 7

    dnd_engine.set_device_opt_out("tv-living", True)
    assert dnd_engine.evaluate_dnd_state(device_id="tv-living", now_utc=night)["active"] is False
    assert dnd_engine.evaluate_dnd_state()["seq"] == 8


def test_repeat_urgency_breakthrough_and_policy() -> None:
    dnd_engine.update_dnd_config({"enabled": True, "repeat_urgency_breakthrough": True, "repeat_urgency_window_sec": 180})
    t0 = _berlin_utc(2026, 4, 8, 23, 0)
    p1 = notifications.evaluate_interruption_policy(priority=2, category="chat", now_utc=t0, source_key="Mom-Phone")
    assert p1["deliver_now"] is False and p1["repeat_urgent"] is False
    t1 = _berlin_utc(2026, 4, 8, 23, 2)
    p2 = notifications.evaluate_interruption_policy(priority=2, category="chat", now_utc=t1, source_key="mom-phone")
    assert p2["deliver_now"] is True and p2["repeat_urgent"] is True and p2["reason"] == "repeat_urgency"
    # Outside 3m window resets
    reset_repeat_urgency_cache()
    assert dnd_engine.check_repeat_urgency("alice", now_ts=1000.0) is False
    assert dnd_engine.check_repeat_urgency("alice", now_ts=1200.0) is False
    assert dnd_engine.check_repeat_urgency("alice", now_ts=1300.0) is True


def test_smart_digest_grouping_20h_slot_and_focus_end_flush() -> None:
    dnd_engine.update_dnd_config({"enabled": True, "scheduled_summary_enabled": True, "scheduled_summary_times": ["20:00"]})
    dnd_engine.enqueue_focus_digest({"app": "WhatsApp", "category": "chat", "title": "Msg 1", "priority": 2, "created_at": 100})
    dnd_engine.enqueue_focus_digest({"app": "WhatsApp", "category": "chat", "title": "Msg 1", "priority": 2, "created_at": 101})  # dedup
    dnd_engine.enqueue_focus_digest({"app": "Clock", "category": "alarm", "title": "In 10m", "replace_key": "alarm_1", "priority": 3, "created_at": 101})
    dnd_engine.enqueue_focus_digest({"app": "Clock", "category": "alarm", "title": "In 9m", "replace_key": "alarm_1", "priority": 3, "created_at": 102})
    dnd_engine.enqueue_focus_digest({"app": "Mail", "category": "email", "title": "Invoice due", "priority": 4, "created_at": 103})
    preview = dnd_engine.get_focus_digest_preview(slot_label="20:00")
    assert preview["total_count"] == 4 and preview["group_count"] == 3
    assert preview["slot_title"] == "Summary (20:00)"
    assert preview["highlights"][0]["title"] == "Invoice due"
    assert "Invoice due" in preview["summary"]
    focus_preview = dnd_engine.get_focus_digest_preview(slot_label="focus_end")
    assert focus_preview["slot_title"] == "Focus Summary"
    assert "focus_end" not in focus_preview["headline"]

    broadcasts: list[tuple[str, dict]] = []

    async def _fake_broadcast(ev: str, payload: dict, origin_device_id: str = "") -> None:
        broadcasts.append((ev, payload))

    async def _run() -> None:
        with patch.object(dnd_engine, "_broadcast_dnd_event", side_effect=_fake_broadcast):
            res_20 = await dnd_engine.run_dnd_watcher_tick(now_utc=_berlin_utc(2026, 4, 8, 20, 0, 15))
            assert "dnd.digest_ready" in res_20["events"]
            assert dnd_engine.get_focus_digest_preview()["total_count"] == 0
            # Re-tick within same minute does not duplicate
            dnd_engine.enqueue_focus_digest({"app": "News", "title": "Evening", "priority": 2})
            res_20b = await dnd_engine.run_dnd_watcher_tick(now_utc=_berlin_utc(2026, 4, 8, 20, 0, 45))
            assert "dnd.digest_ready" not in res_20b["events"]
            # Focus transition True -> False flushes queued items
            res_on = await dnd_engine.run_dnd_watcher_tick(now_utc=_berlin_utc(2026, 4, 8, 23, 0))
            assert res_on["status"]["active"] is True
            res_off = await dnd_engine.run_dnd_watcher_tick(now_utc=_berlin_utc(2026, 4, 9, 7, 1))
            assert "dnd.state_changed" in res_off["events"] and "dnd.digest_ready" in res_off["events"]

    asyncio.run(_run())


def test_wellbeing_synergy_and_notification_router() -> None:
    dnd_engine.update_dnd_config({"enabled": True, "suppress_wellbeing_during_dnd": True, "scheduled_summary_enabled": True})
    dnd_engine.apply_dnd_override("on")
    dnd_engine.record_late_night_minutes(18.5)
    snap = wellbeing_routes.build_wellbeing_snapshot("u1")
    assert snap["suppressed"] is True and "dnd" in snap["suppression_reasons"]
    assert snap["late_night_dnd_minutes"] == 18.5

    async def _run_router() -> None:
        with patch.object(notification_router, "publish_sync_event", new=AsyncMock()):
            res = await notification_router.route_user_notification(
                user_id="u1", title="Digest Item", body="Queued", category="general", priority=2, source_key="news:1"
            )
            assert res["ok"] is True and res["notification"]["delivery_mode"] == "digest_scheduled"
            res_urg = await notification_router.route_user_notification(
                user_id="u1", title="Doorbell", body="Ring", category="security", priority=5, source_key="sec:1"
            )
            assert res_urg["notification"]["delivery_mode"] == "immediate"

    asyncio.run(_run_router())
    assert dnd_engine.get_focus_digest_preview()["total_count"] == 1


def test_routines_mcp_and_rest_endpoints() -> None:
    rule = generate_automation_rule_fallback("When focus starts during DND turn off DND later")
    assert rule["triggers"][0]["t"] == "dnd_state"
    assert any(c["t"] == "dnd_active" for c in rule["conditions"])
    assert any(a["t"] == "dnd_control" for a in rule["actions"])
    assert {"cevlon_dnd_status", "cevlon_dnd_control"}.issubset(DEVICE_TOOL_NAMES)

    async def _run_http() -> None:
        app = web.Application()
        app.add_routes(dnd_routes)
        with patch.object(dnd_engine, "_broadcast_dnd_event", new=AsyncMock()):
            async with TestClient(TestServer(app)) as cli:
                r_cfg = await cli.put("/api/dnd/config", json={"enabled": True, "focus_mode": "work", "scheduled_summary_enabled": True, "scheduled_summary_times": ["20:00"]})
                assert r_cfg.status == 200 and (await r_cfg.json())["config"]["focus_mode"] == "work"

                r_bad = await cli.put("/api/dnd/config", json={"focus_mode": "invalid"})
                assert r_bad.status == 400

                r_ov = await cli.post("/api/dnd/override", json={"action": "on", "origin_device_id": "phone-1"})
                assert r_ov.status == 200 and (await r_ov.json())["active"] is True

                r_sync = await cli.post("/api/dnd/os-sync", json={"device_id": "phone-1", "active": False})
                assert r_sync.status == 200 and (await r_sync.json())["active"] is False

                r_cont = await cli.get("/api/continuity/state?user_id=alice")
                assert r_cont.status == 200
                cont = await r_cont.json()
                assert cont["ok"] is True and cont["seq"] >= 3 and cont["scheduled_summary_times"] == ["20:00"]

                r_ln = await cli.post("/api/dnd/late-night-minutes", json={"minutes": 12.5, "date": date.today().isoformat()})
                assert r_ln.status == 200 and (await r_ln.json())["minutes"] == 12.5

                dnd_engine.enqueue_focus_digest({"app": "Slack", "title": "Ping", "priority": 3})
                r_dg = await cli.get("/api/dnd/digest")
                assert r_dg.status == 200 and (await r_dg.json())["total_count"] == 1
                r_fl = await cli.post("/api/dnd/digest/flush", json={"slot_label": "manual"})
                assert r_fl.status == 200 and (await r_fl.json())["flushed_count"] == 1

                r_hol = await cli.get("/api/dnd/holidays?year=2026&region=DE-BY")
                assert r_hol.status == 200 and any(h["name"] == "Fronleichnam" for h in (await r_hol.json())["holidays"])

                mcp_st = await call_device_tool("cevlon_dnd_status", {})
                assert mcp_st["ok"] is True and "continuity" in mcp_st
                mcp_ct = await call_device_tool("cevlon_dnd_control", {"action": "on_1h"})
                assert mcp_ct["ok"] is True and mcp_ct["active"] is True

    asyncio.run(_run_http())
