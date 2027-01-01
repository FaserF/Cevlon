# SPDX-License-Identifier: GPL-3.0-only
"""Regression tests for Wave 1 server media player recovery fixes."""

from __future__ import annotations

from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock, patch

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from server.media_hub import lossless_sources, music_spotify_bridge
from server.media_hub.cinema_watch_party import resolve_cinema_user_id
from server.media_hub.routes_video import build_video_router


@pytest.mark.asyncio
async def test_monochrome_410_triggers_cooldown_circuit_breaker() -> None:
    lossless_sources._DEAD_HOST_UNTIL.clear()
    fake_resp = MagicMock(status_code=410)
    mock_client = AsyncMock()
    mock_client.get = AsyncMock(return_value=fake_resp)

    first = await lossless_sources.resolve_monochrome(
        "One More Time", "Daft Punk", 320.0, base_url="https://dead.example", client=mock_client
    )
    second = await lossless_sources.resolve_monochrome(
        "One More Time", "Daft Punk", 320.0, base_url="https://dead.example", client=mock_client
    )

    assert first is None
    assert second is None
    assert mock_client.get.await_count == 1
    lossless_sources._DEAD_HOST_UNTIL.clear()


def test_soundcloud_ytdlp_skips_preview_and_picks_full_track() -> None:
    fake_info = {
        "entries": [
            {
                "title": "One More Time",
                "uploader": "Daft Punk",
                "duration": 30.0,
                "url": "https://cdn.example/preview.mp3",
                "ext": "mp3",
                "abr": 128,
                "protocol": "http",
            },
            {
                "title": "One More Time",
                "uploader": "Daft Punk",
                "duration": 322.0,
                "url": "https://cdn.example/full/playlist.m3u8",
                "ext": "m4a",
                "abr": 160,
                "protocol": "m3u8_native",
            },
        ]
    }
    fake_ydl = MagicMock()
    fake_ydl.__enter__.return_value.extract_info.return_value = fake_info
    fake_mod = SimpleNamespace(YoutubeDL=lambda _opts: fake_ydl)
    with patch.dict("sys.modules", {"yt_dlp": fake_mod}):
        res = music_spotify_bridge._extract_soundcloud_via_ytdlp_sync(
            "Daft Punk One More Time", "One More Time", "Daft Punk", 320.0
        )

    assert res is not None
    assert res["extension_id"] == "soundcloud_ytdlp"
    assert res["result"]["url"] == "https://cdn.example/full/playlist.m3u8"
    assert res["result"]["mime_type"] == "application/x-mpegURL"


@pytest.mark.asyncio
async def test_resolve_cinema_user_id_is_cached() -> None:
    fake_resp = MagicMock()
    fake_resp.raise_for_status = MagicMock()
    fake_resp.json.return_value = [{"Id": "user-123"}]
    mock_client = AsyncMock()
    mock_client.get = AsyncMock(return_value=fake_resp)
    srv = {"id": "jf-test", "url": "http://jf.local:8096", "api_key": "k"}
    state = SimpleNamespace()

    u1 = await resolve_cinema_user_id(mock_client, srv, state=state)
    u2 = await resolve_cinema_user_id(mock_client, srv, state=state)

    assert u1 == "user-123"
    assert u2 == "user-123"
    assert mock_client.get.await_count == 1


def test_video_feed_and_search_caches_hit_on_repeat() -> None:
    state = SimpleNamespace(
        options={},
        extensions=SimpleNamespace(call_ordered=lambda *a, **kw: None),
    )
    app = FastAPI()
    app.include_router(build_video_router(state, lambda: SimpleNamespace(user_id="u1", role="admin")))
    client = TestClient(app)

    fake_items = [{"id": "dQw4w9WgXcQ", "video_id": "dQw4w9WgXcQ", "title": "Test", "source": "ytdlp"}]
    with (
        patch("server.media_hub.video_feed_routes.fetch_feed_ytdlp", new=AsyncMock(return_value=fake_items)) as m_feed,
        patch("server.media_hub.video_feed_routes.search_ytdlp", new=AsyncMock(return_value=fake_items)) as m_search,
    ):
        assert client.get("/api/v1/video/feed?kind=trending&region=DE&limit=5").status_code == 200
        assert client.get("/api/v1/video/feed?kind=trending&region=DE&limit=5").status_code == 200
        assert m_feed.await_count == 1

        assert client.get("/api/v1/video/search?q=Lofi&limit=5").status_code == 200
        assert client.get("/api/v1/video/search?q=lofi&limit=5").status_code == 200
        assert m_search.await_count == 1


def test_internal_cinema_urls_use_hub_proxy_paths() -> None:
    from server.media_hub.cinema_watch_party import cinema_image_url, normalize_cinema_item

    internal_srv = {"id": "jellyfin-primary", "url": "http://jellyfin:8096", "public_url": "", "api_key": "k", "is_primary": True}
    ext_srv = {"id": "jellyfin-primary", "url": "https://jf.example.org", "public_url": "https://jf.example.org", "api_key": "k", "is_primary": True}

    assert cinema_image_url("lib1", internal_srv) == "/api/v1/cinema/image/lib1?kind=Primary&maxWidth=640"
    item_int = normalize_cinema_item({"Id": "m1", "Name": "Movie"}, internal_srv)
    assert item_int["image_url"].startswith("/api/v1/cinema/image/m1")
    assert item_int["stream_url"] == "/api/v1/cinema/stream/m1"
    assert "jellyfin:8096" not in item_int["image_url"]
    assert "jellyfin:8096" not in item_int["stream_url"]

    item_ext = normalize_cinema_item({"Id": "m1", "Name": "Movie"}, ext_srv)
    assert item_ext["image_url"].startswith("https://jf.example.org/")


def test_video_playback_marks_ip_bound_googlevideo_for_proxy() -> None:
    state = SimpleNamespace(
        options={},
        extensions=SimpleNamespace(call_ordered=lambda *a, **kw: None),
    )
    app = FastAPI()
    app.include_router(build_video_router(state, lambda: SimpleNamespace(user_id="u1", role="admin")))
    client = TestClient(app)

    raw_url = "https://rr1---sn-4g5e6nzl.googlevideo.com/videoplayback?expire=1&ip=203.0.113.10&id=abc"
    fake_res = {
        "url": raw_url,
        "mime_type": "video/mp4",
        "title": "Sample",
        "channel_name": "Chan",
        "duration_ms": 10000,
        "formats": [],
        "audio_tracks": [],
        "subtitles": [],
        "chapters": [],
    }
    with patch("server.media_hub.routes_video.resolve_video_ytdlp", new=AsyncMock(return_value=fake_res)):
        resp = client.get("/api/v1/video/playback/dQw4w9WgXcQ")

    assert resp.status_code == 200
    body = resp.json()
    assert body["is_ip_bound"] is True
    assert body["recommended_stream_url"].startswith("/api/v1/video/proxy?url=")
    assert body["stream_url"] == raw_url
