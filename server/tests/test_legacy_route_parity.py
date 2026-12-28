"""Unit tests verifying non-music legacy hub route parity on the unified FastAPI app."""

from __future__ import annotations

import os

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-for-unit-tests-only")

from server.app import create_unified_app, list_flat_routes

EXPECTED_LEGACY_ROUTES: tuple[tuple[str, str], ...] = (
    ("POST", "/api/v1/automations/import-automation"),
    ("GET", "/api/v1/media/state"),
    ("POST", "/api/v1/media/command"),
    ("GET", "/api/v1/media/devices"),
    ("GET", "/api/v1/chats/threads"),
)


def test_all_legacy_routes_registered() -> None:
    app = create_unified_app(upstream_url="")
    registered = set(list_flat_routes(app))
    missing = [r for r in EXPECTED_LEGACY_ROUTES if r not in registered]
    assert missing == [], f"Missing routes: {missing}"
