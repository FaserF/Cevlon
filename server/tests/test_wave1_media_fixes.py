# SPDX-License-Identifier: GPL-3.0-only
"""Regression tests for Wave 1A media, stream proxy, auth, and vault fixes."""

from __future__ import annotations

import asyncio
from pathlib import Path
from unittest.mock import AsyncMock, patch

from fastapi import FastAPI
from fastapi.testclient import TestClient
from server.media_hub.auth import AuthPrincipal
from server.media_hub.music_spotify_bridge import extract_spotify_track_id, normalize_spotify_track
from server.media_hub.routes_cinema_vault import CinemaTrackersVault, build_cinema_vault_router
from server.media_hub.routes_shorts import _ALLOWED_MEDIA_CDN_SUFFIXES, build_shorts_router
from server.media_hub.stream_helpers import is_safe_public_url
from server.media_hub.video_proxy_helpers import is_allowed_video_proxy_url
from server.media_hub.youtube_jellyfin_adapter import try_plugin_resolve


def test_bare_spotify_id_extraction():
    sp_id = "4uLU6hMCjMI75M1A2tKUQC"
    assert extract_spotify_track_id(sp_id, allow_bare=False) == ""
    assert extract_spotify_track_id(sp_id, allow_bare=True) == sp_id
    assert extract_spotify_track_id(f"spotify:track:{sp_id}") == sp_id
    assert extract_spotify_track_id(f"https://open.spotify.com/track/{sp_id}") == sp_id


def test_stream_helpers_allows_trusted_origin_only():
    local_jf = "http://jellyfin.local:8096"
    assert not is_safe_public_url(f"{local_jf}/Audio/123/stream")
    assert is_safe_public_url(f"{local_jf}/Audio/123/stream", trusted_origins=(local_jf,))
    assert not is_safe_public_url("http://other.local:8096/Audio/123/stream", trusted_origins=(local_jf,))


def test_video_proxy_allows_shorts_cdn_suffixes():
    assert not is_allowed_video_proxy_url("https://scontent.cdninstagram.com/v/t50/clip.mp4")
    assert is_allowed_video_proxy_url(
        "https://scontent.cdninstagram.com/v/t50/clip.mp4",
        extra_allowed_suffixes=_ALLOWED_MEDIA_CDN_SUFFIXES,
    )
    assert not is_allowed_video_proxy_url(
        "http://scontent.cdninstagram.com/v/t50/clip.mp4",
        extra_allowed_suffixes=_ALLOWED_MEDIA_CDN_SUFFIXES,
    )


def test_shorts_proxy_passes_request_then_url():
    captured: list[tuple[object, object]] = []

    async def fake_proxy(req, url, *, extra_allowed_suffixes=()):
        from fastapi.responses import Response

        captured.append((req, url))
        return Response(content=b"ok", status_code=200)

    app = FastAPI()
    app.include_router(build_shorts_router(object(), lambda: AuthPrincipal(user_id="u1", role="user")))
    with patch("server.media_hub.routes_shorts.proxy_video_stream", side_effect=fake_proxy):
        client = TestClient(app)
        resp = client.get("/api/v1/shorts/proxy?url=https://video.tiktokcdn.com/clip.mp4")
    assert resp.status_code == 200
    assert len(captured) == 1
    assert isinstance(captured[0][1], str)
    assert captured[0][1] == "https://video.tiktokcdn.com/clip.mp4"


def test_cinema_vault_requires_admin_and_uses_v3_hmac(tmp_path: Path):
    vault_file = tmp_path / "vault.enc"
    vault = CinemaTrackersVault(vault_file, b"test-secret-bytes")
    vault.upsert("seerr", {"api_key": "abc123456"}, enabled=True)
    raw = vault_file.read_bytes()
    assert raw.startswith(b"v3:")
    vault.upsert("seerr", {"api_key": "abc123456"}, enabled=True)
    assert vault_file.read_bytes() != raw  # per-write random nonce + HMAC tag

    class FakeState:
        class _Auth:
            _secret = b"test-secret-bytes"

        class _Vault:
            vault_file = tmp_path / "main.enc"

        auth = _Auth()
        vault = _Vault()

    app = FastAPI()
    app.include_router(build_cinema_vault_router(FakeState(), lambda: AuthPrincipal(user_id="u1", role="user")))
    client = TestClient(app)
    assert client.get("/api/v1/cinema/trackers-vault").status_code == 403


def test_youtube_jellyfin_adapter_returns_full_manifest_schema():
    class FakeState:
        options = {"youtube_backend": "jellyfin_plugin", "jellyfin_url": "http://jf.example:8096", "jellyfin_api_key": "k"}

    fake_info = {"video_id": "abcDEF12345", "hls_url": "http://jf.example:8096/master.m3u8", "audio_url": "http://jf.example:8096/audio.m4a"}
    with (
        patch("server.media_hub.youtube_jellyfin_adapter.fetch_plugin_stream_info", new=AsyncMock(return_value=fake_info)),
        patch("server.media_hub.youtube_jellyfin_adapter.fetch_plugin_sponsorblock", new=AsyncMock(return_value=[])),
        patch("server.media_hub.youtube_jellyfin_adapter.fetch_plugin_ryd", new=AsyncMock(return_value={})),
    ):
        res = asyncio.run(try_plugin_resolve(FakeState(), "abcDEF12345"))
    assert res is not None
    for key in ("resolved", "video_streams", "formats", "audio_tracks", "duration_ms", "subtitles", "headers"):
        assert key in res
    assert res["resolved"] is True
    assert len(res["video_streams"]) == 1


def test_normalize_spotify_bare_id_when_source_spotify():
    class _FakeResp:
        status_code = 200

        def json(self):
            return {"title": "Never Gonna Give You Up", "author_name": "Rick Astley", "thumbnail_url": "https://i.scdn.co/a.jpg"}

    class _FakeClient:
        async def get(self, url):
            assert "4uLU6hMCjMI75M1A2tKUQC" in url
            return _FakeResp()

    out = asyncio.run(
        normalize_spotify_track({"id": "4uLU6hMCjMI75M1A2tKUQC", "source": "spotify"}, client=_FakeClient())
    )
    assert out["title"] == "Never Gonna Give You Up"
    assert out["artist"] == "Rick Astley"
