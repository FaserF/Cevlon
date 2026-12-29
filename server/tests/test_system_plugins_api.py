"""Unit tests for the unified `/api/v1/plugins/*` system plugin state & action API."""

from __future__ import annotations

import asyncio
from pathlib import Path
from types import SimpleNamespace

from faserf_update_core import (
    CATEGORY_APPS,
    ManagedUpdateItem,
    UpdateActionResult,
    UpdateCategoryMeta,
    UpdateEngine,
    UpdateProviderCapabilities,
)
from fastapi import FastAPI, HTTPException, Request
from fastapi.testclient import TestClient
from server.hermes_hub import update_engine_api
from server.media_hub.auth import AuthPrincipal
from server.media_hub.routes_plugins_unified import build_unified_plugins_router


class _FakeUpdateProvider:
    provider_id = "update-source-apps"
    display_name = "Apps"
    origin = "server"
    categories = [UpdateCategoryMeta(id=CATEGORY_APPS, label="Apps")]

    def __init__(self) -> None:
        self._item = ManagedUpdateItem(
            "demo-app",
            "hub",
            "Hub",
            "Demo App",
            category=CATEGORY_APPS,
            installed_version="1.0.0",
            latest_version="1.1.0",
            has_update=True,
            supports_backup=True,
            supports_release_notes=True,
        )

    def capabilities(self) -> UpdateProviderCapabilities:
        return UpdateProviderCapabilities(
            can_install=True, can_skip=True, supports_backup=True, supports_release_notes=True
        )

    async def check_updates(self, context: dict) -> list[ManagedUpdateItem]:
        return [self._item]

    async def install_update(
        self, item: ManagedUpdateItem, *, backup: bool | None = None, version: str | None = None
    ) -> UpdateActionResult:
        return UpdateActionResult(ok=True, message=f"installed:{item.id}:{version}:{backup}")

    async def skip_update(self, item: ManagedUpdateItem) -> UpdateActionResult:
        return UpdateActionResult(ok=True, message=f"skipped:{item.id}")

    async def clear_skip(self, item: ManagedUpdateItem) -> UpdateActionResult:
        return UpdateActionResult(ok=True, message=f"cleared:{item.id}")

    async def cancel_update(self, item: ManagedUpdateItem) -> UpdateActionResult:
        return UpdateActionResult(ok=True)

    async def refresh_item(self, item: ManagedUpdateItem) -> ManagedUpdateItem | None:
        return item

    async def fetch_release_notes(self, item: ManagedUpdateItem) -> str | None:
        return "Notes"


def _make_client(tmp_path: Path) -> TestClient:
    engine = UpdateEngine()
    engine.register_provider(_FakeUpdateProvider())
    asyncio.run(engine.check_all({}))
    update_engine_api.set_update_engine(engine)

    def _get_user(request: Request) -> AuthPrincipal:
        if request.headers.get("Authorization") != "Bearer owner-token":
            raise HTTPException(status_code=401, detail="Authentication required")
        return AuthPrincipal(user_id="owner", role="owner", provider="test")

    app = FastAPI()
    app.include_router(build_unified_plugins_router(SimpleNamespace(extensions=None, ws_bus=None), _get_user, _get_user, tmp_path))
    return TestClient(app)


def test_auth_required(tmp_path: Path) -> None:
    client = _make_client(tmp_path)
    assert client.get("/api/v1/plugins").status_code == 401
    assert client.get("/api/v1/plugins/backup/state").status_code == 401
    assert client.post("/api/v1/plugins/backup/actions/backup.list", json={}).status_code == 401


def test_list_and_read_states(tmp_path: Path) -> None:
    client = _make_client(tmp_path)
    headers = {"Authorization": "Bearer owner-token"}
    resp = client.get("/api/v1/plugins", headers=headers)
    assert resp.status_code == 200
    slugs = {p["slug"] for p in resp.json()["plugins"]}
    assert {
        "updates-hub",
        "backup",
        "diagnostics",
        "universal-search",
        "wallpaper-screensaver",
        "themes",
    } <= slugs

    for slug in ("updates-hub", "backup", "diagnostics", "themes"):
        s_resp = client.get(f"/api/v1/plugins/{slug}/state", headers=headers)
        assert s_resp.status_code == 200
        assert s_resp.json()["state"]["slug"] == slug

    assert client.get("/api/v1/plugins/missing/state", headers=headers).status_code == 404


