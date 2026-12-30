"""Tests for canonical /api/v1/* bridge, OpenWiki, Sync Commands, JulesAdapter, and retired routes."""

from __future__ import annotations

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from server.hermes_hub import api_v1_bridge, openwiki_routes, sync_commands_routes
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


@pytest.mark.asyncio
async def test_api_v1_memory_notes_openwiki_and_outbox_idempotency(tmp_path):
    app = _build_app(tmp_path)
    async with TestClient(TestServer(app)) as client:
        # 1. Create & pin memory note
        r = await client.post(
            "/api/v1/memory/notes", json={"title": "HA URL", "content": "local home assistant", "pinned": False}
        )
        assert r.status == 200
        note_id = (await r.json())["entry"]["id"]

        r = await client.post(f"/api/v1/memory/notes/{note_id}/pin", json={"pinned": True})
        assert r.status == 200
        assert (await r.json())["entry"]["pinned"] is True

        r = await client.post("/api/v1/memory/search", json={"query": "ha url"})
        assert r.status == 200
        assert len((await r.json())["entries"]) == 1

        # 2. OpenWiki synthesize & read
        r = await client.post(
            "/api/v1/memory/wiki/synthesize", json={"repo": "FaserF/Cevlon", "summary": "Unified launcher"}
        )
        assert r.status == 200
        r = await client.get("/api/v1/memory/wiki/FaserF/Cevlon")
        assert r.status == 200
        assert (await r.json())["found"] is True

        # 3. Transactional /api/v1/sync/commands with idempotency
        payload = {
            "commands": [
                {"id": "cmd_1", "mini_app": "news", "payload": {"article_id": "a1", "saved": True, "title": "News 1"}},
                {"id": "cmd_1", "mini_app": "news", "payload": {"article_id": "a1", "saved": True, "title": "News 1"}},
            ]
        }
        r = await client.post("/api/v1/sync/commands", json=payload)
        assert r.status == 200
        data = await r.json()
        assert data["acked_ids"] == ["cmd_1", "cmd_1"]
        assert data["results"][1]["status"] == "duplicate"

        # 4. Verify bookmark persisted & OmniDesk state updates
        r = await client.get("/api/v1/news?category=saved")
        assert r.status == 200
        assert "a1" in (await r.json())["bookmarks"]

        r = await client.post(
            "/api/v1/omnidesk/command", json={"keyboard_profile": "FPS 0.1mm", "polling_rate_hz": 4000}
        )
        assert r.status == 200
        r = await client.get("/api/v1/omnidesk/state")
        assert (await r.json())["keyboard_profile"] == "FPS 0.1mm"

        # 5. Discovery bootstrap & coding dispatch failover
        r = await client.get("/api/v1/discovery/bootstrap")
        assert r.status == 200
        assert "openwiki" in (await r.json())["capabilities"]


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
        for path in ("/api/v1/memory/wiki/synthesize", "/api/v1/sync/commands", "/api/v1/memory/notes"):
            r = await client.post(path, data=b"{not-json", headers={"Content-Type": "application/json"})
            assert r.status == 400
