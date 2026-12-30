# SPDX-License-Identifier: GPL-3.0-only
"""Tests for Shorts PG18 pgvector personalization, wellbeing sync, companion resolver, and gateway routing."""

from __future__ import annotations

import json
import os
from typing import Any, Self
from unittest.mock import AsyncMock, patch

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-key-for-unit-tests-only-32b")

import pytest
from aiohttp.test_utils import make_mocked_request
from server.app import app as unified_app
from server.app import list_flat_routes
from server.hermes_hub import shorts_vector_routes as vec_mod
from server.hermes_hub import taste_vector_routes as taste_mod
from server.media_hub import routes_shorts as media_mod


class _FakeCursor:
    def __init__(self, sink: list[tuple[str, Any]], rows: list[tuple[Any, ...]] | None = None) -> None:
        self.sink = sink
        self._rows = rows or []

    def __enter__(self) -> Self:
        return self

    def __exit__(self, *_args: object) -> None:
        pass

    def execute(self, sql: str, params: Any = None) -> None:
        self.sink.append((sql, params))

    def fetchall(self) -> list[tuple[Any, ...]]:
        return self._rows


class _FakePg:
    def __init__(self) -> None:
        self.queries: list[tuple[str, Any]] = []

    def cursor(self) -> _FakeCursor:
        return _FakeCursor(self.queries)


def test_unified_app_mounts_shorts_vector_wellbeing_and_resolve_without_collision() -> None:
    paths = {p for _, p in list_flat_routes(unified_app)}
    assert "/api/v1/shorts/vector/signal" in paths
    assert "/api/v1/shorts/wellbeing/sync" in paths
    assert "/api/v1/shorts/resolve" in paths
    assert "/api/v1/shorts/library/sync" in paths
    assert "/api/v1/shorts/library/state" in paths
    assert "/api/v1/vector/taste/signal" in paths
    assert "/api/v1/vector/taste/suggestions" in paths


@pytest.mark.asyncio
async def test_shorts_vector_signal_and_rank_pg18_flow() -> None:
    fake_pg = _FakePg()
    fake_vec = [0.05] * 384
    fake_tok = "sk-" + "1234567890abcdef"
    vec_mod._SCHEMA_READY = False
    req = make_mocked_request("POST", "/api/v1/shorts/vector/signal")
    req.json = AsyncMock(  # type: ignore[method-assign]
        return_value={
            "profile_id": "fabian",
            "item_key": "youtube:dQw4w9WgXcQ",
            "provider": "youtube",
            "creator_id": "ch_kotlin",
            "title": f"Kotlin Compose Flow Tips {fake_tok}",
            "hashtags": ["#kotlin", "#android"],
            "signal_weight": 1.2,
        }
    )
    with (
        patch.object(vec_mod, "_require_auth", return_value="fabian"),
        patch.object(vec_mod, "get_pooled_pg", return_value=fake_pg),
        patch.object(vec_mod, "_fetch_query_embedding", AsyncMock(return_value=fake_vec)),
    ):
        resp = await vec_mod.ingest_short_signal(req)

    body = json.loads(resp.text)
    assert resp.status == 200
    assert body["ok"] is True
    assert body["backend"] == "pg18_pgvector"
    assert body["embedded"] is True
    sql_dump = "\n".join(q[0] for q in fake_pg.queries)
    assert "CREATE TABLE IF NOT EXISTS shorts_item_vectors" in sql_dump
    assert "CREATE TABLE IF NOT EXISTS shorts_user_taste" in sql_dump
    assert fake_tok not in str(fake_pg.queries)
    assert "[REDACTED_SECRET]" in str(fake_pg.queries)


