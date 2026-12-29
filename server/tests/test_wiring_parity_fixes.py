# SPDX-License-Identifier: GPL-3.0-only
"""Tests for Workstream A wiring, CRUD, Relay Hub, AGY sessions, and capability parity."""

from __future__ import annotations

import json
from pathlib import Path
from types import SimpleNamespace

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from fastapi import FastAPI
from fastapi.testclient import TestClient as FastApiTestClient
from server.config import get_feature_flags
from server.hermes_hub import agy_sessions_routes as agy_sess_mod
from server.hermes_hub import auth as hub_auth
from server.hermes_hub.instance_config import detect_capabilities
from server.hermes_hub.routes_relay import relay_routes, reset_relay_hub
from server.security_utils import is_internal_private_ip, is_trusted_proxy_ip
from server.switchcraft import build_switchcraft_router
from server.switchcraft.storage import SwitchCraftStore


def _make_switchcraft_client(tmp_path: Path) -> FastApiTestClient:
    app = FastAPI()
    state = SimpleNamespace(
        data_dir=str(tmp_path),
        options={"switchcraft_enabled": True},
        ui_prefs={},
        switchcraft_store=SwitchCraftStore(tmp_path / "switchcraft"),
    )
    app.include_router(build_switchcraft_router(state=state))
    return FastApiTestClient(app)


def test_switchcraft_crud_library_stacks_history_and_clear(tmp_path: Path) -> None:
    client = _make_switchcraft_client(tmp_path)

    # Library CRUD
    lib_create = client.post("/api/v1/switchcraft/library", json={"name": "7-Zip", "app_id": "7zip.7zip"})
    assert lib_create.status_code == 201
    lib_id = lib_create.json()["item"]["id"]
    assert len(client.get("/api/v1/switchcraft/library").json()["items"]) == 1
    assert client.put(f"/api/v1/switchcraft/library/{lib_id}", json={"name": "7-Zip Updated"}).status_code == 200
    assert client.delete(f"/api/v1/switchcraft/library/{lib_id}").status_code == 200
    assert client.delete(f"/api/v1/switchcraft/library/{lib_id}").status_code == 404

    # Stacks CRUD + deploy supporting app_ids
    stack_create = client.post(
        "/api/v1/switchcraft/stacks",
        json={"name": "Core", "description": "Desktop base", "app_ids": ["7zip.7zip", "Git.Git"]},
    )
    assert stack_create.status_code == 201
    stack_id = stack_create.json()["item"]["id"]
    assert len(client.get("/api/v1/switchcraft/stacks").json()["items"]) == 1

    dep = client.post(f"/api/v1/switchcraft/stacks/{stack_id}/deploy", json={"mode": "script"})
    assert dep.status_code == 200
    assert "7zip.7zip" in dep.json()["script"] and "Git.Git" in dep.json()["script"]

    assert client.delete(f"/api/v1/switchcraft/stacks/{stack_id}").status_code == 200
    assert client.delete(f"/api/v1/switchcraft/stacks/{stack_id}").status_code == 404

    # History CSV + single delete + clear all (previously broken by store.clear_items bug)
    h1 = client.post("/api/v1/switchcraft/history", json={"kind": "analyze", "file_name": "a.exe"})
    h2 = client.post("/api/v1/switchcraft/history", json={"kind": "analyze", "file_name": "b.exe"})
    assert h1.status_code == 201 and h2.status_code == 201
    h1_id = h1.json()["item"]["id"]

    csv_resp = client.get("/api/v1/switchcraft/history/export.csv")
    assert csv_resp.status_code == 200 and "a.exe" in csv_resp.text

    assert client.delete(f"/api/v1/switchcraft/history/{h1_id}").status_code == 200
    cleared = client.delete("/api/v1/switchcraft/history")
    assert cleared.status_code == 200
    assert cleared.json()["ok"] is True and cleared.json()["removed"] == 2
    assert client.get("/api/v1/switchcraft/history").json()["items"] == []


@pytest.mark.asyncio
async def test_relay_hub_publish_state_and_ws_broadcast(monkeypatch: pytest.MonkeyPatch) -> None:
    reset_relay_hub()
    monkeypatch.setattr(hub_auth, "HERMES_KEY", "test-secret")
    app = web.Application(middlewares=[hub_auth.auth_middleware])
    app.add_routes(relay_routes)

    async with TestClient(TestServer(app)) as client:
        # Auth required
        unauth = await client.get("/api/v1/relay/state")
        assert unauth.status == 401

        headers = {"Authorization": "Bearer test-secret"}
        async with client.ws_connect("/api/v1/relay/ws", headers=headers) as ws:
            pub = await client.post(
                "/api/v1/relay/publish",
                headers=headers,
                json={"topic": "homeassistant/synergy/messaging/inbox_sync", "payload": json.dumps({"ok": True})},
            )
            assert pub.status == 200
            pub_body = await pub.json()
            assert pub_body["ok"] is True
            assert pub_body["subscribers"] == 1
            assert pub_body["transport"] == "hub_rest"

            msg = await ws.receive_json(timeout=2.0)
            assert msg["topic"] == "homeassistant/synergy/messaging/inbox_sync"
            assert json.loads(msg["payload"]) == {"ok": True}

            await ws.send_json({"type": "ping"})
            pong = await ws.receive_json(timeout=2.0)
            assert pong["type"] == "pong"

        state = await client.get("/api/v1/relay/state?prefix=homeassistant/synergy/messaging", headers=headers)
        assert state.status == 200
        body = await state.json()
        assert body["ok"] is True
        assert len(body["events"]) == 1
        assert body["events"][0]["topic"] == "homeassistant/synergy/messaging/inbox_sync"

        bad = await client.post("/api/v1/relay/publish", headers=headers, json={"topic": "", "payload": "{}"})
        assert bad.status == 400


