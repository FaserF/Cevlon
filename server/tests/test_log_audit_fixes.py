# SPDX-License-Identifier: GPL-3.0-only
"""Regression tests for log-audit fixes: WS token redaction, uvicorn logging, and Jellyfin timeout fallback."""

from __future__ import annotations

import logging
from types import SimpleNamespace
from unittest.mock import AsyncMock, patch

import httpx
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from server.common.log_utils import (
    QuerySecretRedactingFilter,
    configure_uvicorn_logging,
    redact_query_secrets,
)
from server.media_hub import routes_ecosystem


def test_redact_query_secrets_scrubs_ws_token_and_apikey() -> None:
    sample = 'WebSocket /api/ws/playback?token=eyJhbGciOiJIUzI1NiJ9.payload.sig&api_key=abc123 [accepted]'
    cleaned = redact_query_secrets(sample)
    assert "eyJhbGciOiJIUzI1NiJ9" not in cleaned
    assert "abc123" not in cleaned
    assert "token=[REDACTED]" in cleaned
    assert "api_key=[REDACTED]" in cleaned


def test_configure_uvicorn_logging_routes_and_redacts_uvicorn_error() -> None:
    uv_err = logging.getLogger("uvicorn.error")
    dummy_handler = logging.NullHandler()
    uv_err.addHandler(dummy_handler)
    uv_err.propagate = False

    configure_uvicorn_logging()

    assert uv_err.handlers == []
    assert uv_err.propagate is True
    assert any(isinstance(f, QuerySecretRedactingFilter) for f in uv_err.filters)

    rec = logging.LogRecord(
        "uvicorn.error",
        logging.INFO,
        "",
        1,
        'WebSocket /api/ws/playback?token=%s [accepted]',
        ("secret_ws_jwt_123456",),
        None,
    )
    filt = QuerySecretRedactingFilter()
    assert filt.filter(rec) is True
    formatted = rec.getMessage()
    assert "secret_ws_jwt_123456" not in formatted
    assert "token=[REDACTED]" in formatted


def test_jellyfin_continue_watching_handles_timeout_gracefully(monkeypatch: pytest.MonkeyPatch) -> None:
    routes_ecosystem._JF_CONTINUE_CACHE.clear()
    monkeypatch.setenv("JELLYFIN_URL", "http://jellyfin:8096")
    monkeypatch.setenv("JELLYFIN_API_KEY", "test-jf-key")

    app = FastAPI()
    state = SimpleNamespace(options={})
    app.include_router(routes_ecosystem.build_ecosystem_router(state, lambda: {"user": "tester"}))
    client = TestClient(app)

    fake_users = SimpleNamespace(raise_for_status=lambda: None, json=lambda: [{"Id": "u1"}])
    fake_resume = SimpleNamespace(
        raise_for_status=lambda: None,
        json=lambda: {"Items": [{"Id": "it1", "Name": "Episode 1", "Type": "Episode"}]},
    )

    with patch.object(
        httpx.AsyncClient,
        "get",
        new=AsyncMock(side_effect=httpx.ReadTimeout("slow")),
    ):
        resp = client.get("/api/v1/ecosystem/jellyfin/continue-watching?limit=5")
    assert resp.status_code == 200
    assert resp.json() == {"configured": True, "items": [], "degraded": True}

    with patch.object(
        httpx.AsyncClient,
        "get",
        new=AsyncMock(side_effect=[fake_users, fake_resume]),
    ):
        resp_ok = client.get("/api/v1/ecosystem/jellyfin/continue-watching?limit=5")
    assert resp_ok.status_code == 200
    assert len(resp_ok.json()["items"]) == 1

    with patch.object(
        httpx.AsyncClient,
        "get",
        new=AsyncMock(side_effect=httpx.ReadTimeout("slow-again")),
    ):
        resp_stale = client.get("/api/v1/ecosystem/jellyfin/continue-watching?limit=5")
    assert resp_stale.status_code == 200
    body = resp_stale.json()
    assert body["stale"] is True
    assert body["items"][0]["id"] == "it1"


