# SPDX-License-Identifier: GPL-3.0-only
"""Wave 5 regression tests: proxy auth bypass, agy modes, and gateway prefixes."""

from __future__ import annotations

import asyncio
import json
from pathlib import Path
from types import SimpleNamespace

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from fastapi.testclient import TestClient as FastApiTestClient
from server.app import app as unified_app
from server.app import create_unified_app, list_flat_routes
from server.hermes_hub import agy_routes
from server.media_hub.auth import AuthManager


def _fake_request(headers: dict[str, str], client_host: str = "127.0.0.1") -> SimpleNamespace:
    return SimpleNamespace(headers=headers, cookies={}, client=SimpleNamespace(host=client_host))


def test_gateway_strips_and_overwrites_proxy_headers_http_and_ws() -> None:
    import threading
    from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

    captured: list[dict[str, str]] = []

    class _Handler(BaseHTTPRequestHandler):
        def log_message(self, *_args: object) -> None:
            return

        def do_GET(self) -> None:  # noqa: N802
            captured.append(dict(self.headers.items()))
            body = json.dumps({"ok": True}).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

    srv = ThreadingHTTPServer(("127.0.0.1", 0), _Handler)
    port = srv.server_address[1]
    t = threading.Thread(target=srv.serve_forever, daemon=True)
    t.start()
    try:
        gw = create_unified_app(upstream_url=f"http://127.0.0.1:{port}")
        spoof = {
            "X-Ingress-Path": "/api/hassio_ingress/spoof",
            "X-Forwarded-Prefix": "/api/hassio_ingress/spoof",
            "X-Forwarded-For": "203.0.113.77",
            "X-Forwarded-Host": "evil.example",
            "X-Forwarded-Proto": "https",
        }
        client = FastApiTestClient(gw)
        resp = client.get("/api/media/probe", headers=spoof)
        assert resp.status_code == 200
    finally:
        srv.shutdown()
        srv.server_close()
        t.join(timeout=3)

    assert len(captured) == 1
    low = {k.lower(): v for k, v in captured[0].items()}
    assert "x-ingress-path" not in low
    assert "x-forwarded-prefix" not in low
    assert low.get("x-forwarded-for") in ("testclient", "127.0.0.1")
    assert low.get("x-forwarded-host") != "evil.example"
    assert low.get("x-forwarded-proto") == "http"


