# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for STREAM_GATEWAY_URL offload configuration and health flag."""

from __future__ import annotations

import os

from fastapi.testclient import TestClient
from server.app import create_unified_app
from server.config import get_stream_gateway_url


def test_stream_gateway_url_normalization() -> None:
    prev = os.environ.get("STREAM_GATEWAY_URL")
    try:
        os.environ["STREAM_GATEWAY_URL"] = " https://stream.example.test:8097/ "
        assert get_stream_gateway_url() == "https://stream.example.test:8097"
        os.environ.pop("STREAM_GATEWAY_URL", None)
        assert get_stream_gateway_url() == ""
    finally:
        if prev is None:
            os.environ.pop("STREAM_GATEWAY_URL", None)
        else:
            os.environ["STREAM_GATEWAY_URL"] = prev


def test_health_exposes_stream_gateway_flag_without_leaking_url() -> None:
    prev = os.environ.get("STREAM_GATEWAY_URL")
    try:
        os.environ["STREAM_GATEWAY_URL"] = "http://secret-internal-host:8097"
        app = create_unified_app(upstream_url="")
        client = TestClient(app)
        resp = client.get("/api/health")
        assert resp.status_code == 200
        data = resp.json()
        assert data["stream_gateway_configured"] is True
        assert "secret-internal-host" not in resp.text
    finally:
        if prev is None:
            os.environ.pop("STREAM_GATEWAY_URL", None)
        else:
            os.environ["STREAM_GATEWAY_URL"] = prev
