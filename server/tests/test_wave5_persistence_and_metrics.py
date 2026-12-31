# SPDX-License-Identifier: GPL-3.0-only
"""Wave 5 tests: persistent stores, exclusive apps auth, real omni_hud metrics, and agy fallback."""

from __future__ import annotations

from unittest.mock import AsyncMock, patch

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from server.hermes_hub import (
    agy_routes,
    auth,
    exclusive_apps_mesh,
    mobile_link,
    omni_hud,
    redroid_notifications,
    timers,
    voice_oversight,
)


@pytest.mark.asyncio
async def test_exclusive_apps_mesh_requires_auth_and_persists(tmp_path, monkeypatch):
    reg_file = tmp_path / "exclusive_apps.json"
    monkeypatch.setattr(exclusive_apps_mesh, "REGISTRY_FILE", str(reg_file))
    monkeypatch.setattr(exclusive_apps_mesh, "_LOADED_PATH", None)
    monkeypatch.setattr(auth, "ALLOWED_USERS", {"42"})
    cookies = {auth.COOKIE: auth.make_session("42")}

    app = web.Application()
    exclusive_apps_mesh.register_exclusive_apps_routes(app)

    async with TestClient(TestServer(app)) as client:
        r_unauth_get = await client.get("/api/v1/mesh/exclusive-apps")
        assert r_unauth_get.status == 401
        r_unauth_post = await client.post("/api/v1/mesh/exclusive-apps", json={"device_id": "pc1", "apps": []})
        assert r_unauth_post.status == 401

        r_post = await client.post(
            "/api/v1/mesh/exclusive-apps",
            json={"device_id": "pc1", "device_name": "Workstation", "apps": [{"id": "gimp"}]},
            cookies=cookies,
        )
        assert r_post.status == 200

        # Simulate process restart
        exclusive_apps_mesh._REGISTRY.clear()
        exclusive_apps_mesh._LOADED_PATH = None

        r_get = await client.get("/api/v1/mesh/exclusive-apps", cookies=cookies)
        assert r_get.status == 200
        devices = (await r_get.json())["devices"]
        assert len(devices) == 1
        assert devices[0]["device_id"] == "pc1"


def test_redroid_rules_persist_across_reload(tmp_path, monkeypatch):
    rules_file = tmp_path / "redroid_rules.json"
    monkeypatch.setattr(redroid_notifications, "RULES_FILE", str(rules_file))
    monkeypatch.setattr(redroid_notifications, "_RULES_LOADED_PATH", None)

    redroid_notifications.set_redroid_app_rule("com.example.noisy", "mute")
    redroid_notifications._REDROID_APP_RULES.clear()
    redroid_notifications._RULES_LOADED_PATH = None

    assert redroid_notifications.is_redroid_app_allowed("com.example.noisy") is False
    assert redroid_notifications.get_redroid_app_rules()["com.example.noisy"] == "mute"


@pytest.mark.asyncio
async def test_timers_persist_and_reload(tmp_path, monkeypatch):
    timers_file = tmp_path / "timers.json"
    monkeypatch.setattr(timers, "TIMERS_FILE", str(timers_file))
    monkeypatch.setattr(timers, "_TIMERS_LOADED_PATH", None)
    timers._ACTIVE_TIMERS.clear()

    rec = timers.schedule_cross_device_timer(seconds=300, label="Tea")
    tid = rec["id"]
    task = timers._TIMER_TASKS.pop(tid, None)
    if task:
        task.cancel()

    timers._ACTIVE_TIMERS.clear()
    timers._TIMERS_LOADED_PATH = None
    timers.load_timers_from_disk()
    assert tid in timers._ACTIVE_TIMERS
    assert timers._ACTIVE_TIMERS[tid]["label"] == "Tea"


