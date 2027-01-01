"""Tests for canonical /api/v1/* bridge, OpenWiki, Sync Commands, JulesAdapter, and retired routes."""

from __future__ import annotations

import json
import time
from unittest.mock import AsyncMock, patch

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from server.hermes_hub import (
    api_v1_bridge,
    api_v1_bridge_handlers,
    auth,
    openwiki_routes,
    sync_commands_routes,
)
from server.hermes_hub.hmas.integrations.jules_adapter import JulesAdapter


def _build_app(tmp_path) -> web.Application:
    # Redirect persistent files to tmp_path so tests are isolated.
    api_v1_bridge._NOTES_FILE = str(tmp_path / "memory_notes.json")
    api_v1_bridge._BOOKMARKS_FILE = str(tmp_path / "news_bookmarks.json")
    api_v1_bridge._OMNIDESK_FILE = str(tmp_path / "omnidesk_state.json")
    openwiki_routes.WIKI_FILE = str(tmp_path / "openwiki_pages.json")
    sync_commands_routes.SEEN_KEYS_FILE = str(tmp_path / "sync_seen.json")

    app = web.Application()
    app.router.add_routes(api_v1_bridge.api_v1_routes)
    app.router.add_routes(openwiki_routes.openwiki_routes)
    app.router.add_routes(sync_commands_routes.sync_commands_routes)
    return app


def _auth_cookies(monkeypatch: pytest.MonkeyPatch, user_id: str = "12345") -> dict[str, str]:
    monkeypatch.setattr(auth, "ALLOWED_USERS", {user_id})
    return {auth.COOKIE: auth.make_session(user_id)}


@pytest.mark.asyncio
async def test_api_v1_memory_notes_openwiki_and_outbox_idempotency(tmp_path, monkeypatch):
    app = _build_app(tmp_path)
    cookies = _auth_cookies(monkeypatch)
    async with TestClient(TestServer(app)) as client:
        # 1. Create & pin memory note
        r = await client.post(
            "/api/v1/memory/notes",
            json={"title": "HA URL", "content": "local home assistant", "pinned": False},
            cookies=cookies,
        )
        assert r.status == 200
        note_id = (await r.json())["entry"]["id"]

        r = await client.post(f"/api/v1/memory/notes/{note_id}/pin", json={"pinned": True}, cookies=cookies)
        assert r.status == 200
        assert (await r.json())["entry"]["pinned"] is True

        r = await client.post("/api/v1/memory/search", json={"query": "ha url"}, cookies=cookies)
        assert r.status == 200
        assert len((await r.json())["entries"]) == 1

        # 2. OpenWiki synthesize & read
        r = await client.post(
            "/api/v1/memory/wiki/synthesize",
            json={"repo": "FaserF/Cevlon", "summary": "Unified launcher"},
            cookies=cookies,
        )
        assert r.status == 200
        r = await client.get("/api/v1/memory/wiki/FaserF/Cevlon", cookies=cookies)
        assert r.status == 200
        assert (await r.json())["found"] is True

        # 3. Transactional /api/v1/sync/commands with idempotency
        payload = {
            "commands": [
                {"id": "cmd_1", "mini_app": "news", "payload": {"article_id": "a1", "saved": True, "title": "News 1"}},
                {"id": "cmd_1", "mini_app": "news", "payload": {"article_id": "a1", "saved": True, "title": "News 1"}},
            ]
        }
        r = await client.post("/api/v1/sync/commands", json=payload, cookies=cookies)
        assert r.status == 200
        data = await r.json()
        assert data["acked_ids"] == ["cmd_1", "cmd_1"]
        assert data["results"][1]["status"] == "duplicate"

        # 4. Verify bookmark persisted & OmniDesk state updates
        r = await client.get("/api/v1/news?category=saved", cookies=cookies)
        assert r.status == 200
        assert "a1" in (await r.json())["bookmarks"]

        r = await client.post(
            "/api/v1/omnidesk/command",
            json={"keyboard_profile": "FPS 0.1mm", "polling_rate_hz": 4000},
            cookies=cookies,
        )
        assert r.status == 200
        r = await client.get("/api/v1/omnidesk/state", cookies=cookies)
        assert (await r.json())["keyboard_profile"] == "FPS 0.1mm"

        # 5. Discovery bootstrap remains reachable before auth
        r = await client.get("/api/v1/discovery/bootstrap")
        assert r.status == 200
        assert "openwiki" in (await r.json())["capabilities"]