def test_enqueue_mesh_ingest_background_handles_task_exception() -> None:
    import asyncio
    import gc

    from server.hermes_hub import notification_mesh

    unretrieved: list[dict[str, object]] = []

    async def _run() -> None:
        loop = asyncio.get_running_loop()
        prev = loop.get_exception_handler()
        loop.set_exception_handler(lambda _loop, ctx: unretrieved.append(ctx))
        try:
            with patch.object(
                notification_mesh,
                "ingest_mesh_notification",
                new=AsyncMock(side_effect=RuntimeError("mesh boom")),
            ):
                notification_mesh.enqueue_mesh_ingest_background({"title": "t"})
                await asyncio.sleep(0.05)
                gc.collect()
                await asyncio.sleep(0)
        finally:
            loop.set_exception_handler(prev)

    asyncio.run(_run())
    assert unretrieved == []


def test_media_gateway_next_episode_timeout_is_at_least_10s() -> None:
    import inspect

    from server.hermes_hub import media_gateway

    src = inspect.getsource(media_gateway._find_next_media_item)
    assert "total=10.0" in src


def test_jellyfin_iptv_channels_handles_timeout_gracefully(monkeypatch: pytest.MonkeyPatch) -> None:
    routes_ecosystem._JF_IPTV_CACHE.clear()
    monkeypatch.setenv("JELLYFIN_URL", "http://jellyfin:8096")
    monkeypatch.setenv("JELLYFIN_API_KEY", "test-jf-key")

    app = FastAPI()
    state = SimpleNamespace(options={"jellyfin_iptv_enabled": True})
    app.include_router(routes_ecosystem.build_ecosystem_router(state, lambda: {"user": "tester"}))
    client = TestClient(app)

    fake_channels = SimpleNamespace(
        raise_for_status=lambda: None,
        json=lambda: {"Items": [{"Id": "ch1", "Name": "ARD", "Number": "1"}]},
    )

    with patch.object(httpx.AsyncClient, "get", new=AsyncMock(side_effect=httpx.ReadTimeout("slow"))):
        resp = client.get("/api/v1/ecosystem/iptv/channels?limit=10")
    assert resp.status_code == 200
    assert resp.json() == {"configured": True, "channels": [], "items": [], "degraded": True}

    with patch.object(httpx.AsyncClient, "get", new=AsyncMock(return_value=fake_channels)):
        resp_ok = client.get("/api/v1/ecosystem/iptv/channels?limit=10")
    assert resp_ok.status_code == 200
    assert len(resp_ok.json()["channels"]) == 1

    with patch.object(httpx.AsyncClient, "get", new=AsyncMock(side_effect=httpx.ReadTimeout("slow-again"))):
        resp_stale = client.get("/api/v1/ecosystem/iptv/channels?limit=10")
    assert resp_stale.status_code == 200
    body = resp_stale.json()
    assert body["stale"] is True
    assert body["channels"][0]["id"] == "ch1"


def test_endpoints_skips_loopback_external_placeholder() -> None:
    import asyncio

    from server.hermes_hub import endpoints

    ep = endpoints.ServiceEndpoint(
        name="hermes_test",
        label="Hermes Test",
        internal_url="http://hermes:8642",
        external_url="http://localhost:8642",
        check_path="/health",
    )
    endpoints._ENDPOINTS["hermes_test"] = ep
    endpoints._RESOLVED_CACHE.pop("hermes_test", None)
    probed: list[str] = []

    async def _fake_probe(base_url: str, path: str):
        probed.append(base_url)
        return False, 1.0, "conn refused"

    try:
        with patch.object(endpoints, "_probe_url", side_effect=_fake_probe):
            res = asyncio.run(endpoints.resolve_endpoint_url("hermes_test", force_probe=True))
    finally:
        endpoints._ENDPOINTS.pop("hermes_test", None)
        endpoints._RESOLVED_CACHE.pop("hermes_test", None)

    assert res == "http://hermes:8642"
    assert probed == ["http://hermes:8642"]
    assert ep.active_route == "unreachable"

