# SPDX-License-Identifier: GPL-3.0-only
"""Contract tests for hermes_hub TV Remote v1 routes."""

from __future__ import annotations

from unittest.mock import AsyncMock, patch

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from server.hermes_hub import tv_remote_v1_routes as routes_mod


def _make_app() -> web.Application:
    app = web.Application()
    app.add_routes(routes_mod.tv_remote_v1_routes)
    return app


@pytest.mark.asyncio
async def test_debloat_returns_candidates_and_packages() -> None:
    async with TestClient(TestServer(_make_app())) as client:
        resp = await client.get("/api/v1/debloat?brand=google_tv")
        assert resp.status == 200
        data = await resp.json()
        assert data["ok"] is True
        assert data["candidates"] == data["packages"]
        assert len(data["packages"]) >= 1


@pytest.mark.asyncio
async def test_tweaks_and_shell_dispatch_and_validate(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("TV_REMOTE_DEFAULT_SERIAL", raising=False)
    monkeypatch.delenv("DEFAULT_TV_SERIAL", raising=False)

    mock_dispatch = AsyncMock(return_value={"ok": True, "output": "ok"})
    mock_list = AsyncMock(return_value=[])

    with (
        patch.object(routes_mod, "request_user", return_value=None),
        patch.object(routes_mod, "dispatch_launcher_command", mock_dispatch),
        patch.object(routes_mod, "list_launcher_devices", mock_list),
    ):
        async with TestClient(TestServer(_make_app())) as client:
            assert (await client.post("/api/v1/tweaks", json={"key": "clear_caches", "value": "1"})).status == 401
            assert (await client.post("/api/v1/shell", json={"command": "uptime"})).status == 401

    with (
        patch.object(routes_mod, "request_user", return_value="u1"),
        patch.object(routes_mod, "dispatch_launcher_command", mock_dispatch),
        patch.object(routes_mod, "list_launcher_devices", mock_list),
    ):
        async with TestClient(TestServer(_make_app())) as client:
            # Disconnected -> 409
            r_tweak_disc = await client.post("/api/v1/tweaks", json={"key": "clear_caches", "value": "1"})
            assert r_tweak_disc.status == 409
            assert (await r_tweak_disc.json())["error"] == "no_tv_device_connected"

            r_shell_disc = await client.post("/api/v1/shell", json={"command": "uptime"})
            assert r_shell_disc.status == 409
            assert (await r_shell_disc.json())["error"] == "no_tv_device_connected"

            # Allowlist and metacharacter guards remain active
            assert (await client.post("/api/v1/shell", json={"command": "rm -rf /"})).status == 403
            assert (await client.post("/api/v1/shell", json={"command": "uptime; id"})).status == 400

    # Connected fallback selects TV device from list_launcher_devices()
    mock_list_tv = AsyncMock(
        return_value=[
            {"device_id": "phone-1", "platform": "android"},
            {"device_id": "tv-living", "platform": "android-tv"},
        ]
    )
    mock_dispatch.reset_mock()
    with (
        patch.object(routes_mod, "request_user", return_value="u1"),
        patch.object(routes_mod, "dispatch_launcher_command", mock_dispatch),
        patch.object(routes_mod, "list_launcher_devices", mock_list_tv),
    ):
        async with TestClient(TestServer(_make_app())) as client:
            r_tweak = await client.post("/api/v1/tweaks", json={"key": "animation_scale", "value": "0.5"})
            assert r_tweak.status == 200
            mock_dispatch.assert_awaited_with(
                "tv-living", "tv_tweak", {"key": "animation_scale", "value": "0.5"}
            )

            mock_dispatch.reset_mock()
            r_shell = await client.post("/api/v1/shell", json={"command": "getprop ro.product.model"})
            assert r_shell.status == 200
            mock_dispatch.assert_awaited_with(
                "tv-living", "shell", {"command": "getprop ro.product.model"}
            )


@pytest.mark.asyncio
async def test_pointer_and_vitals_routes(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("TV_REMOTE_DEFAULT_SERIAL", raising=False)
    monkeypatch.delenv("DEFAULT_TV_SERIAL", raising=False)
    mock_dispatch = AsyncMock(return_value={"ok": True, "mem": "123MB"})

    with (
        patch.object(routes_mod, "dispatch_launcher_command", mock_dispatch),
        patch.object(routes_mod, "list_launcher_devices", AsyncMock(return_value=[])),
    ):
        async with TestClient(TestServer(_make_app())) as client:
            r_ptr = await client.post("/api/v1/remote/pointer", json={"x": 0.5, "y": 0.5, "click": True})
            assert r_ptr.status == 409
            assert (await r_ptr.json())["error"] == "no_tv_device_connected"

            r_vit = await client.get("/api/v1/vitals")
            assert r_vit.status == 409
            assert (await r_vit.json())["error"] == "no_tv_device_connected"

            r_bad = await client.post("/api/v1/remote/pointer", json={"dx": "not-a-num"})
            assert r_bad.status == 400

    monkeypatch.setenv("TV_REMOTE_DEFAULT_SERIAL", "env-tv-01")
    with (
        patch.object(routes_mod, "dispatch_launcher_command", mock_dispatch),
        patch.object(routes_mod, "list_launcher_devices", AsyncMock(return_value=[])),
    ):
        async with TestClient(TestServer(_make_app())) as client:
            r_click = await client.post("/api/v1/remote/pointer", json={"x": 0.5, "y": 0.5, "click": True})
            assert r_click.status == 200
            mock_dispatch.assert_awaited_with(
                "env-tv-01", "click", {"click": True, "x": 0.5, "y": 0.5}
            )

            mock_dispatch.reset_mock()
            r_swipe = await client.post("/api/v1/remote/pointer", json={"dx": 15, "dy": -5, "click": False})
            assert r_swipe.status == 200
            mock_dispatch.assert_awaited_with(
                "env-tv-01", "swipe", {"click": False, "dx": 15.0, "dy": -5.0}
            )

            mock_dispatch.reset_mock()
            r_vit = await client.get("/api/v1/vitals")
            assert r_vit.status == 200
            assert (await r_vit.json())["mem"] == "123MB"
            mock_dispatch.assert_awaited_with("env-tv-01", "vitals", {})
