# SPDX-License-Identifier: GPL-3.0-only
"""Tests for unified TV inline preview resolver, signed HLS proxy, and video preview redirect."""

from __future__ import annotations

import json
import time
from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock, patch

from fastapi import APIRouter, FastAPI, HTTPException, Request
from fastapi.testclient import TestClient
from server.media_hub.auth import AuthPrincipal
from server.media_hub.routes_preview import (
    _mint_preview_token,
    build_preview_router,
    clear_preview_cache,
    register_preview_resolver,
    unregister_preview_resolver,
)
from server.media_hub.video_feed_routes import attach_video_feed_routes


def _make_app() -> tuple[TestClient, SimpleNamespace]:
    clear_preview_cache()

    def _get_user(request: Request) -> AuthPrincipal:
        if request.headers.get("Authorization") != "Bearer test-token":
            raise HTTPException(status_code=401, detail="Authentication required")
        return AuthPrincipal(user_id="viewer", role="owner", provider="test")

    state = SimpleNamespace(
        jwt_secret="preview-test-signing-key",
        options={
            "jellyfin_url": "http://192.0.2.10:8096",
            "jellyfin_api_key": "jf-test-key",
        },
        extensions=SimpleNamespace(call_ordered=lambda *_a, **_kw: None),
    )
    app = FastAPI()
    app.include_router(build_preview_router(state, _get_user))
    video_router = APIRouter(prefix="/api/v1/video")
    attach_video_feed_routes(video_router, state, [], _get_user, lambda _s: [])
    app.include_router(video_router)
    return TestClient(app), state


def test_preview_resolve_requires_auth() -> None:
    client, _ = _make_app()
    assert client.get("/api/v1/media/preview/resolve?source_plugin=jellyfin&item_id=abc").status_code == 401