def test_media_hub_auth_rejects_untrusted_xff_on_loopback(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("ADDON_API_TOKEN", raising=False)
    monkeypatch.delenv("TRUSTED_PROXY_IPS", raising=False)
    mgr = AuthManager(tmp_path)

    # Loopback with untrusted X-Forwarded-For must NOT get via_ingress or Local Owner.
    spoof_ingress = _fake_request(
        {
            "X-Ingress-Path": "/api/hassio_ingress/abc",
            "X-Forwarded-For": "203.0.113.99",
        },
        client_host="127.0.0.1",
    )
    assert mgr.resolve_request(spoof_ingress) is None

    spoof_local = _fake_request({"X-Forwarded-For": "198.51.100.42"}, client_host="127.0.0.1")
    assert mgr.resolve_request(spoof_local) is None


def test_agy_modes_and_switch_without_node(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    overview = tmp_path / "agy_overview.json"
    modes = tmp_path / "agy_modes.json"
    overview.write_text(
        json.dumps({"nodes": {"oracle": {"node": "oracle", "active_account": "old@example.com"}}}),
        encoding="utf-8",
    )
    monkeypatch.setattr(agy_routes, "OVERVIEW_FILE", overview)
    monkeypatch.setattr(agy_routes, "MODES_FILE", modes)

    async def run() -> None:
        app = web.Application()
        app.router.add_routes(agy_routes.agy_routes)
        async with TestClient(TestServer(app)) as client:
            r0 = await client.get("/api/agy/modes")
            assert r0.status == 200
            d0 = await r0.json()
            assert d0["ok"] is True

            r1 = await client.post(
                "/api/agy/modes",
                json={"default_mode": "deep-review", "relay_fallback": "omniroute"},
            )
            assert r1.status == 200
            d1 = await r1.json()
            assert d1["default_mode"] == "deep-sharded"
            assert d1["relay_fallback"] == "omniroute"

            r2 = await client.get("/api/agy/modes")
            d2 = await r2.json()
            assert d2["default_mode"] == "deep-sharded"
            assert d2["relay_fallback"] == "omniroute"

            r_bad = await client.post("/api/agy/modes", json={"default_mode": "ultra"})
            assert r_bad.status == 400

            sw = await client.post("/api/agy/switch", json={"account": "new@example.com"})
            assert sw.status == 200
            sw_data = await sw.json()
            assert sw_data["ok"] is True
            assert "oracle" in sw_data["nodes"]

        updated = json.loads(overview.read_text(encoding="utf-8"))
        assert updated["nodes"]["oracle"]["active_account"] == "new@example.com"

    asyncio.run(run())


def test_gateway_media_hub_prefixes_complete() -> None:
    paths = {p for _, p in list_flat_routes(unified_app)}
    expected_prefixes = (
        "/api/v1/connect/",
        "/api/v1/mesh/",
        "/api/v1/sessions",
        "/api/ws/sessions/",
        "/api/ws/together/",
        "/api/ws/ha-bridge",
        "/api/v1/music/",
        "/api/v1/sponsorblock/",
        "/api/v1/catalog/",
        "/api/v1/debug/",
        "/api/v1/accounts/sync",
    )
    for prefix in expected_prefixes:
        assert any(p == prefix.rstrip("/") or p.startswith(prefix) for p in paths), (
            f"Missing unified route for prefix {prefix}"
        )


def test_video_proxy_blocks_ssrf_redirect_to_loopback() -> None:
    import asyncio
    from unittest.mock import AsyncMock, MagicMock, patch

    from fastapi import HTTPException
    from server.media_hub.video_proxy_helpers import proxy_video_stream

    fake_req = MagicMock()
    fake_req.method = "GET"
    fake_req.headers = {}

    fake_resp = MagicMock()
    fake_resp.status_code = 302
    fake_resp.headers = {"location": "http://127.0.0.1:8080/internal"}
    fake_resp.aclose = AsyncMock()

    fake_client = MagicMock()
    fake_client.build_request = MagicMock(return_value="req")
    fake_client.send = AsyncMock(return_value=fake_resp)
    fake_client.aclose = AsyncMock()

    with (
        patch("server.media_hub.stream_helpers.assert_safe_public_url", new=AsyncMock(return_value=True)),
        patch("server.media_hub.video_proxy_helpers.httpx.AsyncClient", return_value=fake_client),
    ):
        try:
            asyncio.run(proxy_video_stream(fake_req, "https://rr1---sn.googlevideo.com/videoplayback"))
        except HTTPException as exc:
            assert exc.status_code == 403
        else:
            raise AssertionError("Expected HTTPException(403) for loopback redirect")
    fake_resp.aclose.assert_awaited_once()
    fake_client.aclose.assert_awaited_once()


def test_request_trace_middleware_hides_raw_exception_details() -> None:
    from server.hermes_hub.telemetry import request_trace_middleware

    async def boom(_request: web.Request) -> web.Response:
        raise RuntimeError("db_secret_dsn_leak://user:pass@internal")

    async def run() -> None:
        app = web.Application(middlewares=[request_trace_middleware])
        app.router.add_get("/api/boom", boom)
        async with TestClient(TestServer(app)) as client:
            resp = await client.get("/api/boom")
            assert resp.status == 500
            payload = await resp.json()
            error_text = str(payload.get("error", ""))
            assert "trace=" in error_text
            assert "db_secret_dsn_leak" not in error_text
            assert "user:pass" not in error_text

    asyncio.run(run())