def test_actions_dispatch(tmp_path: Path) -> None:
    client = _make_client(tmp_path)
    headers = {"Authorization": "Bearer owner-token"}

    chk = client.post("/api/v1/plugins/updates-hub/actions/update.check", json={"force": True}, headers=headers)
    assert chk.status_code == 200
    assert chk.json()["items"][0]["entity_state"]["latest_version"] == "1.1.0"

    skp = client.post("/api/v1/plugins/updates-hub/actions/update.skip", json={"item_id": "demo-app"}, headers=headers)
    assert skp.status_code == 200
    assert "skipped:demo-app" in skp.json()["message"]

    thm = client.post("/api/v1/plugins/themes/actions/theme.set", json={"theme_id": "graphite"}, headers=headers)
    assert thm.status_code == 200
    assert thm.json()["active_theme"] == "graphite"

    bad_thm = client.post("/api/v1/plugins/themes/actions/theme.set", json={"theme_id": "neon"}, headers=headers)
    assert bad_thm.status_code == 400

    assert client.post("/api/v1/plugins/backup/actions/backup.list", json={}, headers=headers).status_code == 200
    assert (
        client.post("/api/v1/plugins/diagnostics/actions/diagnostics.check_health", json={}, headers=headers).status_code
        == 200
    )
    assert client.post("/api/v1/plugins/backup/actions/unknown.op", json={}, headers=headers).status_code == 404


def test_tier2_system_plugins(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("DATA_DIR", str(tmp_path))
    client = _make_client(tmp_path)
    headers = {"Authorization": "Bearer owner-token"}
    slugs = {p["slug"] for p in client.get("/api/v1/plugins", headers=headers).json()["plugins"]}
    tier2 = {"profiles", "weather", "phone-link", "oidc-account-sync", "tv-studio"}
    assert tier2 <= slugs
    for slug in tier2:
        st = client.get(f"/api/v1/plugins/{slug}/state", headers=headers)
        assert st.status_code == 200
        assert st.json()["state"]["slug"] == slug

    sw = client.post("/api/v1/plugins/profiles/actions/profiles.switch", json={"profile_id": "kids"}, headers=headers)
    assert sw.status_code == 200 and sw.json()["active_profile_id"] == "kids"
    missing_pin = client.post(
        "/api/v1/plugins/profiles/actions/profiles.verify_pin", json={"pin": "1234"}, headers=headers
    )
    assert missing_pin.status_code == 400 and missing_pin.json()["detail"] == "pin_not_configured"
    assert (
        client.post(
            "/api/v1/plugins/profiles/actions/profiles.set_pin", json={"pin": "1234"}, headers=headers
        ).status_code
        == 200
    )
    ok_pin = client.post(
        "/api/v1/plugins/profiles/actions/profiles.verify_pin", json={"pin": "1234"}, headers=headers
    )
    assert ok_pin.status_code == 200 and ok_pin.json()["verified"] is True
    bad_pin = client.post(
        "/api/v1/plugins/profiles/actions/profiles.verify_pin", json={"pin": "9999"}, headers=headers
    )
    assert bad_pin.status_code == 403 and bad_pin.json()["detail"] == "invalid_pin"
    assert (
        client.post("/api/v1/plugins/profiles/actions/profiles.verify_pin", json={"pin": "ab"}, headers=headers).status_code
        == 400
    )

    loc = client.post("/api/v1/plugins/weather/actions/weather.set_location", json={"location": "Berlin"}, headers=headers)
    assert loc.status_code == 200 and loc.json()["weather"]["location"] == "Berlin"

    pair = client.post("/api/v1/plugins/phone-link/actions/phone_link.pair", json={"device_id": "pixel-9"}, headers=headers)
    assert pair.status_code == 200 and len(pair.json()["paired_devices"]) == 1

    lnk = client.post(
        "/api/v1/plugins/oidc-account-sync/actions/oidc_sync.link",
        json={"provider": "homeassistant", "subject": "ha-1"},
        headers=headers,
    )
    assert lnk.status_code == 200 and lnk.json()["accounts"][0]["provider"] == "homeassistant"
    ulnk = client.post(
        "/api/v1/plugins/oidc-account-sync/actions/oidc_sync.unlink",
        json={"provider": "homeassistant"},
        headers=headers,
    )
    assert ulnk.status_code == 200

    pr = client.post("/api/v1/plugins/tv-studio/actions/tv_studio.apply_preset", json={"preset": "kids"}, headers=headers)
    assert pr.status_code == 200 and pr.json()["layout"]["preset"] == "kids"
    bad_pr = client.post("/api/v1/plugins/tv-studio/actions/tv_studio.apply_preset", json={"preset": "invalid"}, headers=headers)
    assert bad_pr.status_code == 400