@pytest.mark.asyncio
async def test_api_v1_bridge_requires_auth_on_sensitive_and_mutating_routes(tmp_path):
    app = _build_app(tmp_path)
    async with TestClient(TestServer(app)) as client:
        for method, path in (
            ("GET", "/api/v1/news"),
            ("GET", "/api/v1/agora/threads"),
            ("POST", "/api/v1/agora/cycles"),
            ("POST", "/api/v1/routines/demo/run"),
            ("GET", "/api/v1/finance/summary"),
            ("POST", "/api/v1/finance/sync"),
            ("GET", "/api/v1/finance/tax-summary"),
            ("GET", "/api/v1/finance/trading-alerts"),
            ("POST", "/api/v1/coding/sessions/s1/prompt"),
            ("POST", "/api/v1/memory/notes"),
        ):
            r = await client.request(method, path)
            assert r.status == 401, f"Expected 401 for {method} {path}, got {r.status}"


@pytest.mark.asyncio
async def test_api_v1_live_engine_wiring(tmp_path, monkeypatch):
    app = _build_app(tmp_path)
    cookies = _auth_cookies(monkeypatch)
    monkeypatch.setenv("HUB_ENABLE_FINANCE", "true")

    fake_news = AsyncMock(
        return_value={"articles": [{"id": "n1", "title": "Tech News", "url": "https://example.com/n1"}]}
    )
    fake_exec = AsyncMock(return_value={"status": "completed", "steps_count": 1})
    fake_pg = AsyncMock(
        return_value={
            "snapshots": [{"net_worth": 1000.0, "total_cash": 400.0, "etfs_total": 600.0}],
            "transactions": [
                {"description": "DB Ticket", "amount": -50.0, "tx_date": time.time()},
                {"description": "Gehalt", "amount": 500.0, "tx_date": time.time()},
            ],
            "accounts": [{"account_id": "acc1", "name": "Checking", "balance": 400.0}],
            "movements": [{"id": 1, "event_type": "order", "entity_id": "etf1", "delta": 100.0, "recorded_at": 10}],
        }
    )
    fake_proxy = AsyncMock(
        side_effect=[
            web.Response(text=json.dumps({"projects": [{"name": "core"}]})),
            web.Response(text=json.dumps({"workers": [{"id": "w1"}]})),
            web.Response(text=json.dumps({"started": True})),
        ]
    )
    fake_paseo = AsyncMock(return_value={"sent": True})

    with (
        patch.object(api_v1_bridge_handlers, "build_personalized_news_feed", fake_news),
        patch.object(
            api_v1_bridge_handlers,
            "load_all_routines",
            return_value=[{"playbook_id": "r1", "name": "Morning", "stage2_continuation": []}],
        ),
        patch.object(api_v1_bridge_handlers, "save_routine", side_effect=lambda x: x),
        patch.object(api_v1_bridge_handlers, "execute_flow_on_hub", fake_exec),
        patch.object(api_v1_bridge_handlers, "read_pg_collections", fake_pg),
        patch.object(api_v1_bridge_handlers, "_proxy_hermes_agora", fake_proxy),
        patch.object(api_v1_bridge_handlers, "_upstream_ready", return_value=True),
        patch.object(api_v1_bridge_handlers.upstream, "paseo", fake_paseo),
    ):
        async with TestClient(TestServer(app)) as client:
            # News live + bookmark merge
            r = await client.post(
                "/api/v1/news/bookmarks",
                json={"article_id": "n1", "saved": True, "title": "Tech News", "url": "https://example.com/n1"},
                cookies=cookies,
            )
            assert r.status == 200
            r = await client.get("/api/v1/news?category=tech", cookies=cookies)
            assert r.status == 200
            news_data = await r.json()
            assert news_data["articles"][0]["id"] == "n1"
            assert news_data["articles"][0]["saved"] is True

            # Agora live threads + cycle
            r = await client.get("/api/v1/agora/threads", cookies=cookies)
            assert r.status == 200
            agora = await r.json()
            assert agora["threads"] == [{"name": "core"}]
            assert agora["specialists"] == [{"id": "w1"}]

            r = await client.post("/api/v1/agora/cycles", json={"topic": "Audit"}, cookies=cookies)
            assert r.status == 200
            assert (await r.json())["delegated"] is True

            # Routines run
            r = await client.post("/api/v1/routines/r1/run", cookies=cookies)
            assert r.status == 200
            assert (await r.json())["execution"]["status"] == "completed"
            r = await client.post("/api/v1/routines/missing/run", cookies=cookies)
            assert r.status == 404

            # Finance summary / tax / alerts
            r = await client.get("/api/v1/finance/summary", cookies=cookies)
            assert r.status == 200
            fin = await r.json()
            assert fin["net_worth_eur"] == 1000.0
            assert fin["monthly_cashflow_eur"] == 450.0

            r = await client.get("/api/v1/finance/tax-summary", cookies=cookies)
            assert r.status == 200
            cats = {c["category"]: c for c in (await r.json())["categories"]}
            assert cats["werbungskosten"]["total_eur"] == 50.0
            assert cats["lohn"]["total_eur"] == 500.0

            r = await client.get("/api/v1/finance/trading-alerts", cookies=cookies)
            assert r.status == 200
            assert (await r.json())["alerts"][0]["entity_id"] == "etf1"

            # Coding prompt forwarded to Paseo
            r = await client.post("/api/v1/paseo/sessions/sess-1/prompt", json={"prompt": "continue"}, cookies=cookies)
            assert r.status == 200
            p_res = await r.json()
            assert p_res["forwarded"] is True
            assert p_res["provider"] == "paseo"


