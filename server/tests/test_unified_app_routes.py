# SPDX-License-Identifier: GPL-3.0-only
"""Tests for the single unified FastAPI app (:8198), duplicate-route guard, and unshadowed routes."""

from __future__ import annotations

import os

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-key-for-unit-tests-only-32b")

from fastapi.testclient import TestClient
from server.app import assert_no_duplicate_routes, create_unified_app, list_flat_routes

PREVIOUSLY_SHADOWED_ROUTES: tuple[tuple[str, str], ...] = (
    ("GET", "/api/mcphub/servers"),
    ("GET", "/api/v1/discovery/bootstrap"),
    ("GET", "/api/tv/screensaver"),
    ("GET", "/api/media/prefetch"),
    ("GET", "/api/media/stream_redirect"),
    ("POST", "/api/v1/remote/input"),
    ("GET", "/api/v1/search/profile"),
    ("GET", "/api/v1/search/semantic"),
    ("POST", "/api/v1/search/signals"),
    ("GET", "/api/v1/sync/delta"),
    ("WS", "/api/v1/sync/ws"),
    ("GET", "/api/v1/sync/commands"),
    ("POST", "/api/v1/sync/presence"),
    ("POST", "/api/v1/auth/local/login"),
    ("POST", "/api/v1/auth/local/register"),
)


def test_unified_app_zero_duplicates_and_unshadowed_routes() -> None:
    app = create_unified_app(upstream_url="")
    assert_no_duplicate_routes(app)
    routes = set(list_flat_routes(app))
    paths = {p for _, p in routes}
    assert len(routes) >= 950
    for _method, path in PREVIOUSLY_SHADOWED_ROUTES:
        assert path in paths, f"Previously shadowed route missing on unified app: {path}"


def test_unified_app_live_endpoints() -> None:
    app = create_unified_app(upstream_url="")
    client = TestClient(app)

    h = client.get("/api/health")
    assert h.status_code == 200
    assert h.json()["ok"] is True
    assert h.json()["mode"] == "full"

    assert client.get("/api/v1/subapps/config").status_code == 200
    assert client.get("/api/mcp/capabilities").status_code == 200
    assert client.get("/.well-known/assetlinks.json").status_code == 200
    assert client.get("/api/telemetry/logs").status_code in (200, 401, 403)
