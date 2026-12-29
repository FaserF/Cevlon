# SPDX-License-Identifier: GPL-3.0-only
"""Tests for Hub shared app-category cache endpoints."""

from __future__ import annotations

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from server.hermes_hub import app_categories_routes


@pytest.mark.asyncio
async def test_app_categories_merge_and_cap_to_two(tmp_path, monkeypatch):
    monkeypatch.setattr(app_categories_routes, "CACHE_FILE", str(tmp_path / "app_categories_cache.json"))
    monkeypatch.setattr(app_categories_routes, "request_user", lambda req: "owner")
    app_categories_routes.reset_app_categories_cache()

    app = web.Application()
    app.add_routes(app_categories_routes.app_categories_routes)

    async with TestClient(TestServer(app)) as client:
        res = await (
            await client.post(
                "/api/v1/launcher/app-categories/merge",
                json={
                    "entries": {
                        "com.example.video": {
                            "categories": ["MEDIA", "COMMUNICATION", "GAMES"],
                            "play_genre": "VIDEO_PLAYERS",
                            "source": "play_store",
                        },
                        "com.example.bad": {"categories": ["UNKNOWN_GROUP"]},
                    }
                },
            )
        ).json()
        assert res["ok"] is True
        assert res["merged"] == 1

        got = await (await client.get("/api/v1/launcher/app-categories")).json()
        assert got["count"] == 1
        assert got["entries"]["com.example.video"]["categories"] == ["MEDIA", "COMMUNICATION"]
        assert got["entries"]["com.example.video"]["play_genre"] == "VIDEO_PLAYERS"