def test_preview_resolve_jellyfin_signed_proxy_zero_leak_and_deep_link() -> None:
    client, state = _make_app()
    headers = {"Authorization": "Bearer test-token"}
    fake_resp = MagicMock()
    fake_resp.status_code = 200
    fake_resp.json.return_value = {"PlaySessionId": "ps-42", "MediaSources": [{"Id": "ms-9"}]}
    fake_client = AsyncMock()
    fake_client.post.return_value = fake_resp
    fake_client.__aenter__.return_value = fake_client
    fake_client.__aexit__.return_value = None

    with (
        patch("server.media_hub.routes_preview.resolve_cinema_user_id", new=AsyncMock(return_value="u1")),
        patch("server.media_hub.routes_preview.httpx.AsyncClient", return_value=fake_client),
    ):
        resp = client.get(
            "/api/v1/media/preview/resolve",
            params={
                "source_plugin": "jellyfin",
                "item_id": "series-1",
                "episode_id": "ep-99",
                "resume_position_ms": 15000,
                "max_height": 720,
            },
            headers=headers,
        )
    assert resp.status_code == 200
    body = resp.json()
    raw_json = json.dumps(body)
    assert "jf-test-key" not in raw_json
    assert "192.0.2.10" not in raw_json
    assert "api_key" not in raw_json
    assert body["resolved_item_id"] == "ep-99"
    assert body["suppress_progress_reporting"] is True
    assert body["muted"] is True
    assert body["is_trailer"] is False
    assert body["start_time_ticks"] == 15000 * 10_000
    assert body["preview_stream_url"].startswith("/api/v1/media/preview/stream/")
    assert body["stream_url"] == body["preview_stream_url"]
    assert body["handoff_token"].startswith("prev_jellyfin_ep-99_")
    assert body["fullscreen_deep_link"] == "faserf-app://cinema/play?id=ep-99&startMs=15000"

    # Proxy HLS manifest rewrites relative, absolute, and URI= references without leaking secrets
    token = body["preview_stream_url"].rsplit("/", 1)[-1]
    manifest = (
        "#EXTM3U\n"
        '#EXT-X-MAP:URI="http://192.0.2.10:8096/Videos/ep-99/hls1/init.mp4?api_key=jf-test-key"\n'
        "#EXTINF:6.0,\n"
        "hls1/main.m3u8?api_key=jf-test-key&MediaSourceId=ms-9\n"
        "#EXTINF:6.0,\n"
        "/Videos/ep-99/hls1/seg0.ts?api_key=jf-test-key\n"
    )
    proxy_resp = MagicMock()
    proxy_resp.status_code = 200
    proxy_resp.headers = {"content-type": "application/vnd.apple.mpegurl"}
    proxy_resp.text = manifest
    proxy_client = AsyncMock()
    proxy_client.get.return_value = proxy_resp
    proxy_client.__aenter__.return_value = proxy_client
    proxy_client.__aexit__.return_value = None

    with patch("server.media_hub.routes_preview.httpx.AsyncClient", return_value=proxy_client):
        m_res = client.get(f"/api/v1/media/preview/stream/{token}")
    assert m_res.status_code == 200
    assert "jf-test-key" not in m_res.text
    assert "192.0.2.10" not in m_res.text
    assert "api_key" not in m_res.text
    assert f"/api/v1/media/preview/stream/{token}?path=" in m_res.text
    call_kwargs = proxy_client.get.call_args.kwargs
    assert call_kwargs["headers"]["X-Emby-Token"] == "jf-test-key"
    assert ("ReportProgress", "false") in call_kwargs["params"]

    # Binary segment proxy returns bytes cleanly
    seg_resp = MagicMock()
    seg_resp.status_code = 200
    seg_resp.headers = {"content-type": "video/mp2t"}
    seg_resp.content = b"\x47\x40\x00\x10demo-ts"
    proxy_client.get.return_value = seg_resp
    with patch("server.media_hub.routes_preview.httpx.AsyncClient", return_value=proxy_client):
        s_res = client.get(f"/api/v1/media/preview/stream/{token}", params={"path": "hls1/seg0.ts"})
    assert s_res.status_code == 200
    assert s_res.content == b"\x47\x40\x00\x10demo-ts"

    # Reject tampered, expired, and traversal/SSRF paths
    assert client.get(f"/api/v1/media/preview/stream/{token}dead").status_code == 403
    expired_tok = _mint_preview_token(state, {"server_id": "", "item_id": "ep-99"}, ttl_sec=-10)
    assert int(time.time()) > 0
    assert client.get(f"/api/v1/media/preview/stream/{expired_tok}").status_code == 403
    assert client.get(f"/api/v1/media/preview/stream/{token}", params={"path": "../secret"}).status_code == 400
    assert client.get(f"/api/v1/media/preview/stream/{token}", params={"path": "%2e%2e/secret"}).status_code == 400
    assert (
        client.get(
            f"/api/v1/media/preview/stream/{token}",
            params={"path": "http://192.0.2.99/evil"},
        ).status_code
        == 400
    )


