# SPDX-License-Identifier: GPL-3.0-only
"""Targeted tests for Wave 4.3 & 4.4 plugin handlers, store actions, and live services."""

from __future__ import annotations

import json
import tarfile
from pathlib import Path
from types import SimpleNamespace

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from server.hermes_hub import mobile_link
from server.hermes_hub.system_plugins_api import dispatch_system_plugin_action
from server.hermes_hub.system_plugins_tier2 import load_system_plugin_store, save_system_plugin_store
from server.hermes_hub.system_plugins_tier3 import read_tier3_state
from server.media_hub.auth import AuthPrincipal
from server.media_hub.routes_plugins_unified import build_unified_plugins_router


class _FakeExtMgr:
    def __init__(self) -> None:
        self.extensions = {
            "ext.demo": SimpleNamespace(
                manifest=SimpleNamespace(id="ext.demo", version="1.0.0"),
                pending_update={"version": "1.2.0", "versionCode": 2},
            )
        }

    async def check_and_apply_updates(self, *, github_token: str = "") -> list[dict]:
        del github_token
        return [{"id": "ext.demo", "status": "updated", "version": "1.2.0"}]

    def refresh_pending_updates(self) -> int:
        return 1

    async def install_from_repos(
        self, ext_id: str, *, github_token: str = "", approve_escalations: bool = False
    ) -> SimpleNamespace | None:
        del github_token, approve_escalations
        if ext_id == "ext.demo":
            return SimpleNamespace(manifest=SimpleNamespace(id="ext.demo", version="1.2.0"))
        return None


class _FakeWs:
    def __init__(self) -> None:
        self.closed = False
        self.frames: list[dict] = []

    async def send_json(self, frame: dict) -> None:
        self.frames.append(frame)


def test_update_all_and_upgrade_routes(tmp_path: Path) -> None:
    def _admin() -> AuthPrincipal:
        return AuthPrincipal(user_id="owner", role="owner", provider="test")

    app = FastAPI()
    app.include_router(
        build_unified_plugins_router(
            SimpleNamespace(extensions=_FakeExtMgr(), ws_bus=None, github_token=""),
            _admin,
            _admin,
            tmp_path,
        )
    )
    client = TestClient(app)

    upd_all = client.post("/api/v1/plugins/all/actions/update-all", json={})
    assert upd_all.status_code == 200
    assert upd_all.json()["count"] == 1
    assert upd_all.json()["updated"][0]["id"] == "ext.demo"

    upg = client.post("/api/v1/plugins/ext.demo/actions/upgrade", json={})
    assert upg.status_code == 200
    assert upg.json()["version"] == "1.2.0"
    assert upg.json()["status"] == "updated"

    missing = client.post("/api/v1/plugins/does-not-exist/actions/upgrade", json={})
    assert missing.status_code == 404


