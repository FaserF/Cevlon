# SPDX-License-Identifier: GPL-3.0-only
"""Tests for unified Launcher-user Account Hub, pure-HTTP verification, and CDP-free cookie login."""

from __future__ import annotations

import asyncio
from pathlib import Path
from types import SimpleNamespace
from typing import Any

import httpx
import pytest
from fastapi import FastAPI, Request
from fastapi.testclient import TestClient
from server.media_hub import provider_auth_verifier as verifier
from server.media_hub.account_sync import AccountSyncStore
from server.media_hub.auth import AuthManager, AuthPrincipal, require_principal
from server.media_hub.provider_auth_verifier import ProviderOAuthConfigStore
from server.media_hub.routes_accounts import build_accounts_router
from server.media_hub.routes_auth import build_auth_router
from server.media_hub.routes_video_sync import build_video_sync_router


class _FakeWsBus:
    def __init__(self) -> None:
        self.events: list[tuple[str, dict[str, Any]]] = []

    async def broadcast(self, event: str, payload: dict[str, Any]) -> None:
        self.events.append((event, payload))


class _FakeVault:
    def __init__(self) -> None:
        self.data: dict[str, str] = {}

    def get_secret(self, provider: str) -> str:
        return self.data.get(provider, "")

    def set_secret(self, provider: str, value: str, **_kwargs: Any) -> dict[str, Any]:
        self.data[provider] = value
        return {"provider": provider, "configured": True}

    def delete_secret(self, provider: str) -> bool:
        return self.data.pop(provider, None) is not None

    def list_masked(self) -> list[dict[str, Any]]:
        return [{"provider": k, "configured": True} for k in self.data]


class _FakeCdp:
    connected = False

    async def ensure_connected(self) -> bool:
        return False