@pytest.mark.asyncio
async def test_voice_oversight_persists_pending_and_history(tmp_path, monkeypatch):
    state_file = tmp_path / "oversight.json"
    monkeypatch.setattr(voice_oversight, "OVERSIGHT_FILE", str(state_file))
    monkeypatch.setattr(voice_oversight, "_OVERSIGHT_LOADED_PATH", None)

    entry = voice_oversight.register_pending_approval("test", "Confirm deploy", approval_id="appr_1")
    assert entry["id"] == "appr_1"

    voice_oversight._PENDING_APPROVALS.clear()
    voice_oversight._OVERSIGHT_LOADED_PATH = None
    pending = voice_oversight.get_pending_approvals()
    assert len(pending) == 1
    assert pending[0]["id"] == "appr_1"

    with patch.object(voice_oversight, "fire_plugin_webhook"):
        res = await voice_oversight.resolve_approval("appr_1", "approve")
    assert res["ok"] is True

    voice_oversight._RESOLVED_HISTORY.clear()
    voice_oversight._OVERSIGHT_LOADED_PATH = None
    voice_oversight.load_oversight_state()
    assert len(voice_oversight._RESOLVED_HISTORY) == 1
    assert voice_oversight._RESOLVED_HISTORY[0]["status"] == "approved"


def test_mobile_link_approved_sessions_persist(tmp_path, monkeypatch):
    sess_file = tmp_path / "approved_sessions.json"
    monkeypatch.setattr(mobile_link, "APPROVED_SESSIONS_FILE", str(sess_file))
    monkeypatch.setattr(mobile_link, "_SESSIONS_LOADED_PATH", None)

    mobile_link.approve_session("sess-xyz")
    mobile_link._APPROVED_SESSIONS.clear()
    mobile_link._SESSIONS_LOADED_PATH = None
    assert mobile_link.is_session_approved("sess-xyz") is True


@pytest.mark.asyncio
async def test_omni_hud_uses_real_zero_and_none_when_unavailable():
    with (
        patch.object(omni_hud, "collect_raw_topology", AsyncMock(return_value={})),
        patch.object(omni_hud, "get_pg_pool", return_value=None),
        patch.object(omni_hud, "get_all_devices", return_value=[]),
        patch.object(omni_hud, "get_recent_logs", return_value=[]),
        patch.dict(omni_hud._metrics, {}, clear=True),
    ):
        snap = await omni_hud.build_omni_hud_snapshot()

    llmops = snap["llmops"]
    assert llmops["rag_chunks"] == 0
    assert llmops["rag_latency_ms"] is None
    assert llmops["mcp_total_servers"] == 0
    assert llmops["mcp_connected_servers"] == 0
    assert llmops["mcp_total_tools"] == 0
    assert llmops["containers_running"] == 0
    assert all(c["tok_s"] is None for c in llmops["cascades"])
    assert all(c["latency_ms"] is None for c in llmops["cascades"])
    assert snap["kpis"]["requests_per_sec"] == 0.0
    assert snap["kpis"]["token_burn_rate"] == 0.0


@pytest.mark.asyncio
async def test_agy_routes_update_cli_unconfigured_falls_back_or_returns_503(monkeypatch):
    monkeypatch.setitem(agy_routes.NODE_STATUS_URLS, "oracle", "")
    app = web.Application()
    app.router.add_routes(agy_routes.agy_routes)

    async with TestClient(TestServer(app)) as client:
        with patch.object(agy_routes, "delegate_node_action", AsyncMock(return_value=None)):
            r503 = await client.post("/api/agy/nodes/oracle/update-cli")
            assert r503.status == 503
            body = await r503.json()
            assert body["error"] == "node_status_url_unconfigured"

        delegated_resp = web.json_response({"ok": True, "delegated": True})
        with patch.object(agy_routes, "delegate_node_action", AsyncMock(return_value=delegated_resp)):
            r200 = await client.post("/api/agy/nodes/oracle/restart")
            assert r200.status == 200
            assert (await r200.json())["delegated"] is True