def test_preview_resolve_video_hub_caches_and_falls_back_to_storyboard() -> None:
    client, _ = _make_app()
    headers = {"Authorization": "Bearer test-token"}
    mock_resolve = AsyncMock(
        return_value={
            "title": "Demo Video",
            "duration_ms": 60000,
            "url": "https://cdn.example.test/video.mp4",
            "formats": [{"is_muxed": True, "height": 360, "url": "https://cdn.example.test/preview360.mp4"}],
        }
    )
    with patch("server.media_hub.routes_preview.resolve_video_ytdlp", new=mock_resolve):
        r1 = client.get(
            "/api/v1/media/preview/resolve",
            params={"source_plugin": "video-hub", "item_id": "dQw4w9WgXcQ", "resume_position_ms": 4200},
            headers=headers,
        )
        r2 = client.get(
            "/api/v1/media/preview/resolve",
            params={"source_plugin": "video-hub", "item_id": "dQw4w9WgXcQ"},
            headers=headers,
        )
    assert r1.status_code == 200 and r2.status_code == 200
    assert r1.json()["preview_kind"] == "stream"
    assert r1.json()["is_trailer"] is False
    assert r1.json()["stream_url"] == r1.json()["preview_stream_url"]
    assert "/api/v1/video/proxy" in r1.json()["preview_stream_url"]
    assert r1.json()["fullscreen_deep_link"] == "faserf-app://video/play?id=dQw4w9WgXcQ&startMs=4200"
    assert mock_resolve.await_count == 1

    clear_preview_cache()
    with patch("server.media_hub.routes_preview.resolve_video_ytdlp", new=AsyncMock(return_value=None)):
        fb = client.get(
            "/api/v1/media/preview/resolve",
            params={"source_plugin": "video-hub", "item_id": "dQw4w9WgXcQ"},
            headers=headers,
        )
    assert fb.status_code == 200
    assert fb.json()["preview_kind"] == "storyboard"
    assert fb.json()["storyboard"]["frames"]


def test_preview_resolve_seerr_and_custom_plugin_registry() -> None:
    client, _ = _make_app()
    headers = {"Authorization": "Bearer test-token"}

    direct = client.get(
        "/api/v1/media/preview/resolve",
        params={"source_plugin": "seerr", "item_id": "tmdb-1", "trailer_url": "https://cdn.example.test/t.mp4"},
        headers=headers,
    )
    assert direct.status_code == 200
    assert direct.json()["preview_stream_url"] == "https://cdn.example.test/t.mp4"
    assert direct.json()["stream_url"] == "https://cdn.example.test/t.mp4"
    assert direct.json()["is_trailer"] is True
    assert direct.json()["fullscreen_deep_link"] == "faserf-app://cinema/play?id=tmdb-1"

    empty = client.get(
        "/api/v1/media/preview/resolve",
        params={"source_plugin": "seerr", "item_id": "tmdb-2"},
        headers=headers,
    )
    assert empty.status_code == 200
    assert empty.json()["preview_available"] is False
    assert empty.json()["is_trailer"] is True
    assert empty.json()["fullscreen_deep_link"] == "faserf-app://cinema/play?id=tmdb-2"

    assert (
        client.get("/api/v1/media/preview/resolve?source_plugin=unknown-plug&item_id=x", headers=headers).status_code
        == 404
    )

    async def _custom_resolver(_state, req):
        return {"ok": True, "source_plugin": "custom-plug", "item_id": req["item_id"], "preview_kind": "stream"}

    register_preview_resolver("custom-plug", _custom_resolver)
    try:
        custom = client.get(
            "/api/v1/media/preview/resolve?source_plugin=custom-plug&item_id=42",
            headers=headers,
        )
        assert custom.status_code == 200
        assert custom.json()["source_plugin"] == "custom-plug"
    finally:
        unregister_preview_resolver("custom-plug")


def test_video_preview_route_redirects_by_default_and_json_on_query() -> None:
    client, _ = _make_app()
    mock_resolve = AsyncMock(
        return_value={
            "title": "Sample",
            "duration_ms": 15000,
            "url": "https://cdn.example.test/sample.mp4",
            "formats": [{"is_muxed": True, "height": 360, "url": "https://cdn.example.test/sample360.mp4"}],
        }
    )
    with patch("server.media_hub.video_feed_routes.resolve_video_ytdlp", new=mock_resolve):
        redir = client.get("/api/v1/video/preview?id=dQw4w9WgXcQ", follow_redirects=False)
        assert redir.status_code == 302
        assert "/api/v1/video/proxy" in redir.headers["location"]

        js = client.get("/api/v1/video/preview?id=dQw4w9WgXcQ&format=json")
        assert js.status_code == 200
        assert js.json()["kind"] == "stream"
        assert "/api/v1/video/proxy" in js.json()["preview_stream_url"]
