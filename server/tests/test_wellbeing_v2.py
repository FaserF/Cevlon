# SPDX-License-Identifier: GPL-3.0-only
"""Tests for Wellbeing & Eye Care v2: migration, ack isolation, overrides, cinema pause, analytics."""

from __future__ import annotations

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from server.hermes_hub import wellbeing_models, wellbeing_routes


@pytest.fixture
def isolated_wellbeing(tmp_path, monkeypatch):
    monkeypatch.setattr(wellbeing_routes, "WELLBEING_FILE", str(tmp_path / "wellbeing_state.json"))
    monkeypatch.setattr(wellbeing_models, "WELLBEING_HISTORY_FILE", str(tmp_path / "wellbeing_history.json"))
    wellbeing_routes.reset_wellbeing_state()
    yield
    wellbeing_routes.reset_wellbeing_state()


def _make_app(monkeypatch) -> web.Application:
    monkeypatch.setattr(wellbeing_routes, "request_user", lambda req: "owner")
    app = web.Application()
    app.add_routes(wellbeing_routes.wellbeing_routes)
    return app


def test_v1_migration_clamps_nagging_to_calm():
    raw_v1 = {
        "config": {
            "preset": "balanced",
            "enabled": True,
            "thresholds_min": {"stand_up": 40, "eye_care_20_20_20": 25},
            "max_tier": "nagging",
        },
        "screen_minutes_by_device": {"d1": {"platform": "phone", "minutes": 50}},
    }
    migrated = wellbeing_models.migrate_user_record(raw_v1)
    assert migrated["config"]["schema_version"] == 2
    assert migrated["config"]["max_tier"] == "standard"
    assert migrated["config"]["reminders"]["stand_up"]["interval_min"] == 40
    assert migrated["config"]["reminders"]["eye_care_20_20_20"]["escalate_opt_in"] is False


def test_escalation_respects_calm_opt_in():
    assert wellbeing_routes.compute_escalation_tier(100, 20, step_minutes=10, max_tier="critical_overlay", escalate_opt_in=False) == "standard"
    assert wellbeing_routes.compute_escalation_tier(100, 20, step_minutes=10, max_tier="critical_overlay", escalate_opt_in=True) == "critical_overlay"


@pytest.mark.asyncio
async def test_ack_isolation_overrides_preset_cinema_and_analytics(isolated_wellbeing, monkeypatch):
    app = _make_app(monkeypatch)
    async with TestClient(TestServer(app)) as client:
        # Fresh default is opt-in (off)
        st = await (await client.get("/api/v1/wellbeing/state")).json()
        assert st["config"]["enabled"] is False
        assert st["config"]["preset"] == "off"

        # 1-click calm defaults preset
        st = await (await client.post("/api/v1/wellbeing/preset", json={"preset": "calm_defaults"})).json()
        assert st["config"]["preset"] == "relaxed"
        assert st["config"]["enabled"] is True
        assert st["config"]["circadian"]["enabled"] is True

        # Device-class override for TV
        await client.patch(
            "/api/v1/wellbeing/config",
            json={"device_overrides": {"tv": {"reminders": {"stand_up": {"interval_min": 120}}}}},
        )
        tv_st = await (await client.get("/api/v1/wellbeing/state?platform=tv")).json()
        phone_st = await (await client.get("/api/v1/wellbeing/state?platform=phone")).json()
        assert tv_st["effective_config"]["reminders"]["stand_up"]["interval_min"] == 120
        assert phone_st["effective_config"]["reminders"]["stand_up"]["interval_min"] == 60

        # Heartbeat merges across devices & records analytics
        await client.post("/api/v1/wellbeing/heartbeat", json={"device_id": "p1", "platform": "phone", "active_minutes_delta": 35})
        hb = await (await client.post("/api/v1/wellbeing/heartbeat", json={"device_id": "d1", "platform": "windows", "active_minutes_delta": 30})).json()
        assert hb["total_screen_minutes"] == 65.0
        assert hb["by_platform"]["phone"] == 35.0
        assert hb["by_platform"]["desktop"] == 30.0
        assert hb["reminders"]["eye_care_20_20_20"]["due"] is True
        assert hb["reminders"]["stand_up"]["due"] is True

        # Acking eye_care_20_20_20 resets ONLY eye_care_20_20_20, preserving total & stand_up!
        ack = await (await client.post("/api/v1/wellbeing/ack", json={"kind": "eye_care_20_20_20"})).json()
        assert ack["total_screen_minutes"] == 65.0
        assert ack["reminders"]["eye_care_20_20_20"]["active_minutes"] == 0.0
        assert ack["reminders"]["stand_up"]["active_minutes"] == 65.0
        assert ack["reminders"]["stand_up"]["due"] is True

        # Snooze with legacy alias snooze_minutes
        sn = await (await client.post("/api/v1/wellbeing/snooze", json={"kind": "stand_up", "snooze_minutes": 15})).json()
        assert sn["reminders"]["stand_up"]["snoozed"] is True
        assert sn["reminders"]["stand_up"]["due"] is False

        # Cross-device Cinema Pause
        cp = await (await client.post("/api/v1/wellbeing/cinema-pause", json={"active": True, "minutes": 120})).json()
        assert cp["cinema_paused"] is True
        assert cp["suppressed"] is True

        # 30d Analytics & Reset
        an = await (await client.get("/api/v1/wellbeing/analytics")).json()
        assert an["today"]["total_minutes"] == 65.0
        assert an["today"]["breaks_acked"] == 1
        assert an["today"]["breaks_snoozed"] == 1
        rs = await (await client.post("/api/v1/wellbeing/analytics/reset")).json()
        assert rs["total_30d_minutes"] == 0.0
