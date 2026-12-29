"""Unit tests for centralized app-identity.json, server.config, and thin-proxy gateway."""

from __future__ import annotations

import json
import os
from pathlib import Path

from fastapi.testclient import TestClient as FastApiTestClient
from server.app import create_unified_app
from server.config import (
    FEATURE_FLAG_KEYS,
    IDENTITY_FILE,
    get_app_identity,
    get_feature_flags,
    get_upstream_hub_url,
)

ROOT = Path(__file__).resolve().parent.parent.parent


def test_identity_json_exists_and_has_required_keys() -> None:
    assert IDENTITY_FILE.is_file()
    raw = json.loads(IDENTITY_FILE.read_text(encoding="utf-8"))
    for key in (
        "displayName",
        "shortName",
        "subtitle",
        "description",
        "slug",
        "serviceId",
        "imageRepo",
        "repoSlug",
        "packageId",
        "defaultPort",
    ):
        assert raw.get(key), f"Missing identity key: {key}"


def test_identity_env_overrides() -> None:
    saved = {k: os.environ.get(k) for k in ("APP_DISPLAY_NAME", "APP_SLUG", "APP_SERVICE_ID")}
    try:
        os.environ["APP_DISPLAY_NAME"] = "Custom Hub"
        os.environ["APP_SLUG"] = "custom-hub"
        os.environ["APP_SERVICE_ID"] = "custom-hub-service"
        ident = get_app_identity()
        assert ident.display_name == "Custom Hub"
        assert ident.slug == "custom-hub"
        assert ident.service_id == "custom-hub-service"
    finally:
        for k, v in saved.items():
            if v is None:
                os.environ.pop(k, None)
            else:
                os.environ[k] = v


def test_feature_flag_keys_match_dict() -> None:
    flags = get_feature_flags()
    assert len(FEATURE_FLAG_KEYS) == len(flags) == 10
    for key in ("media", "hermes", "webhooks", "calls", "finance", "ocr", "shop", "switchcraft", "morphe", "nexscore"):
        assert key in flags


def test_upstream_hub_url_strips_trailing_slash() -> None:
    prev = os.environ.get("HUB_UPSTREAM_URL")
    try:
        os.environ["HUB_UPSTREAM_URL"] = " https://hub.example.test/ "
        assert get_upstream_hub_url() == "https://hub.example.test"
    finally:
        if prev is None:
            os.environ.pop("HUB_UPSTREAM_URL", None)
        else:
            os.environ["HUB_UPSTREAM_URL"] = prev


def test_gateway_thin_proxy_mode_forwards_health_and_api() -> None:
    import threading
    from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
    from urllib.parse import urlparse

    class _Handler(BaseHTTPRequestHandler):
        def log_message(self, *_args: object) -> None:
            return

        def do_GET(self) -> None:  # noqa: N802
            parsed = urlparse(self.path)
            if parsed.path == "/api/health":
                body = json.dumps({"status": "ok"}).encode("utf-8")
            elif parsed.path == "/api/v1/radio/favorites":
                body = json.dumps({"proxied_path": parsed.path, "q": parsed.query}).encode("utf-8")
            else:
                self.send_response(404)
                self.end_headers()
                return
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
        client = FastApiTestClient(gw)
        h = client.get("/api/health")
        assert h.status_code == 200
        payload = h.json()
        assert payload["mode"] == "thin-proxy"
        assert payload["status"] == "ok"
        assert payload["canonical_name"] == get_app_identity().slug
        assert payload["upstreams"]["hub"]["ok"] is True

        r = client.get("/api/v1/radio/favorites?limit=5")
        assert r.status_code == 200
        assert r.json() == {"proxied_path": "/api/v1/radio/favorites", "q": "limit=5"}
    finally:
        srv.shutdown()
        srv.server_close()
        t.join(timeout=3)


def test_manifest_and_identity_stay_in_sync() -> None:
    ident = json.loads((ROOT / "app-identity.json").read_text(encoding="utf-8"))
    manifest = json.loads((ROOT / "web" / "public" / "manifest.webmanifest").read_text(encoding="utf-8"))
    assert manifest["name"] == ident["displayName"]
    assert manifest["short_name"] == ident["shortName"]


def test_identity_derived_links_and_logo_master() -> None:
    ident = get_app_identity()
    assert ident.repo_url == f"https://github.com/{ident.repo_slug}"
    assert ident.releases_url == f"{ident.repo_url}/releases"
    assert ident.pages_url.startswith("https://") and ident.pages_url.endswith("/")
    raw = json.loads((ROOT / "app-identity.json").read_text(encoding="utf-8"))
    logo_src = ROOT / raw["logo"]["source"]
    assert logo_src.is_file(), f"Missing master logo: {logo_src}"
