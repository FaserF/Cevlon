# SPDX-License-Identifier: GPL-3.0-only
"""Tests for /api/v1/switch/* Hub proxy routes."""

from __future__ import annotations

from types import SimpleNamespace

from fastapi import FastAPI, HTTPException, Request
from fastapi.testclient import TestClient
from server.media_hub.routes_switch import _is_safe_audio_url, build_switch_router


def _make_client(*, authed: bool = True, mqtt_host: str = "192.0.2.10") -> TestClient:
    fake_state = SimpleNamespace(
        version="0.10.2",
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
    assert data["endpoints"]["audio_stream"] == "/api/v1/switch/audio-stream"


def test_switch_bootstrap_requires_auth() -> None:
    client = _make_client(authed=False)
    assert client.get("/api/v1/switch/bootstrap").status_code == 401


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
