# SPDX-License-Identifier: GPL-3.0-only
"""Tests for PG18 pgvector Universal Search routes (auth, 4-char gate, signal/profile/semantic)."""

from __future__ import annotations

import os
import sys
import tempfile
from pathlib import Path
from unittest.mock import AsyncMock, patch

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer

_SERVER_ROOT = str(Path(__file__).resolve().parents[1])
if _SERVER_ROOT not in sys.path:
    sys.path.insert(0, _SERVER_ROOT)

from hermes_hub import search_vector_routes as mod  # noqa: E402


def _make_app() -> web.Application:
    app = web.Application()
    app.router.add_routes(mod.search_vector_routes)
    return app


@pytest.mark.asyncio
async def test_search_routes_require_auth() -> None:
    async with TestClient(TestServer(_make_app())) as client:
        with patch.object(mod, "request_user", return_value=None):
            r1 = await client.get("/api/v1/search/profile")
            r2 = await client.get("/api/v1/search/semantic?q=wohnzimmer")
            r3 = await client.post("/api/v1/search/signals", json={"item_id": "a", "title": "A"})
            assert r1.status == 401
            assert r2.status == 401
            assert r3.status == 401


@pytest.mark.asyncio
async def test_semantic_gate_and_fallback_roundtrip() -> None:
    with tempfile.TemporaryDirectory() as tmp:
        with (
            patch.dict(os.environ, {"DATA_DIR": tmp}),
            patch.object(mod, "request_user", return_value="u1"),
            patch.object(mod, "is_allowed", return_value=True),
            patch.object(mod, "get_pooled_pg", side_effect=RuntimeError("pg offline")),
            patch.object(mod, "_fetch_query_embedding", new=AsyncMock(return_value=None)),
        ):
            async with TestClient(TestServer(_make_app())) as client:
                # Below 4 chars must be gated
                gated = await client.get("/api/v1/search/semantic?q=hom")
                assert gated.status == 200
                data_gated = await gated.json()
                assert data_gated["gated"] is True
                assert data_gated["items"] == []

                # Explicit command allows 2+ chars
                explicit = await client.get("/api/v1/search/semantic?q=ho&explicit=1")
                assert explicit.status == 200
                assert (await explicit.json()).get("gated") is not True

                # Post a signal with context_mode=transit
                post = await client.post(
                    "/api/v1/search/signals",
                    json={
                        "item_id": "app:db_navigator",
                        "scope_id": "apps",
                        "title": "DB Navigator",
                        "subtitle": "Transit",
                        "query": "db nav",
                        "hour_of_day": 8,
                        "context_mode": "transit",
                    },
                )
                assert post.status == 200
                pjson = await post.json()
                assert pjson["ok"] is True
                assert pjson["backend"] == "json_fallback"

                # Profile export roundtrip preserves context_buckets, exact_queries, day_type
                prof = await client.get("/api/v1/search/profile")
                assert prof.status == 200
                prof_json = await prof.json()
                assert prof_json["records"][0]["id"] == "app:db_navigator"
                assert prof_json["records"][0]["ctx"]["transit"] == 1
                assert prof_json["records"][0]["eq"]["db nav"] == 1
                assert "db nav" in prof_json["recents"]

                # Skip signal records negative demotion feedback
                skip = await client.post(
                    "/api/v1/search/signals",
                    json={"event_type": "skip", "item_id": "app:other", "query": "db nav", "day_type": "WEEKEND"},
                )
                assert skip.status == 200
                assert (await skip.json())["event_type"] == "skip"
                prof2 = await (await client.get("/api/v1/search/profile")).json()
                skipped_rec = next(r for r in prof2["records"] if r["id"] == "app:other")
                assert skipped_rec["sk"]["db nav"] == 1

                # Semantic keyword recall finds DB Navigator at 4+ chars
                sem = await client.get("/api/v1/search/semantic?q=navigator")
                assert sem.status == 200
                sem_json = await sem.json()
                assert len(sem_json["items"]) == 1
                assert sem_json["items"][0]["id"] == "app:db_navigator"
