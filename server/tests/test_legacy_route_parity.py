"""Unit tests verifying non-music legacy hub route parity and gateway forwarding."""

from __future__ import annotations

import os

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-for-unit-tests-only")

from server.gateway import resolve_upstream
from server.hermes_hub.main import create_app

EXPECTED_LEGACY_ROUTES: tuple[tuple[str, str], ...] = (
    ("POST", "/api/v1/automations/import-automation"),
    ("GET", "/api/v1/media/state"),
    ("POST", "/api/v1/media/command"),
    ("GET", "/api/v1/media/devices"),
    ("GET", "/api/v1/chats/threads"),
)


def test_all_legacy_routes_registered() -> None:
    app = create_app()
    registered: set[tuple[str, str]] = set()
    for res in app.router.resources():
        info = res.get_info()
        path = info.get("path") or info.get("formatter") or ""
        for route in res:
            if route.method in ("GET", "POST", "PUT", "PATCH", "DELETE"):
                registered.add((route.method, path))
    missing = [r for r in EXPECTED_LEGACY_ROUTES if r not in registered]
    assert missing == [], f"Missing routes: {missing}"


def test_gateway_forwards_legacy_to_hermes_hub() -> None:
    media = "http://127.0.0.1:8199"
    hermes = "http://127.0.0.1:8091"
    for path in (
        "/api/v1/media/state",
        "/api/v1/media/command",
        "/api/v1/automations/import-automation",
        "/api/v1/chats/threads",
    ):
        assert resolve_upstream(path, media, hermes) == ("hermes_hub", hermes)
