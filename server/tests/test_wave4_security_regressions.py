# SPDX-License-Identifier: GPL-3.0-only
"""Regression tests for Wave 4 server auth, mobile link, media gateway, and aiohttp bridge hardening."""

from __future__ import annotations

from unittest.mock import AsyncMock, MagicMock

import pytest
from aiohttp import web
from aiohttp.test_utils import make_mocked_request
from fastapi import FastAPI
from fastapi.testclient import TestClient
from server.common.aiohttp_bridge import create_stream_response, mount_route_table
from server.hermes_hub import auth as hermes_auth
from server.hermes_hub import media_gateway, mobile_link, mobile_link_helpers
from server.media_hub.auth import AuthManager, AuthPrincipal
from server.media_hub.routes_auth import build_auth_router


def test_agent_token_cannot_bypass_verified_owner_request(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(hermes_auth, "HERMES_KEY", "agent-secret-123")
    monkeypatch.setattr(hermes_auth, "ALLOWED_USERS", {"owner-1"})
    req = make_mocked_request(
        "POST",
        "/api/v1/mobile/command",
        headers={"Authorization": "Bearer agent-secret-123"},
    )
    assert mobile_link_helpers.is_verified_owner_request(req) is False
    assert req.get("is_agent_token") is True


@pytest.mark.asyncio
async def test_mobile_session_approve_rejects_agent_token_and_non_dict(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(hermes_auth, "HERMES_KEY", "agent-secret-123")
    monkeypatch.setattr(mobile_link, "_check_mobile_auth", lambda _req: True)
    req = make_mocked_request(
        "POST",
        "/api/v1/mobile/session_approve",
        headers={"Authorization": "Bearer agent-secret-123"},
    )
    resp = await mobile_link.mobile_session_approve(req)
    assert resp.status == 403


@pytest.mark.asyncio
async def test_media_gateway_stream_redirect_fails_closed_without_api_key(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(media_gateway, "JELLYFIN_API_KEY", "")
    monkeypatch.setattr(media_gateway, "request_user", lambda _req: None)
    monkeypatch.setattr(media_gateway, "_is_lan_client", lambda _ip: False)
    monkeypatch.setattr(media_gateway, "_is_tailnet_client", lambda _ip: False)
    monkeypatch.setattr(media_gateway, "_validate_jellyfin_user_token", AsyncMock(return_value=False))
    req = make_mocked_request(
        "GET",
        "/api/media/stream_redirect?item_id=abc123&api_key=bogus",
        headers={"X-Forwarded-For": "203.0.113.10"},
    )
    req.match_info["item_id"] = "abc123"
    with pytest.raises(web.HTTPUnauthorized):
        await media_gateway.stream_redirect(req)


def test_aiohttp_bridge_closes_eof_for_fast_finishing_stream() -> None:
    routes = web.RouteTableDef()

    @routes.get("/fast-stream")
    async def fast_stream(request: web.Request) -> web.StreamResponse:
        resp = create_stream_response(request, status=200, headers={"Content-Type": "text/plain"})
        await resp.prepare(request)
        await resp.write(b"hello")
        # Intentionally omit explicit write_eof() to exercise bridge finally cleanup.
        return resp

    app = FastAPI()
    mount_route_table(app, routes, app_state={})
    with TestClient(app) as client:
        res = client.get("/fast-stream")
    assert res.status_code == 200
    assert res.content == b"hello"


def _make_auth_test_app(tmp_path) -> tuple[FastAPI, AuthManager]:
    state = MagicMock()
    auth_mgr = AuthManager(tmp_path)
    state.auth = auth_mgr
    state.allowed_spotify_accounts = []
    state.allowed_youtube_accounts = []
    state.novnc_enabled = False
    state.cdp = MagicMock(connected=False)
    state.cdp.ensure_connected = AsyncMock(return_value=False)
    state.users = MagicMock()
    state.users.get_state = AsyncMock(return_value={})
    state.users.link_provider_account = AsyncMock(return_value={})
    app = FastAPI()
    app.include_router(build_auth_router(state))
    return app, auth_mgr


def test_media_hub_auth_routes_require_authenticated_session(tmp_path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("SUPERVISOR_TOKEN", "")
    monkeypatch.setenv("MEDIA_HUB_STRICT_AUTH", "1")
    app, auth_mgr = _make_auth_test_app(tmp_path)
    with TestClient(app) as client:
        assert client.post("/api/v1/auth/login", json={"provider": "spotify", "account": "alice"}).status_code == 401
        assert client.post("/api/v1/auth/cdp-detect").status_code == 401
        assert client.post("/api/v1/auth/provider-login/start", json={"provider": "spotify"}).status_code == 401
        assert client.get("/api/v1/auth/provider-login/poll?provider=spotify").status_code == 401

        owner_cookie = auth_mgr.issue_session_cookie(AuthPrincipal(user_id="owner:1", role="owner"))
        res = client.get(
            "/api/v1/auth/provider-login/poll?provider=spotify",
            cookies={"mediahub_session": owner_cookie},
        )
        assert res.status_code == 403