@pytest.mark.asyncio
async def test_backup_create_and_verify_real_archive(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DATA_DIR", str(tmp_path))
    store = load_system_plugin_store()
    store["active_theme"] = "warm"
    store["api_token"] = "should-be-redacted"
    save_system_plugin_store(store)

    status, created = await dispatch_system_plugin_action("backup", "backup.create", {"label": "unit"})
    assert status == 200 and created["ok"] is True
    bid = created["backup_id"]
    assert bid.endswith(".tar.gz")
    archive = tmp_path / "backups" / bid
    assert archive.is_file()

    with tarfile.open(archive, mode="r:gz") as tar:
        raw_state = tar.extractfile("system_plugins_state.json")
        snap = json.loads(raw_state.read().decode("utf-8"))
        assert snap["active_theme"] == "warm"
        assert snap["api_token"] == "[REDACTED]"

    v_status, verified = await dispatch_system_plugin_action("backup", "backup.verify", {"backup_id": bid})
    assert v_status == 200 and verified["ok"] is True and verified["verified"] is True

    m_status, missing = await dispatch_system_plugin_action("backup", "backup.verify", {"backup_id": "missing.tar.gz"})
    assert m_status == 404 and missing["ok"] is False


@pytest.mark.asyncio
async def test_repairs_search_weather_and_ws_dispatch(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("DATA_DIR", str(tmp_path))
    monkeypatch.delenv("HA_TOKEN", raising=False)
    monkeypatch.delenv("HASS_TOKEN", raising=False)
    monkeypatch.delenv("JELLYFIN_INTERNAL_URL", raising=False)
    monkeypatch.delenv("JELLYFIN_EXTERNAL_URL", raising=False)
    monkeypatch.delenv("WEATHER_LAT", raising=False)
    monkeypatch.delenv("WEATHER_LON", raising=False)

    (tmp_path / "routines.json").write_text(
        json.dumps([{"id": "rt-1", "name": "EveningCinema", "description": "Dim lights"}]),
        encoding="utf-8",
    )
    (tmp_path / "music_bookmarks.json").write_text(
        json.dumps({"bookmarks": [{"id": "bm-1", "title": "IntroDrop", "track_id": "trk-1"}]}),
        encoding="utf-8",
    )

    r_status, r_data = await dispatch_system_plugin_action("diagnostics", "repairs.list", {})
    assert r_status == 200 and r_data["ok"] is True
    repair_ids = {r["id"] for r in r_data["repairs"]}
    assert "no_verified_backups" in repair_ids
    assert "missing_jellyfin_url" in repair_ids

    reidx_status, reidx = await dispatch_system_plugin_action("universal-search", "search.reindex", {})
    assert reidx_status == 200 and reidx["indexed_count"] > 10

    q_status, q_rt = await dispatch_system_plugin_action("universal-search", "search.query", {"query": "EveningCinema"})
    assert q_status == 200 and q_rt["results"][0]["source"] == "routines"

    q_bm_status, q_bm = await dispatch_system_plugin_action("universal-search", "search.query", {"query": "IntroDrop"})
    assert q_bm_status == 200 and q_bm["results"][0]["source"] == "bookmarks"

    w_status, w_data = await dispatch_system_plugin_action("weather", "weather.refresh", {})
    assert w_status == 200 and w_data["ok"] is False and w_data["status"] == "unconfigured"

    # Offline WS check
    monkeypatch.setattr(mobile_link, "_WS_CONNECTIONS", {})
    assert read_tier3_state("device-mesh")["entities"]["binary_sensor.cevlon_mesh_healthy"] is False
    assert read_tier3_state("companion-adb")["entities"]["binary_sensor.cevlon_companion_bridge_ready"] is False
    _, ring_off = await dispatch_system_plugin_action("phone-link", "phone_link.ring", {})
    assert ring_off["ok"] is False and ring_off["status"] == "offline"

    # Connected WS check
    fake_ws = _FakeWs()
    monkeypatch.setattr(mobile_link, "_WS_CONNECTIONS", {"pixel-9": fake_ws})
    assert read_tier3_state("device-mesh")["entities"]["binary_sensor.cevlon_mesh_healthy"] is True
    assert read_tier3_state("companion-adb")["entities"]["binary_sensor.cevlon_companion_bridge_ready"] is True

    _, wp = await dispatch_system_plugin_action(
        "wallpaper-screensaver", "wallpaper.set", {"wallpaper_id": "builtin:dusk"}
    )
    assert wp["ok"] is True and wp["status"] == "dispatched" and wp["dispatched"] == 1
    assert fake_ws.frames[-1]["action"] == "wallpaper.set"

    await dispatch_system_plugin_action("companion-adb", "adb.pair_device", {"device_id": "pixel-9"})
    _, key_res = await dispatch_system_plugin_action(
        "companion-adb", "adb.send_key", {"device_id": "pixel-9", "keycode": "HOME"}
    )
    assert key_res["ok"] is True and key_res["status"] == "dispatched" and key_res["dispatched"] == 1
