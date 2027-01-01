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


def test_ytdlp_strips_storyboard_formats_and_excludes_android_vr(monkeypatch) -> None:
    import asyncio

    from server.media_hub import video_ytdlp_resolver as ytdlp

    raw_info = {
        "title": "Demo",
        "formats": [
            {
                "format_id": "sb0",
                "url": "https://i.ytimg.com/sb/abc/storyboard3_L0/default.jpg",
                "ext": "mhtml",
                "vcodec": "images",
                "acodec": "none",
            },
            {
                "format_id": "18",
                "url": "https://rr1.googlevideo.com/videoplayback?itag=18",
                "ext": "mp4",
                "height": 360,
                "vcodec": "avc1",
                "acodec": "mp4a",
            },
        ],
    }
    norm = ytdlp.normalize_ytdlp_info(raw_info, "dQw4w9WgXcQ")
    assert [f["format_id"] for f in norm["formats"]] == ["18"]
    assert norm["url"] == "https://rr1.googlevideo.com/videoplayback?itag=18"

    captured_cmd: list[str] = []

    class _FakeProc:
        returncode = 0

        async def communicate(self):
            return b'{"id": "dQw4w9WgXcQ"}', b""

    async def _fake_exec(*cmd, **kwargs):
        captured_cmd.extend(cmd)
        return _FakeProc()

    monkeypatch.setattr(ytdlp.shutil, "which", lambda name: "/usr/bin/yt-dlp" if name == "yt-dlp" else None)
    monkeypatch.setattr(ytdlp.asyncio, "create_subprocess_exec", _fake_exec)
    monkeypatch.delenv("BGUTIL_POT_BASE_URL", raising=False)
    res = asyncio.run(ytdlp._extract_via_cli("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
    assert res == {"id": "dQw4w9WgXcQ"}
    joined = " ".join(captured_cmd)
    assert "android_vr" not in joined
    assert "tv_embedded,android_sdkless,android" in joined


def test_cinema_continue_watching_formats_empty_timeout_and_caches(monkeypatch) -> None:
    import httpx
    from fastapi import FastAPI
    from fastapi.testclient import TestClient
    from server.media_hub.routes_cinema import build_cinema_router

    class _State:
        pass

    state = _State()
    srv = {"id": "jf-1", "url": "http://jellyfin:8096", "api_key": "k", "type": "jellyfin"}
    monkeypatch.setattr("server.media_hub.routes_cinema.pick_cinema_server", lambda _s, _sid="": srv)
    monkeypatch.setattr(
        "server.media_hub.routes_cinema.resolve_cinema_user_id",
        AsyncMock(return_value="user-1"),
    )
    app = FastAPI()
    app.include_router(build_cinema_router(state, lambda: {"user": "tester"}))
    client = TestClient(app)

    calls = 0

    class _TimeoutClient:
        def __init__(self, *args, **kwargs):
            pass

        async def __aenter__(self):
            return self

        async def __aexit__(self, *args):
            return False

        async def get(self, *args, **kwargs):
            nonlocal calls
            calls += 1
            raise httpx.ReadTimeout("")

    monkeypatch.setattr("server.media_hub.routes_cinema.httpx.AsyncClient", _TimeoutClient)
    r_err = client.get("/api/v1/cinema/continue-watching")
    assert r_err.status_code == 502
    assert "ReadTimeout" in r_err.json()["detail"]

    ok_calls = 0

    class _OkResp:
        def raise_for_status(self):
            return None

        def json(self):
            return {"Items": [{"Id": "ep1", "Name": "Pilot", "Type": "Episode"}]}

    class _OkClient:
        def __init__(self, *args, **kwargs):
            pass

        async def __aenter__(self):
            return self

        async def __aexit__(self, *args):
            return False

        async def get(self, *args, **kwargs):
            nonlocal ok_calls
            ok_calls += 1
            return _OkResp()

    monkeypatch.setattr("server.media_hub.routes_cinema.httpx.AsyncClient", _OkClient)
    r1 = client.get("/api/v1/cinema/continue-watching")
    r2 = client.get("/api/v1/cinema/continue-watching")
    assert r1.status_code == 200 and r2.status_code == 200
    assert ok_calls == 1
    assert r1.json()["items"][0]["image_url"].startswith("/api/v1/cinema/image/ep1")


def test_cinema_playback_profile_proxies_internal_server_without_api_key_leak() -> None:
    from server.media_hub.cinema_playback_profile import format_cinema_playback_response

    internal_pb = format_cinema_playback_response(
        {"id": "jf-primary", "url": "http://jellyfin:8096", "api_key": "super-secret"},
        "ep42",
        {"PlaySessionId": "ps1", "MediaSources": [{"Id": "ms42"}]},
    )
    assert internal_pb["direct_stream_url"].startswith("/api/v1/cinema/stream/ep42?")
    assert "MediaSourceId=ms42" in internal_pb["direct_stream_url"]
    assert internal_pb["hls_url"].startswith("/api/v1/cinema/stream/ep42?")
    assert "hls=true" in internal_pb["hls_url"]
    assert "super-secret" not in internal_pb["direct_stream_url"]
    assert "super-secret" not in internal_pb["hls_url"]
    assert "jellyfin:8096" not in internal_pb["direct_stream_url"]
    assert "jellyfin:8096" not in internal_pb["hls_url"]


def test_soundcloud_ytdlp_sets_ignoreerrors_and_skips_none_drm_entries() -> None:
    captured_opts: dict = {}
    fake_info = {
        "entries": [
            None,
            {
                "title": "No Scrubs",
                "uploader": "TLC",
                "duration": 213.9,
                "url": "https://cdn.example/noscrubs/playlist.m3u8",
                "ext": "m4a",
                "abr": 160,
                "protocol": "m3u8_native",
            },
        ]
    }
    fake_ydl = MagicMock()
    fake_ydl.__enter__.return_value.extract_info.return_value = fake_info

    def _fake_ydl(opts: dict):
        captured_opts.update(opts)
        return fake_ydl

    fake_mod = SimpleNamespace(YoutubeDL=_fake_ydl)
    with patch.dict("sys.modules", {"yt_dlp": fake_mod}):
        res = music_spotify_bridge._extract_soundcloud_via_ytdlp_sync(
            "TLC No Scrubs", "No Scrubs", "TLC", 214.0
        )

    assert captured_opts.get("ignoreerrors") is True
    assert res is not None
    assert res["result"]["url"] == "https://cdn.example/noscrubs/playlist.m3u8"


def test_video_potoken_endpoint_returns_200_instead_of_405(monkeypatch) -> None:
    monkeypatch.setenv("INNERTUBE_PO_TOKEN", "demo-po-token")
    state = SimpleNamespace(options={}, extensions=SimpleNamespace(call_ordered=lambda *a, **kw: None))
    app = FastAPI()
    app.include_router(build_video_router(state, lambda: SimpleNamespace(user_id="u1", role="admin")))
    client = TestClient(app)

    resp = client.post("/api/v1/video/potoken", json={"video_id": "dQw4w9WgXcQ", "visitor_data": "vd1"})
    assert resp.status_code == 200
    body = resp.json()
    assert body["configured"] is True
    assert body["poToken"] == "demo-po-token"
    assert body["po_token"] == "demo-po-token"
    assert body["visitorData"] == "vd1"


@pytest.mark.asyncio
async def test_handoff_control_infers_faserf_peer_for_cold_device_prefix() -> None:
    from server.media_hub.handoff_hub import HandoffHub
    from server.media_hub.handoff_models import HandoffControlRequest

    pb_hub = MagicMock()
    pb_hub.broadcast_event = AsyncMock(return_value=1)
    state = SimpleNamespace(playback_hub=pb_hub)
    hh = HandoffHub(state)

    res = await hh.control(HandoffControlRequest(target_id="phone_abc123", action="pause"))
    assert res["ok"] is True
    assert res["ws_broadcast_clients"] == 1
    assert pb_hub.broadcast_event.await_args.args[1]["protocol"] == "faserf_peer"


def test_cinema_continue_watching_requests_playable_item_types(monkeypatch) -> None:
    from server.media_hub.routes_cinema import build_cinema_router

    captured_params: dict = {}
    state = SimpleNamespace(options={}, cinema_servers=[{"id": "jf", "url": "http://jellyfin:8096", "api_key": "k"}])
    app = FastAPI()
    app.include_router(build_cinema_router(state, lambda: SimpleNamespace(user_id="u1", role="admin")))
    client = TestClient(app)

    monkeypatch.setattr(
        "server.media_hub.routes_cinema.pick_cinema_server",
        lambda *_a, **_kw: {"id": "jf", "url": "http://jellyfin:8096", "api_key": "k"},
    )
    monkeypatch.setattr("server.media_hub.routes_cinema.resolve_cinema_user_id", AsyncMock(return_value="u1"))

    class _OkResp:
        def raise_for_status(self):
            return None

        def json(self):
            return {"Items": [{"Id": "ep1", "Name": "Ep 1", "Type": "Episode"}]}

    class _Client:
        def __init__(self, *args, **kwargs):
            pass

        async def __aenter__(self):
            return self

        async def __aexit__(self, *args):
            return False

        async def get(self, _url, **kwargs):
            captured_params.update(kwargs.get("params") or {})
            return _OkResp()

    monkeypatch.setattr("server.media_hub.routes_cinema.httpx.AsyncClient", _Client)
    resp = client.get("/api/v1/cinema/continue-watching")
    assert resp.status_code == 200
    assert captured_params.get("IncludeItemTypes") == "Movie,Episode"