def _build_hub_app(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> tuple[FastAPI, AuthManager, _FakeWsBus]:
    monkeypatch.setenv("DATA_DIR", str(tmp_path))
    monkeypatch.setenv("OIDC_ENABLED", "true")
    monkeypatch.setenv("OIDC_CLIENT_ID", "cevlon-test")
    monkeypatch.setenv("HA_URL", "https://ha.example.test")
    auth = AuthManager(tmp_path)
    store = AccountSyncStore(tmp_path / "account_sync.enc", auth._secret)
    ws_bus = _FakeWsBus()
    state = SimpleNamespace(
        auth=auth,
        account_sync=store,
        provider_oauth_config=ProviderOAuthConfigStore(tmp_path / "oauth_cfg.json"),
        ws_bus=ws_bus,
        vault=_FakeVault(),
        cdp=_FakeCdp(),
        options={},
        public_url="https://hub.example.test",
        port=8198,
        novnc_enabled=False,
        allowed_spotify_accounts=[],
        allowed_youtube_accounts=[],
    )

    def _get_user(request: Request) -> AuthPrincipal:
        return require_principal(auth.resolve_request(request))

    app = FastAPI()
    app.include_router(build_auth_router(state))
    app.include_router(build_accounts_router(state, _get_user))
    app.include_router(build_video_sync_router(state, _get_user), prefix="/api/v1/video")
    return app, auth, ws_bus


def _headers(auth: AuthManager, user_id: str, role: str = "owner") -> dict[str, str]:
    tok = auth.issue_session_cookie(AuthPrincipal(user_id=user_id, role=role, provider="oidc", account_handle=user_id, display_name="Alice"))
    return {"Authorization": f"Bearer {tok}", "X-Forwarded-Host": "hub.example.test"}


def test_extract_cookie_pair_and_spotify_validation() -> None:
    assert verifier.extract_cookie_pair("sp_dc=abc123def456; foo=bar", ("sp_dc",)) == {"sp_dc": "abc123def456"}
    assert verifier.extract_cookie_pair("abc123def456xyz789", ("sp_dc",)) == {"sp_dc": "abc123def456xyz789"}
    assert verifier.extract_cookie_pair("Cookie: SAPISID=s123; LOGIN_INFO=l456", ("SAPISID", "LOGIN_INFO")) == {
        "SAPISID": "s123",
        "LOGIN_INFO": "l456",
    }


def test_verify_spotify_session_profiles_and_rejects_401() -> None:
    def _handler(req: httpx.Request) -> httpx.Response:
        if "get_access_token" in str(req.url):
            return httpx.Response(200, json={"accessToken": "sp_tok", "isAnonymous": False})
        if "api.spotify.com/v1/me" in str(req.url):
            return httpx.Response(200, json={"id": "alice123", "display_name": "Alice SP", "product": "premium", "images": [{"url": "https://img/a.png"}]})
        return httpx.Response(404)

    async def _run() -> None:
        async with httpx.AsyncClient(transport=httpx.MockTransport(_handler)) as client:
            res = await verifier.verify_spotify_session("sp_dc=valid_cookie_value_1234567890", client=client)
        assert res["verified"] is True
        assert res["display_name"] == "Alice SP"
        assert res["sp_dc"] == "valid_cookie_value_1234567890"

        def _reject(_req: httpx.Request) -> httpx.Response:
            return httpx.Response(401, json={"error": "invalid"})

        async with httpx.AsyncClient(transport=httpx.MockTransport(_reject)) as client:
            with pytest.raises(ValueError, match="rejected"):
                await verifier.verify_spotify_session("bad_cookie_value_1234567890", client=client)

        def _transient(_req: httpx.Request) -> httpx.Response:
            return httpx.Response(503)

        async with httpx.AsyncClient(transport=httpx.MockTransport(_transient)) as client:
            fallback = await verifier.verify_spotify_session("valid_cookie_value_1234567890", client=client)
        assert fallback["ok"] is True
        assert fallback["verified"] is False
        assert "unverified" in fallback["warning"].lower()

    asyncio.run(_run())


def test_verify_youtube_cookie_and_github_token() -> None:
    def _yt_ok(_req: httpx.Request) -> httpx.Response:
        return httpx.Response(200, text='<html>"LOGGED_IN":true</html>')

    def _gh_ok(_req: httpx.Request) -> httpx.Response:
        return httpx.Response(200, json={"id": 7, "login": "alice", "name": "Alice GH", "avatar_url": "https://img/gh.png"})

    async def _run() -> None:
        async with httpx.AsyncClient(transport=httpx.MockTransport(_yt_ok)) as client:
            res = await verifier.verify_youtube_session("SAPISID=abc; LOGIN_INFO=xyz", client=client)
        assert res["ok"] is True
        assert res["verified"] is True

        with pytest.raises(ValueError, match="SAPISID"):
            await verifier.verify_youtube_session("PREF=tz=UTC")

        async with httpx.AsyncClient(transport=httpx.MockTransport(_gh_ok)) as client:
            gh = await verifier.verify_github_token("sample-github-tok", client=client)
        assert gh["username"] == "alice"
        assert gh["display_name"] == "Alice GH"

    asyncio.run(_run())


def test_hub_status_provider_session_link_both_and_delete(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    async def _fake_yt(raw_cookie: str = "", token_json: str = "", **_kwargs: Any) -> dict[str, Any]:
        return {"ok": True, "verified": True, "auth_mode": "cookie", "cookie": raw_cookie or token_json, "display_name": "Alice Google", "username": "alice@example.test", "avatar_url": ""}

    async def _fake_sp(raw_cookie: str, **_kwargs: Any) -> dict[str, Any]:
        return {"ok": True, "verified": True, "sp_dc": "sp_dc_1234567890123456", "account_id": "alice_sp", "username": "alice_sp", "display_name": "Alice SP", "avatar_url": ""}

    async def _fake_gh(token: str, **_kwargs: Any) -> dict[str, Any]:
        return {"ok": True, "verified": True, "access_token": token, "account_id": "99", "username": "alice_gh", "display_name": "Alice GH", "avatar_url": ""}

    monkeypatch.setattr("server.media_hub.routes_accounts_providers.verify_youtube_session", _fake_yt)
    monkeypatch.setattr("server.media_hub.routes_accounts_providers.verify_spotify_session", _fake_sp)
    monkeypatch.setattr("server.media_hub.routes_accounts_providers.verify_github_token", _fake_gh)
    monkeypatch.setattr("server.media_hub.routes_auth_cookie_bridge.verify_spotify_session", _fake_sp)

    app, auth, ws_bus = _build_hub_app(tmp_path, monkeypatch)
    client = TestClient(app)

    # Unauthenticated status exposes HA OIDC login URL cleanly
    unauth = client.get("/api/v1/accounts/hub/status", headers={"X-Forwarded-Host": "hub.example.test"})
    assert unauth.status_code == 200
    assert unauth.json()["authenticated"] is False
    assert unauth.json()["oidc_enabled"] is True
    assert unauth.json()["connected_count"] == 0

    hdrs = _headers(auth, "oidc:alice")
    bob_hdrs = _headers(auth, "oidc:bob")

    # Link both YouTube & YouTube Music in 1 step
    r_yt = client.post("/api/v1/accounts/sync/provider-session", json={"provider": "youtube_music", "cookie": "SAPISID=abc; LOGIN_INFO=def", "link_both_youtube": True}, headers=hdrs)
    assert r_yt.status_code == 200
    assert set(r_yt.json()["linked_providers"]) == {"youtube", "youtube_music"}

    # Link GitHub via token
    r_gh = client.post("/api/v1/accounts/sync/github/token", json={"token": "sample-github-tok"}, headers=hdrs)
    assert r_gh.status_code == 200
    assert r_gh.json()["username"] == "alice_gh"

    # Legacy cookie endpoint works WITHOUT Chromium CDP (no HTTP 503!)
    r_legacy = client.post("/api/v1/auth/provider-login/cookies", json={"provider": "spotify", "cookie_value": "sp_dc_1234567890123456"}, headers=hdrs)
    assert r_legacy.status_code == 200
    assert r_legacy.json()["ok"] is True
    assert r_legacy.json()["cdp_injected"] is False

    status = client.get("/api/v1/accounts/hub/status", headers=hdrs).json()
    assert status["connected_count"] == 4
    assert status["providers"]["spotify"]["connected"] is True
    assert status["providers"]["youtube_music"]["connected"] is True
    assert status["providers"]["youtube"]["connected"] is True
    assert status["providers"]["github"]["connected"] is True

    # Isolated per Launcher user
    assert client.get("/api/v1/accounts/hub/status", headers=bob_hdrs).json()["connected_count"] == 0
    assert any(ev == "accounts_synced" for ev, _ in ws_bus.events)

    # Disconnect Spotify propagates tombstone
    assert client.delete("/api/v1/accounts/sync/spotify", headers=hdrs).status_code == 200
    assert client.get("/api/v1/accounts/hub/status", headers=hdrs).json()["connected_count"] == 3


def test_real_google_device_flow_no_fake_codes_and_oidc_redirect(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    app, auth, _ws = _build_hub_app(tmp_path, monkeypatch)
    client = TestClient(app)
    hdrs = _headers(auth, "oidc:alice")

    # Unconfigured Google OAuth MUST return 400 (never a fake random device code)
    r_vid = client.post("/api/v1/video/auth/sync", json={"action": "start"}, headers=hdrs)
    assert r_vid.status_code == 400
    assert r_vid.json()["detail"]["code"] == "oauth_not_configured"
    assert client.post("/api/v1/accounts/sync/youtube/device/start", headers=hdrs).status_code == 400
    assert client.post("/api/v1/accounts/sync/spotify/oauth/start", headers=hdrs).status_code == 400

    # Save OAuth config & test real Google device flow call
    r_cfg = client.post("/api/v1/accounts/sync/oauth-config", json={"google_oauth_client_id": "g-cid-1", "spotify_client_id": "s-cid-1"}, headers=hdrs)
    assert r_cfg.status_code == 200
    assert r_cfg.json()["oauth_configured"] == {"spotify": True, "youtube": True}

    r_sp = client.post("/api/v1/accounts/sync/spotify/oauth/start", headers=hdrs)
    assert r_sp.status_code == 200
    assert "accounts.spotify.com/authorize" in r_sp.json()["auth_url"]

    async def _fake_gstart(_cid: str) -> dict[str, Any]:
        return {"ok": True, "device_code": "dc-1", "user_code": "ABCD-EFGH", "verification_url": "https://www.google.com/device", "expires_in": 1800, "interval": 5}

    monkeypatch.setattr("server.media_hub.routes_accounts_providers.start_google_device_flow", _fake_gstart)
    r_yt_dev = client.post("/api/v1/accounts/sync/youtube/device/start", headers=hdrs)
    assert r_yt_dev.status_code == 200
    assert r_yt_dev.json()["user_code"] == "ABCD-EFGH"

    # OIDC login supports both JSON (default) and redirect=true (302)
    async def _fake_auth_url(*_args: Any, **_kwargs: Any) -> str:
        return "https://ha.example.test/oidc/auth?client_id=cevlon-test"

    monkeypatch.setattr("server.media_hub.routes_auth.build_authorize_url", _fake_auth_url)
    r_json = client.get("/api/v1/auth/oidc/login", headers={"X-Forwarded-Host": "hub.example.test"})
    assert r_json.status_code == 200
    assert r_json.json()["url"].startswith("https://ha.example.test/oidc/auth")

    r_redir = client.get("/api/v1/auth/oidc/login?redirect=true", follow_redirects=False, headers={"X-Forwarded-Host": "hub.example.test"})
    assert r_redir.status_code == 302
    assert r_redir.headers["location"].startswith("https://ha.example.test/oidc/auth")


def test_owner_alias_sync_bucket_and_spotify_totp_fallback(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    async def _run() -> None:
        def _handler(req: httpx.Request) -> httpx.Response:
            if "get_access_token" in str(req.url):
                return httpx.Response(403, json={"error": "totp_required"})
            if "api.spotify.com/v1/me" in str(req.url):
                return httpx.Response(200, json={"id": "sp1", "display_name": "Test SP", "product": "premium"})
            return httpx.Response(404)

        async with httpx.AsyncClient(transport=httpx.MockTransport(_handler)) as http:
            saved = await verifier.verify_spotify_session("sp_dc=valid_cookie_value_1234567890", allow_totp_unverified=True, client=http)
            assert saved["ok"] is True and saved["verified"] is False
            direct = await verifier.verify_spotify_session("sp_dc=valid_cookie_value_1234567890", access_token="tok_123", client=http)
            assert direct["verified"] is True and direct["access_token"] == "tok_123" and direct["display_name"] == "Test SP"

    asyncio.run(_run())

    from server.media_hub.routes_accounts_helpers import canonical_sync_user_id

    assert canonical_sync_user_id(AuthPrincipal(user_id="owner", role="owner")) == "owner"
    assert canonical_sync_user_id(AuthPrincipal(user_id="oidc:owner", role="owner")) == "owner"
    assert canonical_sync_user_id(AuthPrincipal(user_id="649657901", role="owner", via_ingress=True)) == "owner"
    assert canonical_sync_user_id(AuthPrincipal(user_id="oidc:alice", role="owner")) == "oidc:alice"
    assert canonical_sync_user_id(AuthPrincipal(user_id="oidc:bob", role="user")) == "oidc:bob"

    app, auth, _ws = _build_hub_app(tmp_path, monkeypatch)
    client = TestClient(app)
    owner_hdrs = _headers(auth, "owner")
    oidc_owner_hdrs = _headers(auth, "oidc:owner")
    assert client.put("/api/v1/accounts/sync/youtube_music", json={"enabled": True, "credentials": {"cookie": "SAPISID=x; LOGIN_INFO=y"}}, headers=owner_hdrs).status_code == 200
    assert client.get("/api/v1/accounts/hub/status", headers=oidc_owner_hdrs).json()["providers"]["youtube_music"]["connected"] is True
    assert client.get("/api/v1/accounts/hub/status", headers=_headers(auth, "oidc:alice")).json()["connected_count"] == 0