@pytest.mark.asyncio
async def test_jules_adapter_failover_when_disabled():
    adapter = JulesAdapter(enabled=False)
    session = await adapter.create_coding_task("Fix bug", repo="FaserF/Cevlon", target_branch="main")
    assert session["provider"] == "paseo"
    assert session["fallback_from"] == "jules"
    assert session["status"] == "queued"
    cancelled = await adapter.cancel_session(session["id"])
    assert cancelled["status"] == "cancelled"


@pytest.mark.asyncio
async def test_openwiki_and_sync_commands_reject_malformed_json(tmp_path):
    app = _build_app(tmp_path)
    async with TestClient(TestServer(app)) as client:
        for path in ("/api/v1/memory/wiki/synthesize", "/api/v1/sync/commands"):
            r = await client.post(path, data=b"{not-json", headers={"Content-Type": "application/json"})
            assert r.status == 400


@pytest.mark.asyncio
async def test_bridge_stub_fixes_and_read_only_omnidesk(tmp_path, monkeypatch):
    app = _build_app(tmp_path)
    cookies = _auth_cookies(monkeypatch)
    async with TestClient(TestServer(app)) as client:
        # GET omnidesk state must NOT create disk file
        r = await client.get("/api/v1/omnidesk/state", cookies=cookies)
        assert r.status == 200
        assert not (tmp_path / "omnidesk_state.json").exists()

        # Windows automations action returns honest 501
        r = await client.post("/api/v1/windows/automations/run", json={"rule_id": "r1"}, cookies=cookies)
        assert r.status == 501

        # Empty XML import returns 400 instead of fake ok
        r = await client.post("/api/v1/automations/import-xml", json={"filename": "empty.xml"}, cookies=cookies)
        assert r.status == 400

        # Invalid HA automation entity_id rejected
        r = await client.post("/api/v1/ha/automations/turn_on", json={"entity_id": "light.bad"}, cookies=cookies)
        assert r.status == 400

        # Unsupported fleet action rejected with 400
        r = await client.post("/api/v1/fleet/services/demo/nuke", cookies=cookies)
        assert r.status == 400

        # Valid fleet action calls Komodo RestartStack
        mock_komodo = AsyncMock(return_value={"ok": True})
        with patch("server.hermes_hub.upstream.upstream.komodo", mock_komodo):
            r = await client.post("/api/v1/fleet/services/demo/restart", cookies=cookies)
            assert r.status == 200
            data = await r.json()
            assert data["ok"] is True
            assert data["receipt"]["receipt_id"]
            mock_komodo.assert_awaited_once_with("RestartStack", {"stack": "demo"})

        # Routines endpoint returns live timers from disk loader
        with (
            patch("server.hermes_hub.routines_routes.load_all_routines", return_value=[]),
            patch("server.hermes_hub.timers.load_timers_from_disk", return_value={"t1": {"id": "t1", "label": "Tea"}}),
        ):
            r = await client.get("/api/v1/routines", cookies=cookies)
            assert r.status == 200
            assert (await r.json())["timers"] == [{"id": "t1", "label": "Tea"}]