@pytest.mark.asyncio
async def test_agy_agents_roster_and_session_actions(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AGY_SESSION_STATE_FILE", str(tmp_path / "agy_sessions_state.json"))
    monkeypatch.setattr(
        agy_sess_mod,
        "build_agy_overview",
        lambda: {
            "sessions": [
                {
                    "session_id": "sess-1",
                    "source": "swarm",
                    "node_name": "node-a",
                    "title": "Optimize Hub",
                    "triage_state": "needs_input",
                    "child_session_ids": ["worker-1"],
                }
            ]
        },
    )

    async def _fake_unified(include_archived: bool = False):
        return {
            "agents": [{"id": "worker-1", "title": "Subagent Worker", "status": "running", "agentType": "Paseo"}],
            "quotas": {"oracle": {"tokens_free": 100}},
        }

    monkeypatch.setattr(agy_sess_mod, "get_unified_agents_snapshot", _fake_unified)

    app = web.Application()
    app.add_routes(agy_sess_mod.agy_sessions_routes)
    async with TestClient(TestServer(app)) as client:
        roster = await client.get("/api/agents")
        assert roster.status == 200
        body = await roster.json()
        assert body["ok"] is True
        ids = [s["session_id"] for s in body["sessions"]]
        assert ids == ["sess-1", "worker-1"]
        assert body["agents"][0]["id"] == "worker-1"

        ans = await client.post(
            "/api/agy/sessions/sess-1/answer",
            json={"option_indices": [0], "text": "Yes, go"},
        )
        assert ans.status == 200
        assert (await ans.json())["ok"] is True

        pin = await client.post("/api/agy/sessions/sess-1/pin", json={})
        assert pin.status == 200
        assert (await pin.json())["state"]["pinned"] is True

        missing = await client.post("/api/agy/sessions/unknown-id/pin", json={})
        assert missing.status == 404

        invalid = await client.post("/api/agy/sessions/sess-1/bogus", json={})
        assert invalid.status == 400

        after = await (await client.get("/api/agents")).json()
        sess1 = next(s for s in after["sessions"] if s["session_id"] == "sess-1")
        assert sess1["pinned"] is True
        assert sess1["triage_state"] == "running"


def test_nexscore_default_and_capabilities_parity(monkeypatch: pytest.MonkeyPatch) -> None:
    for key in (
        "NEXSCORE_ENABLED",
        "CF_WORKER_ENABLED",
        "HA_OFFLOAD_ENABLED",
        "JULES_ENABLED",
        "MCP_ENABLED",
        "MCP_API_TOKEN",
        "HUB_MCP_TOKEN",
        "ISSUE_REPORTER_ENABLED",
        "CEVLON_ACTIVE_PRESET",
        "OIDC_ENABLED",
        "AUTH_TELEGRAM_OIDC_ENABLED",
        "AUTH_TELEGRAM_LEGACY_WIDGET_ENABLED",
    ):
        monkeypatch.delenv(key, raising=False)

    assert get_feature_flags()["nexscore"] is False
    caps = detect_capabilities()["capabilities"]
    assert caps["nexscore"] is False
    assert caps["cf_worker"] is True
    assert caps["ha_offload"] is True
    assert caps["jules"] is True
    assert caps["mcp"] is False
    assert caps["issue_reporter"] is False
    assert caps["oidc"] is False
    assert caps["telegram_oidc"] is False
    assert caps["telegram_legacy_widget"] is False

    monkeypatch.setenv("NEXSCORE_ENABLED", "true")
    monkeypatch.setenv("OIDC_ENABLED", "true")
    caps_on = detect_capabilities()["capabilities"]
    assert caps_on["nexscore"] is True
    assert caps_on["oidc"] is True


def test_proxy_and_internal_ip_checks(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("TRUSTED_PROXY_CIDRS", raising=False)
    assert is_trusted_proxy_ip("127.0.0.1") is True
    assert is_trusted_proxy_ip("203.0.113.10") is False
    assert is_internal_private_ip("127.0.0.1") is True
    assert is_internal_private_ip(".".join(("10", "0", "0", "5"))) is True
    assert is_internal_private_ip(".".join(("172", "16", "0", "5"))) is True
    assert is_internal_private_ip(".".join(("172", "31", "255", "1"))) is True
    assert is_internal_private_ip(".".join(("172", "15", "0", "5"))) is False
    assert is_internal_private_ip(".".join(("172", "32", "0", "5"))) is False
