"""Unit tests for the Home Assistant style internal system plugins REST API."""

from __future__ import annotations

from unittest.mock import patch

from aiohttp import web
from aiohttp.test_utils import AioHTTPTestCase
from faserf_update_core import (
    CATEGORY_APPS,
    ManagedUpdateItem,
    UpdateActionResult,
    UpdateCategoryMeta,
    UpdateEngine,
    UpdateProviderCapabilities,
)
from server.hermes_hub import system_plugins_api, update_engine_api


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


class TestSystemPluginsApi(AioHTTPTestCase):
    async def get_application(self) -> web.Application:
        engine = UpdateEngine()
        engine.register_provider(_FakeUpdateProvider())
        await engine.check_all({})
        update_engine_api.set_update_engine(engine)
        app = web.Application()
        app.router.add_routes(system_plugins_api.system_plugins_routes)
        return app

    async def test_auth_required(self) -> None:
        assert (await self.client.get("/api/v1/system-plugins")).status == 401
        assert (await self.client.get("/api/v1/system-plugins/backup/state")).status == 401
        assert (await self.client.post("/api/v1/system-plugins/backup/actions/backup.list")).status == 401

    async def test_list_and_read_states(self) -> None:
        with patch.object(system_plugins_api, "request_user", return_value="owner"):
            resp = await self.client.get("/api/v1/system-plugins")
            assert resp.status == 200
            data = await resp.json()
            slugs = {p["slug"] for p in data["plugins"]}
            assert {
                "updates-hub",
                "backup",
                "diagnostics",
                "universal-search",
                "wallpaper-screensaver",
                "themes",
            } <= slugs

            for slug in ("updates-hub", "backup", "diagnostics", "themes"):
                s_resp = await self.client.get(f"/api/v1/system-plugins/{slug}/state")
                assert s_resp.status == 200
                s_data = await s_resp.json()
                assert s_data["state"]["slug"] == slug

            assert (await self.client.get("/api/v1/system-plugins/missing/state")).status == 404

    async def test_actions_dispatch(self) -> None:
        with patch.object(system_plugins_api, "request_user", return_value="owner"):
            chk = await self.client.post(
                "/api/v1/system-plugins/updates-hub/actions/update.check", json={"force": True}
            )
            assert chk.status == 200
            chk_data = await chk.json()
            assert chk_data["items"][0]["entity_state"]["latest_version"] == "1.1.0"

            skp = await self.client.post(
                "/api/v1/system-plugins/updates-hub/actions/update.skip", json={"item_id": "demo-app"}
            )
            assert skp.status == 200
            assert "skipped:demo-app" in (await skp.json())["message"]

            thm = await self.client.post(
                "/api/v1/system-plugins/themes/actions/theme.set", json={"theme_id": "graphite"}
            )
            assert thm.status == 200
            assert (await thm.json())["active_theme"] == "graphite"

            bad_thm = await self.client.post(
                "/api/v1/system-plugins/themes/actions/theme.set", json={"theme_id": "neon"}
            )
            assert bad_thm.status == 400

            bkp = await self.client.post("/api/v1/system-plugins/backup/actions/backup.list")
            assert bkp.status == 200

            hlth = await self.client.post("/api/v1/system-plugins/diagnostics/actions/diagnostics.check_health")
            assert hlth.status == 200

            assert (await self.client.post("/api/v1/system-plugins/backup/actions/unknown.op")).status == 404

    async def test_tier2_system_plugins(self) -> None:
        with patch.object(system_plugins_api, "request_user", return_value="owner"):
            listing = await (await self.client.get("/api/v1/system-plugins")).json()
            slugs = {p["slug"] for p in listing["plugins"]}
            tier2 = {"profiles", "weather", "phone-link", "oidc-account-sync", "tv-studio"}
            assert tier2 <= slugs
            for slug in tier2:
                st = await self.client.get(f"/api/v1/system-plugins/{slug}/state")
                assert st.status == 200
                assert (await st.json())["state"]["slug"] == slug

            sw = await self.client.post(
                "/api/v1/system-plugins/profiles/actions/profiles.switch", json={"profile_id": "kids"}
            )
            assert sw.status == 200 and (await sw.json())["active_profile_id"] == "kids"
            assert (
                await self.client.post(
                    "/api/v1/system-plugins/profiles/actions/profiles.verify_pin", json={"pin": "1234"}
                )
            ).status == 200
            assert (
                await self.client.post(
                    "/api/v1/system-plugins/profiles/actions/profiles.verify_pin", json={"pin": "ab"}
                )
            ).status == 400

            loc = await self.client.post(
                "/api/v1/system-plugins/weather/actions/weather.set_location", json={"location": "Berlin"}
            )
            assert loc.status == 200 and (await loc.json())["weather"]["location"] == "Berlin"

            pair = await self.client.post(
                "/api/v1/system-plugins/phone-link/actions/phone_link.pair", json={"device_id": "pixel-9"}
            )
            assert pair.status == 200 and len((await pair.json())["paired_devices"]) == 1

            lnk = await self.client.post(
                "/api/v1/system-plugins/oidc-account-sync/actions/oidc_sync.link",
                json={"provider": "homeassistant", "subject": "ha-1"},
            )
            assert lnk.status == 200 and (await lnk.json())["accounts"][0]["provider"] == "homeassistant"
            ulnk = await self.client.post(
                "/api/v1/system-plugins/oidc-account-sync/actions/oidc_sync.unlink",
                json={"provider": "homeassistant"},
            )
            assert ulnk.status == 200

            pr = await self.client.post(
                "/api/v1/system-plugins/tv-studio/actions/tv_studio.apply_preset", json={"preset": "kids"}
            )
            assert pr.status == 200 and (await pr.json())["layout"]["preset"] == "kids"
            bad_pr = await self.client.post(
                "/api/v1/system-plugins/tv-studio/actions/tv_studio.apply_preset", json={"preset": "invalid"}
            )
            assert bad_pr.status == 400
