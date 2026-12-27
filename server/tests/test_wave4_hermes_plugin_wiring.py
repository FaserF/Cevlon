"""Unit tests for Wave 4 Hermes faserf-agy-suite plugin wiring across Hub modules."""

from __future__ import annotations

import asyncio
import json
import os
from pathlib import Path
from typing import Any, Self
from unittest.mock import AsyncMock, patch

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-for-wave4-unit-tests-only-32b")

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from server.hermes_hub import (
    a2a_bridge,
    agy_routes,
    ha_notify_failover,
    paseo_bridge,
    paseo_routes,
    telegram_sync_actions,
    voice_oversight,
    webhooks_processors,
)


def test_agy_node_status_urls_have_no_colliding_default() -> None:
    for node in ("oracle", "dell", "ha"):
        assert agy_routes.NODE_STATUS_URLS[node] != "http://127.0.0.1:7681"


def test_agy_routes_delegate_refresh_start_config_and_switch(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    overview = tmp_path / "agy_overview.json"
    overview.write_text(
        json.dumps({"nodes": {"oracle": {"node": "oracle", "active_account": "old@example.com"}}}),
        encoding="utf-8",
    )
    monkeypatch.setattr(agy_routes, "OVERVIEW_FILE", overview)
    monkeypatch.setenv("HERMES_PLUGIN_API_URL", "http://hermes.local:9119")

    calls: list[tuple[str, str, dict[str, Any] | None]] = []

    async def fake_plugin_request(
        method: str, path: str, payload: dict[str, Any] | None = None, *, timeout_sec: float = 10.0
    ) -> tuple[bool, int, dict[str, Any]]:
        _ = timeout_sec
        calls.append((method, path, payload))
        return True, 200, {"ok": True, "path": path, "echo": payload}

    async def run() -> None:
        with patch("server.hermes_hub.hermes_plugin_client.plugin_request", side_effect=fake_plugin_request):
            app = web.Application()
            app.router.add_routes(agy_routes.agy_routes)
            async with TestClient(TestServer(app)) as client:
                r_ref = await client.post("/api/agy/nodes/oracle/refresh")
                assert r_ref.status == 200
                d_ref = await r_ref.json()
                assert d_ref["delegated"] is True
                assert d_ref["path"] == "fleet/oracle/refresh"

                r_start = await client.post("/api/agy/nodes/oracle/start")
                assert r_start.status == 200
                assert (await r_start.json())["path"] == "fleet/oracle/wake"

                r_cfg_get = await client.get("/api/agy/telegram-control/config")
                assert r_cfg_get.status == 200
                assert (await r_cfg_get.json())["path"] == "config"

                r_cfg_patch = await client.patch("/api/agy/telegram-control/config", json={"quota_warn_pct": 25})
                assert r_cfg_patch.status == 200
                assert (await r_cfg_patch.json())["echo"] == {"quota_warn_pct": 25}

                r_sw = await client.post("/api/agy/switch", json={"node": "oracle", "account": "new@example.com"})
                assert r_sw.status == 200
                sw_data = await r_sw.json()
                assert sw_data["ok"] is True
                assert sw_data["plugin_synced"] is True

        assert ("POST", "fleet/oracle/refresh", {}) in calls
        assert ("POST", "fleet/oracle/wake", {}) in calls
        assert ("GET", "config", None) in calls
        assert ("PATCH", "config", {"quota_warn_pct": 25}) in calls
        assert ("POST", "quota/rotate", {"node": "oracle", "account": "new@example.com"}) in calls

    asyncio.run(run())


def test_paseo_routes_stop_alias_and_nested_permission_response(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    paseo_calls: list[tuple[str, dict[str, Any]]] = []
    webhooks: list[tuple[str, dict[str, Any]]] = []

    async def fake_paseo(tool: str, args: dict[str, Any], **_kwargs: Any) -> dict[str, Any]:
        paseo_calls.append((tool, args))
        if tool == "list_pending_permissions":
            return {"permissions": [{"agentId": "agent-1", "requestId": "req-42"}]}
        return {"ok": True}

    monkeypatch.setattr(paseo_routes, "has_perm", lambda _uid, _perm: True)
    monkeypatch.setattr(paseo_routes.upstream, "paseo", fake_paseo)
    monkeypatch.setattr(
        paseo_routes, "fire_plugin_webhook", lambda path, payload: webhooks.append((path, payload)) or True
    )

    async def run() -> None:
        app = web.Application()
        app.router.add_routes(paseo_routes.routes)
        async with TestClient(TestServer(app)) as client:
            r_stop = await client.post("/api/paseo/agents/agent-1/stop")
            assert r_stop.status == 200
            assert ("cancel_agent", {"agentId": "agent-1"}) in paseo_calls

            r_ok = await client.post("/api/paseo/agents/agent-1/approve", json={})
            assert r_ok.status == 200
            assert (await r_ok.json())["request_id"] == "req-42"

            r_deny = await client.post("/api/paseo/agents/agent-1/deny", json={"requestId": "req-99", "message": "no"})
            assert r_deny.status == 200

    asyncio.run(run())
    assert (
        "respond_to_permission",
        {"agentId": "agent-1", "requestId": "req-42", "response": {"behavior": "allow"}},
    ) in paseo_calls
    assert (
        "respond_to_permission",
        {"agentId": "agent-1", "requestId": "req-99", "response": {"behavior": "deny", "message": "no"}},
    ) in paseo_calls
    assert any(path == "webhooks/paseo" and p["behavior"] == "allow" for path, p in webhooks)


def test_voice_oversight_nested_permission_and_resolve_route(monkeypatch: pytest.MonkeyPatch) -> None:
    paseo_calls: list[tuple[str, dict[str, Any]]] = []
    webhooks: list[tuple[str, dict[str, Any]]] = []

    async def fake_paseo(tool: str, args: dict[str, Any], **_kwargs: Any) -> dict[str, Any]:
        paseo_calls.append((tool, args))
        return {"ok": True}

    monkeypatch.setattr(voice_oversight.upstream, "paseo", fake_paseo)
    monkeypatch.setattr(
        voice_oversight, "fire_plugin_webhook", lambda path, payload: webhooks.append((path, payload)) or True
    )
    monkeypatch.setattr(voice_oversight, "broadcast_event", lambda *_a, **_kw: None)

    voice_oversight.register_pending_approval(
        source="paseo", summary="Run command", agent_id="ag-7", request_id="rq-7", approval_id="appr-7"
    )
    voice_oversight.register_pending_approval(
        source="paseo", summary="Run command 2", agent_id="ag-8", request_id="rq-8", approval_id="appr-8"
    )

    async def run() -> None:
        app = web.Application()
        app.router.add_routes(voice_oversight.oversight_routes)
        async with TestClient(TestServer(app)) as client:
            r1 = await client.post(
                "/api/oversight/resolve", json={"approval_id": "appr-7", "decision": "approve", "actor": "android"}
            )
            assert r1.status == 200
            assert (await r1.json())["ok"] is True

            r2 = await client.post(
                "/api/oversight/resolve",
                json={"approval_id": "appr-8", "decision": "deny", "actor": "hermes_plugin"},
            )
            assert r2.status == 200

    asyncio.run(run())
    assert (
        "respond_to_permission",
        {"agentId": "ag-7", "requestId": "rq-7", "response": {"behavior": "allow"}},
    ) in paseo_calls
    assert (
        "respond_to_permission",
        {"agentId": "ag-8", "requestId": "rq-8", "response": {"behavior": "deny"}},
    ) in paseo_calls
    assert webhooks == [("approvals/appr-7/resolve", {"decision": "allow", "actor": "android"})]


def test_paseo_bridge_forwards_permission_and_resolved_events(monkeypatch: pytest.MonkeyPatch) -> None:
    webhooks: list[tuple[str, dict[str, Any]]] = []
    sse_events: list[tuple[str, dict[str, Any]]] = []

    monkeypatch.setattr(paseo_bridge, "process_paseo_event", lambda _evt: True)
    monkeypatch.setattr(
        paseo_bridge, "fire_plugin_webhook", lambda path, payload: webhooks.append((path, payload)) or True
    )
    monkeypatch.setattr(paseo_bridge, "broadcast_event", lambda name, data: sse_events.append((name, data)))

    bridge = paseo_bridge.PaseoBridge()
    bridge._dispatch_message(
        "oracle",
        {
            "type": "agent_permission_request",
            "payload": {"agentId": "a1", "permission": {"requestId": "r1", "name": "bash", "input": {"cmd": "ls"}}},
        },
    )
    bridge._dispatch_message(
        "oracle",
        {"type": "agent_permission_resolved", "payload": {"agentId": "a1", "requestId": "r1"}},
    )

    assert len(webhooks) == 2
    assert webhooks[0][1]["event"] == "permission.requested"
    assert webhooks[1][1]["event"] == "permission.resolved"
    assert [n for n, _ in sse_events] == ["paseo.agents_updated", "paseo.agents_updated"]


def test_ha_notify_failover_prefers_aegisbot(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("HERMES_API_KEY", "hub-key")
    monkeypatch.setenv("TELEGRAM_ALLOWED_USER_ID", "123456")
    monkeypatch.setenv("AEGISBOT_URL", "http://aegisbot.local:8077")
    monkeypatch.setattr(ha_notify_failover, "maybe_publish_tv_hud_mqtt", AsyncMock(return_value=True))
    monkeypatch.setattr(ha_notify_failover, "record_sent_notification", lambda **_kw: None)
    monkeypatch.setattr(ha_notify_failover, "record_semantic_sent", AsyncMock(return_value=None))
    monkeypatch.setattr(ha_notify_failover, "upsert_tag", lambda *_a, **_kw: None)
    monkeypatch.setattr(ha_notify_failover, "evaluate_semantic_coalesce", AsyncMock(return_value={}))
    send_ab = AsyncMock(return_value={"ok": True, "via": "aegisbot", "message_id": 555})
    direct_tg = AsyncMock()
    monkeypatch.setattr(ha_notify_failover, "send_via_aegisbot", send_ab)
    monkeypatch.setattr(ha_notify_failover, "_post_telegram_api", direct_tg)

    async def run() -> None:
        app = web.Application()
        app.router.add_routes(ha_notify_failover.ha_notify_failover_routes)
        async with TestClient(TestServer(app)) as client:
            resp = await client.post(
                "/api/ha/notify",
                headers={"Authorization": "Bearer hub-key"},
                json={"title": "Test", "message": "Hello"},
            )
            assert resp.status == 200
            data = await resp.json()
            assert data["via"] == "aegisbot"
            assert data["success"] is True

    asyncio.run(run())
    assert send_ab.await_count == 1
    assert direct_tg.await_count == 0


def test_telegram_sync_markup_prefers_aegisbot(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AEGISBOT_URL", "http://aegisbot.local:8077")
    monkeypatch.setenv("AEGISBOT_CONNECTOR_TOKEN", "ab-tok")
    monkeypatch.setattr(telegram_sync_actions, "BOT_TOKEN", "tg-tok")
    urls: list[str] = []

    class _Resp:
        status = 200

        async def __aenter__(self) -> Self:
            return self

        async def __aexit__(self, *_a: object) -> bool:
            return False

    class _Http:
        def post(self, url: str, **_kw: Any) -> _Resp:
            urls.append(url)
            return _Resp()

    monkeypatch.setattr(telegram_sync_actions.upstream, "http", _Http())
    ok = asyncio.run(telegram_sync_actions._sync_telegram_reply_markup("42", "99", "Hilfreich"))
    assert ok is True
    assert urls == ["http://aegisbot.local:8077/api/v1/hermes-connector/botab-tok/editMessageReplyMarkup"]


def test_a2a_gaming_gate_and_webhooks_no_docker_exec(monkeypatch: pytest.MonkeyPatch) -> None:
    a2a_hooks: list[tuple[str, dict[str, Any]]] = []
    wp_hooks: list[tuple[str, dict[str, Any]]] = []
    spawn_mock = AsyncMock()

    monkeypatch.setattr(
        a2a_bridge, "fire_plugin_webhook", lambda path, payload: a2a_hooks.append((path, payload)) or True
    )
    monkeypatch.setattr(
        webhooks_processors, "fire_plugin_webhook", lambda path, payload: wp_hooks.append((path, payload)) or True
    )
    monkeypatch.setattr(webhooks_processors, "spawn_bg_subprocess", spawn_mock)

    async def run() -> None:
        app = web.Application()
        app.router.add_routes(a2a_bridge.a2a_routes)
        async with TestClient(TestServer(app)) as client:
            resp = await client.post(
                "/a2a/gaming",
                json={"jsonrpc": "2.0", "id": "t-1", "method": "SendMessage", "params": {"text": "run build"}},
            )
            assert resp.status == 200
            data = await resp.json()
            assert data["result"]["task"]["status"]["state"] == "INPUT_REQUIRED"

    asyncio.run(run())
    assert a2a_hooks and a2a_hooks[0][0] == "webhooks/agy"
    assert a2a_hooks[0][1]["source"] == "gaming_pc"
    assert a2a_hooks[0][1]["request_id"] == "t-1"

    webhooks_processors.process_paseo_event(
        {"node": "oracle", "event": "agent.failed", "agent_id": "a1", "error": "boom"},
        send_telegram_fn=lambda *_a, **_kw: None,
    )
    assert wp_hooks and wp_hooks[0][0] == "webhooks/paseo"
    assert spawn_mock.call_count == 0
