# SPDX-License-Identifier: GPL-3.0-only
"""Tests for zero-touch TV QR pairing, auto mode selection, and AccountSync handoff."""

from __future__ import annotations

from dataclasses import dataclass
from types import SimpleNamespace

from fastapi import FastAPI
from fastapi.testclient import TestClient
from server.media_hub.routes_tv_pair import build_tv_pair_router
from server.media_hub.tv_pairing import TvPairingStore, normalize_operating_mode


@dataclass
class _FakePrincipal:
    user_id: str = "u-owner"
    display_name: str = "Owner"
    role: str = "owner"

    @property
    def is_admin(self) -> bool:
        return self.role in ("owner", "admin")


class _FakeAuth:
    def resolve_request(self, request, supervisor_token: str = ""):
        if request.headers.get("Authorization") == "Bearer valid":
            return _FakePrincipal()
        return None

    def issue_session_cookie(self, principal):
        return f"cookie-{principal.user_id}"

    def issue_device_token(self, principal, device_name: str = "TV"):
        return f"devtok-{principal.user_id}-{device_name}"


class _FakeAccountSync:
    def get_snapshot(self, user_id: str, include_secrets: bool = False):
        return {
            "user_id": user_id,
            "accounts": {
                "home_assistant": {"enabled": True, "deleted": False},
                "jellyfin": {"enabled": True, "deleted": False},
                "spotify": {"enabled": True, "deleted": False},
                "disabled_prov": {"enabled": False, "deleted": False},
            },
        }


def _make_client() -> TestClient:
    app = FastAPI()
    state = SimpleNamespace(
        auth=_FakeAuth(),
        account_sync=_FakeAccountSync(),
        public_url="https://hub.example.test",
        ha_url="http://homeassistant.local:8123",
        port=8198,
    )
    app.include_router(build_tv_pair_router(state, TvPairingStore()))
    return TestClient(app)


def test_normalize_operating_mode():
    assert normalize_operating_mode("cast-only") == "cast_only"
    assert normalize_operating_mode("chromecast") == "cast_only"
    assert normalize_operating_mode("full_tv") == "full_tv"
    assert normalize_operating_mode("invalid", fallback="full_tv") == "full_tv"


def test_zero_touch_defaults_to_cast_only_and_returns_synced_providers(monkeypatch):
    monkeypatch.setattr("server.media_hub.tv_pairing._render_qr_base64", lambda _payload: "fake-qr-b64")
    client = _make_client()
    started = client.post("/api/v1/auth/tv/pair/start", json={"device_name": "Living Room HDMI"})
    assert started.status_code == 200
    data = started.json()
    assert data["default_mode"] == "cast_only"
    assert data["had_local_remote"] is False

    token = data["token"]
    info = client.get(f"/api/v1/auth/tv/pair/info?token={token}", headers={"Authorization": "Bearer valid"})
    assert info.status_code == 200
    assert info.json()["default_mode"] == "cast_only"
    assert info.json()["synced_providers"] == ["home_assistant", "jellyfin", "spotify"]

    approved = client.post(
        "/api/v1/auth/tv/pair/approve",
        json={"token": token, "sync_accounts": True},
        headers={"Authorization": "Bearer valid"},
    )
    assert approved.status_code == 200
    assert approved.json()["operating_mode"] == "cast_only"

    polled = client.post("/api/v1/auth/tv/pair/poll", json={"token": token})
    assert polled.status_code == 200
    body = polled.json()
    assert body["status"] == "approved"
    assert body["operating_mode"] == "cast_only"
    assert body["synced_providers"] == ["home_assistant", "jellyfin", "spotify"]
    assert body["hub_url"] == "https://hub.example.test"
    assert body["ha_url"] == "http://homeassistant.local:8123"


def test_remote_interaction_defaults_to_full_tv_and_allows_override(monkeypatch):
    monkeypatch.setattr("server.media_hub.tv_pairing._render_qr_base64", lambda _payload: "fake-qr-b64")
    client = _make_client()
    started = client.post(
        "/api/v1/auth/tv/pair/start",
        json={"had_local_remote": True, "device_name": "Bedroom TV"},
    )
    assert started.status_code == 200
    data = started.json()
    assert data["default_mode"] == "full_tv"
    token = data["token"]

    approved = client.post(
        "/api/v1/auth/tv/pair/approve",
        json={"token": token, "operating_mode": "cast_only"},
        headers={"Authorization": "Bearer valid"},
    )
    assert approved.status_code == 200
    assert approved.json()["operating_mode"] == "cast_only"

    polled = client.post("/api/v1/auth/tv/pair/poll", json={"token": token})
    assert polled.status_code == 200
    assert polled.json()["operating_mode"] == "cast_only"
    assert polled.json()["had_local_remote"] is True
