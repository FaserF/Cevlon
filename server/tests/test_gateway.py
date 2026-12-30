"""Unit tests for the unified Cevlon FastAPI app, feature flags, thin-proxy mode, and privacy hygiene."""

from __future__ import annotations

import os
import re
from pathlib import Path

from fastapi.testclient import TestClient
from server.app import _redact_url, assert_no_duplicate_routes, create_unified_app, get_feature_flags, list_flat_routes

ROOT = Path(__file__).resolve().parent.parent.parent


def test_unified_app_has_zero_duplicate_routes() -> None:
    app = create_unified_app(upstream_url="")
    assert_no_duplicate_routes(app)
    routes = list_flat_routes(app)
    paths = {p for _, p in routes}
    for expected in (
        "/api/v1/home",
        "/api/playback/state",
        "/api/backups/list",
        "/api/v1/group-sessions",
        "/api/v1/podcasts/subscriptions",
        "/v2/relay",
        "/api/ws/watch-party/v2",
        "/api/ws/playback",
        "/api/updates/check",
        "/api/topology",
        "/api/calls/pending",
        "/api/v1/chats/threads",
    ):
        assert expected in paths, f"Missing route on unified app: {expected}"


def test_feature_flags_default_safe_opt_in() -> None:
    saved = {
        k: os.environ.pop(k, None)
        for k in (
            "HUB_ENABLE_MEDIA",
            "HUB_ENABLE_HERMES",
            "HUB_ENABLE_WEBHOOKS",
            "HUB_ENABLE_CALLS",
            "HUB_ENABLE_FINANCE",
            "HUB_ENABLE_OCR",
            "HUB_ENABLE_SHOP",
        )
    }
    try:
        flags = get_feature_flags()
        assert flags["media"] is True
        assert flags["hermes"] is True
        assert flags["webhooks"] is True
        assert flags["calls"] is True
        assert flags["finance"] is False
        assert flags["ocr"] is False
        assert flags["shop"] is False
    finally:
        for k, v in saved.items():
            if v is not None:
                os.environ[k] = v


def test_server_has_no_private_hostnames_or_domains() -> None:
    pat = re.compile(r"fabiseitz\.de|oracle-vm|dell-worker|fabian-pc|latitude-worker|FaserF/Jarvis", re.IGNORECASE)
    hits: list[str] = []
    for fp in (ROOT / "server").rglob("*.py"):
        if fp.name == "test_gateway.py":
            continue
        txt = fp.read_text(encoding="utf-8", errors="ignore")
        if pat.search(txt):
            hits.append(str(fp.relative_to(ROOT)))
    assert hits == [], f"Private tokens found in public server/: {hits}"


def test_redact_url_strips_sensitive_query_params() -> None:
    raw = "http://127.0.0.1:8199/api/media/stream_redirect?item_id=abc&ApiKey=secret123&token=tok999&Container=mkv"
    redacted = _redact_url(raw)
    assert "secret123" not in redacted
    assert "tok999" not in redacted
    assert "ApiKey=[REDACTED]" in redacted
    assert "token=[REDACTED]" in redacted
    assert "item_id=abc" in redacted
    assert "Container=mkv" in redacted


def test_unified_app_returns_200_degraded_when_hermes_disabled() -> None:
    saved = os.environ.get("HUB_ENABLE_HERMES")
    os.environ["HUB_ENABLE_HERMES"] = "false"
    try:
        app = create_unified_app(upstream_url="")
        client = TestClient(app)
        resp = client.get("/api/v1/chats/threads")
        assert resp.status_code == 200
        body = resp.json()
        assert body["ok"] is True
        assert body["enabled"] is False
        assert body["threads"] == []
    finally:
        if saved is None:
            os.environ.pop("HUB_ENABLE_HERMES", None)
        else:
            os.environ["HUB_ENABLE_HERMES"] = saved


def test_unified_app_returns_503_when_media_disabled() -> None:
    saved = os.environ.get("HUB_ENABLE_MEDIA")
    os.environ["HUB_ENABLE_MEDIA"] = "false"
    try:
        app = create_unified_app(upstream_url="")
        client = TestClient(app)
        resp = client.get("/api/v1/status")
        assert resp.status_code == 503
        assert resp.json()["error"] == "media_hub disabled"
    finally:
        if saved is None:
            os.environ.pop("HUB_ENABLE_MEDIA", None)
        else:
            os.environ["HUB_ENABLE_MEDIA"] = saved


def test_thin_proxy_mode_handles_unavailable_upstream_cleanly() -> None:
    app = create_unified_app(upstream_url="http://127.0.0.1:1")
    client = TestClient(app)
    resp = client.get("/api/health")
    assert resp.status_code == 200
    body = resp.json()
    assert body["mode"] == "thin-proxy"
    assert body["status"] == "degraded"
    r2 = client.get("/api/v1/radio/favorites")
    assert r2.status_code == 502


def test_unknown_api_route_returns_json_404() -> None:
    app = create_unified_app(upstream_url="")
    client = TestClient(app)
    for path in ("/api", "/api/does-not-exist"):
        resp = client.get(path)
        assert resp.status_code == 404
        assert resp.json() == {"error": "not_found"}


def test_retired_telegram_callbacks_return_410() -> None:
    import asyncio
    import json
    from unittest.mock import AsyncMock, MagicMock

    from hermes_hub.smarthome_routes import telegram_callback_endpoint

    for cb in ("ag:mail:123", "ag:loop:456"):
        req = MagicMock()
        req.json = AsyncMock(return_value={"callback_data": cb})
        resp = asyncio.run(telegram_callback_endpoint(req))
        assert resp.status == 410
        assert json.loads(resp.text) == {"ok": False, "error": "retired_action"}
