"""Tests for the stateless GitHub Gist OAuth Device Flow CORS relay."""

from __future__ import annotations

from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

from fastapi import FastAPI
from fastapi.testclient import TestClient
from server.media_hub.github_device_relay import poll_gist_device_flow, start_gist_device_flow
from server.media_hub.routes_backups import build_backups_router


def _build_client(tmp_path: Path) -> TestClient:
    app = FastAPI()
    state = SimpleNamespace(options={"launcher_backup_max_count": 1})
    app.include_router(build_backups_router(state, lambda: {"user_id": "tester"}, tmp_path))
    return TestClient(app)


def test_device_relay_start_requests_gist_scope() -> None:
    captured: dict[str, object] = {}

    def fake_post(url: str, fields: dict[str, str]) -> dict[str, object]:
        captured["url"] = url
        captured["fields"] = fields
        return {
            "device_code": "dc_abc",
            "user_code": "WXYZ-1234",
            "verification_uri": "https://github.com/login/device",
            "expires_in": 900,
            "interval": 5,
        }

    with patch("server.media_hub.github_device_relay._post_form", side_effect=fake_post):
        res = start_gist_device_flow(client_id="cid_test", scope="gist")

    assert res["ok"] is True
    assert res["user_code"] == "WXYZ-1234"
    assert res["device_code"] == "dc_abc"
    assert captured["fields"] == {"client_id": "cid_test", "scope": "gist"}


def test_device_relay_poll_states_and_stateless_routes(tmp_path: Path) -> None:
    client = _build_client(tmp_path)

    bad = client.post("/api/v1/launcher/backups/github/device/poll", json={})
    assert bad.status_code == 400

    with patch(
        "server.media_hub.github_device_relay._post_form",
        return_value={"error": "authorization_pending"},
    ):
        pending = client.post(
            "/api/v1/launcher/backups/github/device/poll",
            json={"device_code": "dc_1"},
        )
    assert pending.status_code == 200
    assert pending.json()["ok"] is False
    assert pending.json()["status"] == "authorization_pending"

    with patch(
        "server.media_hub.github_device_relay._post_form",
        return_value={"error": "slow_down"},
    ):
        slow = poll_gist_device_flow("dc_1")
    assert slow["status"] == "slow_down"

    with (
        patch(
            "server.media_hub.github_device_relay._post_form",
            return_value={"access_token": "gho_stateless_token", "scope": "gist", "token_type": "bearer"},
        ),
        patch(
            "server.media_hub.github_device_relay._fetch_user",
            return_value={"login": "alice", "name": "Alice", "avatar_url": "https://example.invalid/a.png"},
        ),
    ):
        ok_resp = client.post(
            "/api/v1/launcher/backups/github/device/poll",
            json={"device_code": "dc_1"},
        )

    assert ok_resp.status_code == 200
    body = ok_resp.json()
    assert body["ok"] is True
    assert body["status"] == "authorized"
    assert body["access_token"] == "gho_stateless_token"
    assert body["user"]["login"] == "alice"

    # Strictly stateless: no files created inside launcher_backups data_dir.
    files = [p for p in tmp_path.rglob("*") if p.is_file()]
    assert files == []
