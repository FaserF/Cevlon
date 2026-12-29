# SPDX-License-Identifier: GPL-3.0-only
"""Persistence and validation tests for Tier 2 & Tier 3 core_system plugins."""

from __future__ import annotations

import json
from pathlib import Path
from types import SimpleNamespace

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from server.hermes_hub.system_plugins_tier2 import dispatch_tier2_action, read_tier2_state
from server.hermes_hub.system_plugins_tier3 import TIER3_SLUGS, dispatch_tier3_action, read_tier3_state
from server.media_hub.auth import AuthPrincipal
from server.media_hub.routes_plugins_unified import build_unified_plugins_router


def test_tier2_atomic_json_persistence(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DATA_DIR", str(tmp_path))
    state_file = tmp_path / "system_plugins_state.json"

    assert dispatch_tier2_action("profiles", "profiles.switch", {"profile_id": "kids"}).status == 200
    assert dispatch_tier2_action("weather", "weather.set_location", {"location": "Munich"}).status == 200
    assert dispatch_tier2_action("phone-link", "phone_link.pair", {"device_id": "pixel-9"}).status == 200
    assert (
        dispatch_tier2_action("oidc-account-sync", "oidc_sync.link", {"provider": "ha", "subject": "u-1"}).status
        == 200
    )
    assert dispatch_tier2_action("tv-studio", "tv_studio.update_layout", {"columns": 6, "show_hero": False}).status == 200
    assert dispatch_tier2_action("tv-studio", "tv_studio.update_layout", {"columns": 99}).status == 400

    assert state_file.is_file()
    raw = json.loads(state_file.read_text(encoding="utf-8"))
    assert raw["active_profile_id"] == "kids"
    assert raw["weather"]["location"] == "Munich"
    assert raw["phone_link_paired"][0]["device_id"] == "pixel-9"
    assert raw["oidc_accounts"][0]["provider"] == "ha"
    assert raw["tv_studio_layout"]["columns"] == 6
    assert raw["tv_studio_layout"]["show_hero"] is False

    assert read_tier2_state("profiles")["entities"]["binary_sensor.cevlon_kids_mode_active"] is True
    assert read_tier2_state("tv-studio")["layout"]["columns"] == 6


def test_tier3_atomic_json_persistence_and_validation(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DATA_DIR", str(tmp_path))

    assert dispatch_tier3_action("scrum-board", "scrum.create_task", {}).status == 400
    t_res = dispatch_tier3_action("scrum-board", "scrum.create_task", {"title": "Ship v13"})
    assert t_res.status == 200
    task_id = json.loads(t_res.text)["task"]["task_id"]
    assert dispatch_tier3_action("scrum-board", "scrum.move_task", {"task_id": task_id, "status": "doing"}).status == 200
    assert dispatch_tier3_action("scrum-board", "scrum.complete_task", {"task_id": task_id}).status == 200
    assert read_tier3_state("scrum-board")["entities"]["sensor.cevlon_scrum_open_tasks"] == 0

    tm_res = dispatch_tier3_action("timers-alarms", "timers.start", {"label": "Tea", "duration_seconds": 180})
    assert tm_res.status == 200
    timer_id = json.loads(tm_res.text)["timer"]["timer_id"]
    assert dispatch_tier3_action("timers-alarms", "timers.start", {"label": "Bad", "duration_seconds": 0}).status == 400
    assert dispatch_tier3_action("timers-alarms", "alarms.set", {"label": "Wake", "time_hhmm": "07:30"}).status == 200
    assert dispatch_tier3_action("timers-alarms", "alarms.set", {"label": "Bad", "time_hhmm": "730"}).status == 400
    assert read_tier3_state("timers-alarms")["entities"]["sensor.cevlon_active_timers"] == 1
    assert dispatch_tier3_action("timers-alarms", "timers.cancel", {"timer_id": timer_id}).status == 200
    assert read_tier3_state("timers-alarms")["entities"]["sensor.cevlon_active_timers"] == 0

    assert dispatch_tier3_action("device-mesh", "mesh.register_peer", {"peer_id": "tv-1", "name": "Living TV"}).status == 200
    assert dispatch_tier3_action("device-mesh", "mesh.heartbeat", {"peer_id": "tv-1"}).status == 200
    assert dispatch_tier3_action("device-mesh", "mesh.remove_peer", {"peer_id": "missing"}).status == 404
    assert read_tier3_state("device-mesh")["entities"]["sensor.cevlon_mesh_peers"] == 1

    s_res = dispatch_tier3_action("shared-sessions", "sessions.create_invite", {"title": "Party"})
    assert s_res.status == 200
    sid = json.loads(s_res.text)["session"]["session_id"]
    assert read_tier3_state("shared-sessions")["entities"]["sensor.cevlon_shared_sessions_active"] == 1
    assert dispatch_tier3_action("shared-sessions", "sessions.revoke", {"session_id": sid}).status == 200

    assert dispatch_tier3_action("radio-lyrics", "radio.add_favorite", {"station_id": "r1", "name": "Ambient"}).status == 200
    assert dispatch_tier3_action("radio-lyrics", "lyrics.set_provider", {"provider": "builtin"}).status == 200
    assert dispatch_tier3_action("radio-lyrics", "lyrics.set_provider", {"provider": "invalid"}).status == 400
    assert read_tier3_state("radio-lyrics")["entities"]["sensor.cevlon_lyrics_provider"] == "builtin"

    assert dispatch_tier3_action("companion-adb", "adb.pair_device", {"device_id": "adb-1"}).status == 200
    assert dispatch_tier3_action("companion-adb", "adb.send_key", {"device_id": "adb-1", "keycode": "HOME"}).status == 200
    assert dispatch_tier3_action("companion-adb", "adb.send_key", {"device_id": "unknown", "keycode": "HOME"}).status == 404
    assert dispatch_tier3_action("companion-adb", "adb.unpair_device", {"device_id": "adb-1"}).status == 200
    assert dispatch_tier3_action("companion-adb", "unknown.action", {}).status == 404


def test_api_exposes_all_tier3_plugins(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DATA_DIR", str(tmp_path))

    def _get_user() -> AuthPrincipal:
        return AuthPrincipal(user_id="owner", role="owner", provider="test")

    app = FastAPI()
    app.include_router(
        build_unified_plugins_router(SimpleNamespace(extensions=None, ws_bus=None), _get_user, _get_user, tmp_path)
    )
    client = TestClient(app)
    data = client.get("/api/v1/plugins").json()
    slugs = {p["slug"] for p in data["plugins"]}
    assert TIER3_SLUGS <= slugs
    for slug in TIER3_SLUGS:
        resp = client.get(f"/api/v1/plugins/{slug}/state")
        assert resp.status_code == 200
        assert resp.json()["state"]["slug"] == slug
    thm = client.post("/api/v1/plugins/themes/actions/theme.set", json={"theme_id": "warm"})
    assert thm.status_code == 200
    saved = json.loads((tmp_path / "system_plugins_state.json").read_text(encoding="utf-8"))
    assert saved["active_theme"] == "warm"


def test_settings_features_persists_across_reload(tmp_path: Path) -> None:
    from server.media_hub.routes_settings import build_settings_router, load_runtime_settings

    def _admin() -> AuthPrincipal:
        return AuthPrincipal(user_id="owner", role="owner", provider="test")

    state = SimpleNamespace(
        data_dir=tmp_path,
        ui_prefs=load_runtime_settings(tmp_path, {}),
        allow_guest_mode=False,
        novnc_enabled=True,
        public_url="",
        db=SimpleNamespace(backend="sqlite"),
        cache=SimpleNamespace(max_mb=512, ttl_days=30),
        allowed_spotify_accounts=[],
        allowed_youtube_accounts=[],
    )
    app = FastAPI()
    app.include_router(build_settings_router(state, _admin, _admin))
    client = TestClient(app)

    resp = client.post("/api/v1/settings/features", json={"feature": "tv_preview", "enabled": True})
    assert resp.status_code == 200
    assert resp.json()["features"]["tv_preview"] is True

    reloaded = load_runtime_settings(tmp_path, {})
    assert reloaded["features"]["tv_preview"] is True
