# SPDX-License-Identifier: GPL-3.0-only
"""Tests & contract checks for /api/v1/switch/* Hub proxy, DB registry, and audio resolver."""

from __future__ import annotations

from pathlib import Path
from types import SimpleNamespace
from unittest.mock import AsyncMock, patch

import pytest
from fastapi import FastAPI, HTTPException, Request
from fastapi.testclient import TestClient
from server.media_hub.cinema_playback_profile import format_cinema_playback_response
from server.media_hub.db import DatabaseManager
from server.media_hub.routes_switch import (
    _is_safe_audio_url,
    build_switch_router,
    resolve_track_audio_url,
)
from server.media_hub.tv_pairing import TvPairingStore


def _make_client(*, authed: bool = True, mqtt_host: str = "192.0.2.10", db: DatabaseManager | None = None) -> TestClient:
    fake_state = SimpleNamespace(
        version="0.10.2",
        db=db,
        options={"jellyfin_url": "http://192.0.2.5:8096"},
        mqtt_companion=SimpleNamespace(
            enabled=bool(mqtt_host),
            bus=SimpleNamespace(_broker_info={"host": mqtt_host, "port": 1883}),
        ),
    )

    def _resolve_user(request: Request) -> dict[str, str]:
        if not authed and not request.headers.get("authorization"):
            raise HTTPException(status_code=401, detail="Unauthorized")
        return {"user_id": "tester"}

    app = FastAPI()
    app.include_router(build_switch_router(fake_state, _resolve_user))
    return TestClient(app)


def test_switch_bootstrap_returns_mqtt_and_endpoints() -> None:
    client = _make_client()
    resp = client.get("/api/v1/switch/bootstrap")
    assert resp.status_code == 200
    data = resp.json()
    assert data["hub_version"] == "0.10.2"
    assert data["mqtt"]["enabled"] is True
    assert data["mqtt"]["host"] == "192.0.2.10"
    assert data["mqtt"]["topic_prefix"] == "cevlon/device"
    assert "jellyfin" in data["capabilities"]
    assert "youtube" in data["capabilities"]
    assert "libtesla_hud" in data["capabilities"]
    eps = data["endpoints"]
    assert eps["audio_stream"] == "/api/v1/switch/audio-stream"
    assert eps["youtube_search"] == "/api/v1/video/search"
    assert eps["cinema_search"] == "/api/v1/cinema/search"
    assert eps["music_library"] == "/api/v1/library"
    assert eps["music_resolve"] == "/api/v1/resolve/audio"
    assert eps["switch_register"] == "/api/v1/switch/register"


def test_switch_auth_required() -> None:
    client = _make_client(authed=False)
    assert client.get("/api/v1/switch/bootstrap").status_code == 401
    assert client.get("/api/v1/switch/audio-stream?track_id=abc").status_code == 401
    assert client.post("/api/v1/switch/register", json={"device_id": "sw1"}).status_code == 401
    assert client.get("/api/v1/switch/devices").status_code == 401


@pytest.mark.asyncio
async def test_switch_device_db_persistence(tmp_path: Path) -> None:
    db = DatabaseManager(tmp_path / "hub.db")
    await db.initialize()
    try:
        client = _make_client(db=db)
        reg = client.post(
            "/api/v1/switch/register",
            json={
                "device_id": "switch_oled",
                "device_name": "Living Room Switch",
                "app_version": "1.0.0",
                "ulaunch_active": False,
                "bg_music_active": True,
                "bg_music_title": "Synthwave",
                "capabilities": ["ha_mqtt", "bg_music", "libtesla_hud"],
            },
        )
        assert reg.status_code == 200
        assert reg.json()["ok"] is True

        listed = client.get("/api/v1/switch/devices")
        assert listed.status_code == 200
        devices = listed.json()["devices"]
        assert len(devices) == 1
        assert devices[0]["device_id"] == "switch_oled"
        assert devices[0]["bg_music_active"] is True
        assert devices[0]["bg_music_title"] == "Synthwave"
        assert "libtesla_hud" in devices[0]["capabilities"]
    finally:
        await db.close()


@pytest.mark.asyncio
async def test_switch_audio_track_resolver_uses_db_and_waterfall(tmp_path: Path) -> None:
    db = DatabaseManager(tmp_path / "hub_audio.db")
    await db.initialize()
    try:
        await db.upsert(
            "track_stats",
            "canonical_key",
            {
                "canonical_key": "track_db_1",
                "title": "Sample Track",
                "artist": "Sample Artist",
                "best_url": "https://example.org/db-track.mp3",
            },
        )
        st = SimpleNamespace(db=db, extensions=None)
        assert await resolve_track_audio_url(st, "track_db_1") == "https://example.org/db-track.mp3"

        cand = SimpleNamespace(stream_url="https://example.org/wf-track.flac")
        with patch("server.media_hub.routes_switch.resolve_waterfall_async", new=AsyncMock(return_value=cand)):
            assert await resolve_track_audio_url(st, "track_missing") == "https://example.org/wf-track.flac"
    finally:
        await db.close()


def test_switch_audio_stream_rejects_bad_urls() -> None:
    client = _make_client()
    assert client.get("/api/v1/switch/audio-stream").status_code == 400
    assert client.get("/api/v1/switch/audio-stream?url=file:///etc/passwd").status_code == 400
    assert client.get("/api/v1/switch/audio-stream?url=http://127.0.0.1:8198/secret").status_code == 400
    assert client.get("/api/v1/switch/audio-stream?url=http://169.254.169.254/latest").status_code == 400


def test_safe_audio_url_validator() -> None:
    assert _is_safe_audio_url("https://example.org/track.mp3") is True
    assert _is_safe_audio_url("http://localhost:8096/audio") is False
    assert _is_safe_audio_url("http://93.184.216.34/stream.mp3") is True
    assert _is_safe_audio_url("http://198.51.100.5/stream.mp3", allow_private=True) is True
    private_url = f"http://{'.'.join(('10', '0', '0', '5'))}/stream.mp3"
    assert _is_safe_audio_url(private_url, allow_private=False) is False
    assert _is_safe_audio_url(private_url, allow_private=True) is True


def test_switch_hub_response_contracts() -> None:
    """Guard contract keys consumed by switch-ulaunch C++17 parsers."""
    pair_store = TvPairingStore()
    with patch("server.media_hub.tv_pairing._render_qr_base64", return_value="Q2V2bG9u"):
        sess = pair_store.create("http://192.0.2.10:8198", device_name="Switch OLED")
    assert "approve_url" in sess and sess["approve_url"].startswith("http://192.0.2.10:8198/?tv_pair=")
    assert sess["qr_png_base64"] == "Q2V2bG9u"
    assert "token" in sess and "user_code" in sess

    pb = format_cinema_playback_response(
        {"id": "srv1", "url": "http://192.0.2.5:8096", "api_key": "k"},
        "item42",
        {"MediaSources": [{"Id": "src42"}]},
    )
    assert "direct_stream_url" in pb and "item42" in pb["direct_stream_url"]
    assert "hls_url" in pb and "master.m3u8" in pb["hls_url"]
