# SPDX-License-Identifier: GPL-3.0-only
"""Regression tests for Jellyfin 503 prevention, DeviceProfile PlaybackInfo, YouTube InnerTube fallback, and Spotify/Music waterfall."""

from __future__ import annotations

import json
from types import SimpleNamespace
from typing import Any
from unittest.mock import AsyncMock, patch

import httpx
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from server.media_hub.cinema_watch_party import configured_cinema_servers
from server.media_hub.music_spotify_bridge import (
    extract_spotify_track_id,
    is_spotify_ref,
    normalize_spotify_track,
)
from server.media_hub.routes_cinema import build_cinema_router
from server.media_hub.routes_playback import build_playback_router
from server.media_hub.routes_video import build_video_router
from server.media_hub.video_innertube_fallback import resolve_video_innertube


def _dummy_user() -> SimpleNamespace:
    return SimpleNamespace(user_id="test-user", is_admin=True)


def test_configured_cinema_servers_env_fallback(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("JELLYFIN_URL", "https://jf.example.invalid/")
    monkeypatch.setenv("JELLYFIN_API_KEY", "test-jf-key")
    monkeypatch.delenv("EMBY_URL", raising=False)
    monkeypatch.delenv("EMBY_API_KEY", raising=False)
    state = SimpleNamespace(options={})
    servers = configured_cinema_servers(state)
    assert len(servers) == 1
    assert servers[0]["type"] == "jellyfin"
    assert servers[0]["url"] == "https://jf.example.invalid"
    assert servers[0]["api_key"] == "test-jf-key"


def test_cinema_playback_sends_device_profile_and_avoids_503(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("JELLYFIN_URL", "https://jf.example.invalid")
    monkeypatch.setenv("JELLYFIN_API_KEY", "test-jf-key")
    captured: dict[str, Any] = {}

    class _FakeResp:
        def __init__(self, payload: dict[str, Any] | list[Any], status_code: int = 200) -> None:
            self._payload = payload
            self.status_code = status_code

        def raise_for_status(self) -> None:
            if self.status_code >= 400:
                raise httpx.HTTPStatusError(
                    "err",
                    request=httpx.Request("GET", "https://jf.example.invalid"),
                    response=httpx.Response(self.status_code),
                )

        def json(self) -> Any:
            return self._payload

    class _FakeClient:
        def __init__(self, *args: Any, **kwargs: Any) -> None:
            pass

        async def __aenter__(self) -> _FakeClient:
            return self

        async def __aexit__(self, *args: Any) -> None:
            return None

        async def get(self, url: str, **kwargs: Any) -> _FakeResp:
            if url.endswith("/Users"):
                return _FakeResp([{"Id": "user-1"}])
            return _FakeResp({})

        async def post(self, url: str, **kwargs: Any) -> _FakeResp:
            captured["url"] = url
            captured["json"] = kwargs.get("json")
            return _FakeResp(
                {
                    "PlaySessionId": "ps-42",
                    "MediaSources": [
                        {
                            "Id": "ms-99",
                            "SupportsDirectPlay": True,
                            "SupportsTranscoding": True,
                            "TranscodingUrl": "/Videos/item1/master.m3u8?MediaSourceId=ms-99&PlaySessionId=ps-42",
                            "MediaStreams": [],
                        }
                    ],
                }
            )

    app = FastAPI()
    state = SimpleNamespace(options={})
    app.include_router(build_cinema_router(state, _dummy_user))
    client = TestClient(app)
    with patch("server.media_hub.routes_cinema.httpx.AsyncClient", _FakeClient):
        resp = client.get("/api/v1/cinema/playback/item1")
    assert resp.status_code == 200
    body = resp.json()
    assert body["configured"] is True
    assert body["media_source_id"] == "ms-99"
    assert body["play_session_id"] == "ps-42"
    assert "MediaSourceId=ms-99" in body["direct_stream_url"]
    assert body["hls_url"].startswith("https://jf.example.invalid/Videos/item1/master.m3u8")
    assert "DeviceProfile" in (captured.get("json") or {})


def test_cinema_playback_unconfigured_503_actionable_message(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("JELLYFIN_URL", raising=False)
    monkeypatch.delenv("JELLYFIN_API_KEY", raising=False)
    monkeypatch.delenv("EMBY_URL", raising=False)
    monkeypatch.delenv("EMBY_API_KEY", raising=False)
    app = FastAPI()
    app.include_router(build_cinema_router(SimpleNamespace(options={}), _dummy_user))
    resp = TestClient(app).get("/api/v1/cinema/playback/item1")
    assert resp.status_code == 503
    assert "JELLYFIN_URL" in resp.json()["detail"]


@pytest.mark.asyncio
async def test_innertube_fallback_resolves_video_and_audio() -> None:
    fake_payload = {
        "playabilityStatus": {"status": "OK"},
        "videoDetails": {"title": "Test Video", "author": "Demo", "channelId": "ch1", "lengthSeconds": "180"},
        "streamingData": {
            "formats": [
                {
                    "itag": 18,
                    "url": "https://cdn.example.invalid/video.mp4",
                    "mimeType": 'video/mp4; codecs="avc1.42001E, mp4a.40.2"',
                    "width": 640,
                    "height": 360,
                    "audioQuality": "AUDIO_QUALITY_LOW",
                    "bitrate": 500_000,
                }
            ],
            "adaptiveFormats": [
                {
                    "itag": 251,
                    "url": "https://cdn.example.invalid/audio.webm",
                    "mimeType": 'audio/webm; codecs="opus"',
                    "bitrate": 160_000,
                }
            ],
        },
    }

    def _handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(
            200, content=json.dumps(fake_payload).encode("utf-8"), headers={"Content-Type": "application/json"}
        )

    async with httpx.AsyncClient(transport=httpx.MockTransport(_handler)) as http:
        vid = await resolve_video_innertube("dQw4w9WgXcQ", audio_only=False, max_height=720, client=http)
        aud = await resolve_video_innertube("dQw4w9WgXcQ", audio_only=True, client=http)
    assert vid is not None and vid["url"] == "https://cdn.example.invalid/video.mp4"
    assert aud is not None and aud["url"] == "https://cdn.example.invalid/audio.webm"


def test_video_resolve_falls_back_from_ytdlp_to_innertube() -> None:
    app = FastAPI()
    state = SimpleNamespace(
        options={},
        extensions=SimpleNamespace(call_ordered=lambda *args, **kwargs: None),
    )
    app.include_router(build_video_router(state, _dummy_user))
    client = TestClient(app)
    with (
        patch("server.media_hub.routes_video.resolve_video_ytdlp", new=AsyncMock(return_value=None)),
        patch(
            "server.media_hub.routes_video.resolve_video_innertube",
            new=AsyncMock(
                return_value={
                    "video_id": "dQw4w9WgXcQ",
                    "url": "https://cdn.example.invalid/it-stream.mp4",
                    "mime_type": "video/mp4",
                    "headers": {},
                    "formats": [],
                    "audio_tracks": [],
                    "title": "InnerTube Hit",
                    "channel_name": "Channel",
                    "channel_id": "c1",
                    "duration_ms": 120000,
                    "thumbnail_url": "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
                    "is_live": False,
                    "source": "innertube_android_vr",
                }
            ),
        ),
        patch("server.media_hub.routes_video.fetch_sponsor_segments", new=AsyncMock(return_value=[])),
        patch("server.media_hub.routes_video.fetch_dearrow", new=AsyncMock(return_value={})),
        patch("server.media_hub.routes_video.fetch_ryd", new=AsyncMock(return_value={})),
    ):
        resp = client.get("/api/v1/video/resolve?id=dQw4w9WgXcQ")
    assert resp.status_code == 200
    body = resp.json()
    assert body["resolved"] is True
    assert body["source_tier"] == "innertube_android_vr"
    assert "innertube" in body["tried_tiers"]
    assert body["stream_url"] == "https://cdn.example.invalid/it-stream.mp4"


@pytest.mark.asyncio
async def test_spotify_ref_detection_and_oembed_normalization() -> None:
    track = {"uri": "spotify:track:4uLU6hMCjMI75M1A2tKUQC"}
    assert is_spotify_ref(track) is True
    assert extract_spotify_track_id(track["uri"]) == "4uLU6hMCjMI75M1A2tKUQC"

    def _handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(
            200,
            json={
                "title": "Demo Track",
                "author_name": "Demo Artist",
                "thumbnail_url": "https://img.example.invalid/a.jpg",
            },
        )

    async with httpx.AsyncClient(transport=httpx.MockTransport(_handler)) as http:
        norm = await normalize_spotify_track(track, client=http)
    assert norm["title"] == "Demo Track"
    assert norm["artist"] == "Demo Artist"
    assert norm["artwork_url"] == "https://img.example.invalid/a.jpg"


def test_resolve_audio_uses_builtin_fallback_without_extensions() -> None:
    class _FakeCache:
        async def record_play(self, track: dict[str, Any], **kwargs: Any) -> str:
            return "ckey-1"

        async def cache_stream(self, **kwargs: Any) -> None:
            return None

    state = SimpleNamespace(
        options={},
        ui_prefs={"monochrome_enabled": False, "jiosaavn_enabled": False},
        cache=_FakeCache(),
        extensions=SimpleNamespace(call_ordered=lambda *a, **k: None, emit_event=lambda *a, **k: None),
    )
    app = FastAPI()
    app.include_router(build_playback_router(state, _dummy_user))
    fallback = {
        "extension_id": "innertube_android_vr",
        "result": {
            "url": "https://audio.example.invalid/song.webm",
            "quality": "160k",
            "codec": "opus",
            "bitrate": 160,
            "lossless": False,
            "headers": {},
        },
    }
    with (
        patch(
            "server.media_hub.routes_playback._normalize_spotify_track",
            new=AsyncMock(return_value={"title": "Demo Track", "artist": "Demo Artist"}),
        ),
        patch("server.media_hub.routes_playback.resolve_waterfall_async", new=AsyncMock(return_value=None)),
        patch("server.media_hub.routes_playback._resolve_music_fallback_async", new=AsyncMock(return_value=fallback)),
    ):
        resp = TestClient(app).post("/api/v1/resolve/audio", json={"uri": "spotify:track:4uLU6hMCjMI75M1A2tKUQC"})
    assert resp.status_code == 200
    body = resp.json()
    assert body["resolved"] is True
    assert body["source"]["result"]["url"] == "https://audio.example.invalid/song.webm"


def test_spotify_regional_locale_url_matching() -> None:
    assert extract_spotify_track_id("https://open.spotify.com/intl-pt-br/track/4uLU6hMCjMI75M1A2tKUQC") == "4uLU6hMCjMI75M1A2tKUQC"
    assert extract_spotify_track_id("https://open.spotify.com/intl-es-419/track/4uLU6hMCjMI75M1A2tKUQC") == "4uLU6hMCjMI75M1A2tKUQC"


@pytest.mark.asyncio
async def test_spotify_embed_fallback_when_oembed_fails() -> None:
    next_data = {
        "props": {
            "pageProps": {
                "state": {
                    "data": {
                        "entity": {
                            "name": "Embed Title",
                            "artists": [{"name": "Embed Artist"}],
                            "visualIdentity": {"image": [{"url": "https://img.example.invalid/emb.jpg"}]},
                        }
                    }
                }
            }
        }
    }
    html = f'<html><script id="__NEXT_DATA__" type="application/json">{json.dumps(next_data)}</script></html>'

    def _handler(request: httpx.Request) -> httpx.Response:
        if "oembed" in str(request.url):
            return httpx.Response(429, text="rate limited")
        if "/embed/track/" in str(request.url):
            return httpx.Response(200, text=html)
        return httpx.Response(404)

    async with httpx.AsyncClient(transport=httpx.MockTransport(_handler)) as http:
        norm = await normalize_spotify_track({"uri": "spotify:track:4uLU6hMCjMI75M1A2tKUQC"}, client=http)
    assert norm["title"] == "Embed Title"
    assert norm["artist"] == "Embed Artist"
    assert norm["artwork_url"] == "https://img.example.invalid/emb.jpg"


@pytest.mark.asyncio
async def test_innertube_prefers_original_audio_and_invalidates_visitor_cache() -> None:
    from server.media_hub import video_innertube_fallback as mod

    mod._VISITOR_CACHE["VISIONOS"] = ("poisoned-visitor", 9e12)
    calls = {"player": 0}

    def _handler(request: httpx.Request) -> httpx.Response:
        if "/visitor_id" in str(request.url):
            return httpx.Response(200, json={"responseContext": {"visitorData": "fresh-visitor"}})
        calls["player"] += 1
        if calls["player"] == 1:
            return httpx.Response(200, json={"playabilityStatus": {"status": "LOGIN_REQUIRED"}})
        return httpx.Response(
            200,
            json={
                "playabilityStatus": {"status": "OK"},
                "videoDetails": {"title": "Audio Test", "author": "Artist", "lengthSeconds": "180"},
                "streamingData": {
                    "adaptiveFormats": [
                        {
                            "url": "https://cdn.example.invalid/dubbed.webm",
                            "mimeType": "audio/webm; codecs=\"opus\"",
                            "bitrate": 256000,
                            "audioTrack": {"displayName": "English (auto-dubbed)", "audioIsDefault": False},
                        },
                        {
                            "url": "https://cdn.example.invalid/orig.webm",
                            "mimeType": "audio/webm; codecs=\"opus\"",
                            "bitrate": 160000,
                            "audioTrack": {"displayName": "German original", "audioIsDefault": True},
                        },
                    ]
                },
            },
        )

    async with httpx.AsyncClient(transport=httpx.MockTransport(_handler)) as http:
        res = await resolve_video_innertube("dQw4w9WgXcQ", audio_only=True, client=http)
    assert "VISIONOS" not in mod._VISITOR_CACHE
    assert res is not None
    assert res["url"] == "https://cdn.example.invalid/orig.webm"