@pytest.mark.asyncio
async def test_shorts_resolve_handles_native_and_auth_required_honestly() -> None:
    assert media_mod._is_supported_short_url("https://www.instagram.com/reel/C12345/")
    assert media_mod._is_supported_short_url("https://vm.tiktok.com/ZGeAbCd1/")
    assert not media_mod._is_supported_short_url("https://evil.example/video")
    assert media_mod._is_allowed_short_cdn_url("https://scontent.cdninstagram.com/v/clip.mp4")
    assert not media_mod._is_allowed_short_cdn_url("http://127.0.0.1/secret.mp4")

    mock_info = {
        "url": "https://scontent.cdninstagram.com/v/clip.mp4",
        "title": "Coffee Pour #coffee #barista",
        "uploader": "Barista",
        "duration": 18,
        "http_headers": {"User-Agent": "Mozilla/5.0"},
    }
    with patch.object(media_mod, "_run_ytdlp_json", AsyncMock(return_value=(mock_info, ""))):
        ok = await media_mod.resolve_short_url("https://www.instagram.com/reel/C12345/")
    assert ok["ok"] is True
    assert ok["playback_mode"] == "native_media3"
    assert "coffee" in ok["hashtags"]

    with patch.object(media_mod, "_run_ytdlp_json", AsyncMock(return_value=(None, "ERROR: Please sign in to view"))):
        blocked = await media_mod.resolve_short_url("https://www.instagram.com/reel/C12345/")
    assert blocked["ok"] is False
    assert blocked["playback_mode"] == "auth_required"


@pytest.mark.asyncio
async def test_shorts_library_sync_and_cross_platform_taste_fallback(tmp_path: Any, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DATA_DIR", str(tmp_path))
    sync_req = make_mocked_request("POST", "/api/v1/shorts/library/sync")
    sync_req.json = AsyncMock(  # type: ignore[method-assign]
        return_value={
            "profile_id": "fabian",
            "liked_ids": ["youtube:abc"],
            "saved_ids": ["instagram:reel1"],
            "subscribed_creators": ["ch_rust"],
            "feed_config": {"mix_weights": {"youtube": 60, "instagram": 20, "tiktok": 20}},
        }
    )
    get_req = make_mocked_request("GET", "/api/v1/shorts/library/state?profile_id=fabian")
    with (
        patch.object(taste_mod, "_require_auth", return_value="fabian"),
        patch.object(taste_mod, "get_pooled_pg", return_value=None),
    ):
        sync_resp = await taste_mod.sync_shorts_library(sync_req)
        get_resp = await taste_mod.get_shorts_library(get_req)
    assert sync_resp.status == 200
    lib_data = json.loads(get_resp.text)
    assert lib_data["saved_ids"] == ["instagram:reel1"]
    assert lib_data["feed_config"]["mix_weights"]["youtube"] == 60

    fake_pg = _FakePg()
    fake_tok = "sk-" + "9876543210fedcba"
    taste_mod._TASTE_SCHEMA_READY = False
    t_req = make_mocked_request("POST", "/api/v1/vector/taste/signal")
    t_req.json = AsyncMock(  # type: ignore[method-assign]
        return_value={
            "profile_id": "fabian",
            "domain": "music",
            "item_key": "spotify:t1",
            "title": f"Synthwave Coding Mix {fake_tok}",
            "tags": ["synthwave", "coding"],
            "weight": 1.3,
        }
    )
    embed_mock = AsyncMock(return_value=[0.05] * 384)
    with (
        patch.object(taste_mod, "_require_auth", return_value="fabian"),
        patch.object(taste_mod, "get_pooled_pg", return_value=fake_pg),
        patch.object(taste_mod, "_fetch_query_embedding", embed_mock),
    ):
        t_resp = await taste_mod.ingest_taste_signal(t_req)
    assert t_resp.status == 200
    assert json.loads(t_resp.text)["backend"] == "pg18_pgvector"
    assert fake_tok not in str(fake_pg.queries)
    assert "redacted" not in str(fake_pg.queries)
    assert fake_tok not in embed_mock.call_args.args[0]
    assert "[REDACTED_SECRET]" in embed_mock.call_args.args[0]

    s_req = make_mocked_request("POST", "/api/v1/vector/taste/signal")
    s_req.json = AsyncMock(  # type: ignore[method-assign]
        return_value={"profile_id": "fabian", "domain": "shorts", "item_key": "yt:1", "title": "Rust #coding", "tags": ["coding", "rust"], "weight": 1.0}
    )
    q_req = make_mocked_request("GET", "/api/v1/vector/taste/suggestions?profile_id=fabian&limit=5")
    with (
        patch.object(taste_mod, "_require_auth", return_value="fabian"),
        patch.object(taste_mod, "get_pooled_pg", return_value=None),
    ):
        await taste_mod.ingest_taste_signal(s_req)
        q_resp = await taste_mod.get_taste_suggestions(q_req)
    q_data = json.loads(q_resp.text)
    assert q_data["ok"] is True
    assert "coding" in q_data["suggestions"]
    assert q_data["domain_weights"]["shorts"] == 1.0
