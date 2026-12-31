# SPDX-License-Identifier: GPL-3.0-only
"""Tests for subdomain-aware PWA Sub-App gateway routing, manifests, icons, SW, and SSO cookie rewriting."""

from __future__ import annotations

import json
from pathlib import Path

import pytest
from fastapi.testclient import TestClient
from server.app import create_unified_app
from server.subapps import (
    SUBAPP_CATALOG,
    SubAppConfig,
    build_subapp_manifest,
    find_subapp,
    inject_subapp_head,
    load_subapp_config,
    render_subapp_icon_svg,
    resolve_subapp_from_host,
    rewrite_sso_set_cookie,
)


def test_catalog_contains_25_virtual_apps_plus_2_plugins() -> None:
    assert len(SUBAPP_CATALOG) == 27
    core = [s for s in SUBAPP_CATALOG if s.has_system_alias and s.category != "PLUGIN"]
    assert len(core) == 12
    for embedded_id in ("plugins", "updates"):
        embedded = find_subapp(embedded_id)
        assert embedded is not None and embedded.has_system_alias is False
        assert embedded.web_route == "settings" and embedded.web_tab == "plugins_updates"
    sc = find_subapp("switchcraft")
    assert sc is not None and sc.has_system_alias is True and sc.accent_color_hex == "#D64938"
    assert find_subapp("transit") is not None
    assert find_subapp("morphe") is not None
    assert find_subapp("music") is not None
    assert find_subapp("webapps") is not None
    assert find_subapp("webapps").id == "pwa_host"
    assert find_subapp("messages").id == "messaging_hub"


def test_resolve_subapp_wildcard_and_override(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("SUBAPP_BASE_DOMAIN", "example.com")
    monkeypatch.setenv("SUBAPP_DOMAINS_JSON", json.dumps({"hermes": "ai.example.com"}))
    cfg = load_subapp_config()
    assert resolve_subapp_from_host("music.example.com", cfg).id == "music"
    assert resolve_subapp_from_host("transit.example.com", cfg).id == "transit"
    assert resolve_subapp_from_host("switchcraft.example.com", cfg).id == "switchcraft"
    assert resolve_subapp_from_host("morphe.example.com", cfg).id == "morphe"
    assert resolve_subapp_from_host("ai.example.com", cfg).id == "hermes"
    assert resolve_subapp_from_host("music.localhost:8198", cfg).id == "music"
    assert resolve_subapp_from_host("example.com", cfg) is None
    assert resolve_subapp_from_host("deep.sub.example.com", cfg) is None


def test_rewrite_sso_set_cookie() -> None:
    raw = "hub_session=abc123; Path=/; HttpOnly; Secure"
    out = rewrite_sso_set_cookie(raw, "example.com")
    assert "Domain=.example.com" in out
    assert "SameSite=Lax" in out
    assert "HttpOnly" in out
    other = "other_cookie=1; Path=/"
    assert rewrite_sso_set_cookie(other, "example.com") == other


def test_manifest_icon_and_head_injection() -> None:
    spec = find_subapp("media")
    assert spec is not None
    manifest = build_subapp_manifest(spec)
    assert manifest["id"] == "faserf-subapp-media"
    assert manifest["display"] == "standalone"
    assert "window-controls-overlay" in manifest["display_override"]
    assert "share_target" in manifest
    svg = render_subapp_icon_svg(spec)
    assert svg.startswith("<svg")
    assert spec.title in svg
    injected = inject_subapp_head(
        "<html><head><title>Hub</title></head><body></body></html>",
        spec,
        SubAppConfig(base_domain="example.com", launcher_origin="https://example.com"),
    )
    assert "<title>Media</title>" in injected
    assert "window.__FASERF_SUBAPP__" in injected


def test_gateway_serves_dynamic_subapp_manifest_icon_sw_and_html(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    static_dir = tmp_path / "dist"
    static_dir.mkdir()
    (static_dir / "index.html").write_text(
        "<html><head><title>Launcher Hub</title></head><body>ok</body></html>", encoding="utf-8"
    )
    (static_dir / "manifest.webmanifest").write_text(json.dumps({"name": "Launcher Hub"}), encoding="utf-8")

    monkeypatch.setenv("SUBAPP_BASE_DOMAIN", "example.com")
    monkeypatch.setenv("SUBAPP_SSO_COOKIE_DOMAIN", ".example.com")
    app = create_unified_app(static_dir=static_dir, upstream_url="")

    client = TestClient(app)
    if True:
        # Main hub host keeps hub manifest
        resp = client.get("/manifest.webmanifest", headers={"X-Forwarded-Host": "example.com"})
        assert resp.status_code == 200
        assert resp.json()["name"] == "Launcher Hub"

        # Sub-app host gets dynamic manifest, SW, icon, and injected HTML
        m_resp = client.get("/manifest.webmanifest", headers={"X-Forwarded-Host": "music.example.com"})
        assert m_resp.status_code == 200
        manifest = m_resp.json()
        assert manifest["id"] == "faserf-subapp-music"
        assert manifest["name"] == "Music"

        sw_resp = client.get("/sw.js", headers={"X-Forwarded-Host": "music.example.com"})
        assert sw_resp.status_code == 200
        assert 'SUBAPP_ID = "music"' in sw_resp.text

        icon_resp = client.get("/subapp-icon/music.svg")
        assert icon_resp.status_code == 200
        assert "<svg" in icon_resp.text

        html_resp = client.get("/", headers={"X-Forwarded-Host": "music.example.com"})
        assert html_resp.status_code == 200
        body = html_resp.text
        assert "<title>Music</title>" in body
        assert '"id": "music"' in body

        cfg_resp = client.get("/api/v1/subapps/config", headers={"X-Forwarded-Host": "music.example.com"})
        assert cfg_resp.status_code == 200
        cfg = cfg_resp.json()
        assert cfg["activeSubAppId"] == "music"
        assert cfg["ssoEnabled"] is True
        assert cfg["links"]["hermes"] == "https://hermes.example.com"
