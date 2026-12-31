# SPDX-License-Identifier: GPL-3.0-only
"""Wave 3 tests: Hermes flag exemptions, sub-flag gating, subapps persistence, and OIDC parity."""

from __future__ import annotations

import asyncio
import json
from pathlib import Path
from unittest.mock import AsyncMock, patch

import pytest
from aiohttp import web
from fastapi.testclient import TestClient
from server.app import create_unified_app
from server.bootstrap_config import load_server_config_state, run_startup_bootstrap_import
from server.config import get_subapp_yaml_config
from server.hermes_hub import config as hermes_config
from server.hermes_hub import main as hermes_main
from server.hermes_hub import oidc as hermes_oidc
from server.media_hub import oidc as media_oidc


def test_hermes_disabled_serves_core_routes_and_degrades_chats(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("HUB_DATA_DIR", str(tmp_path))
    monkeypatch.setenv("DATA_DIR", str(tmp_path))
    monkeypatch.setenv("HUB_ENABLE_HERMES", "false")

    app = create_unified_app(upstream_url="")
    client = TestClient(app)

    setup_resp = client.get("/api/v1/setup")
    assert setup_resp.status_code != 200 or setup_resp.json().get("enabled") is not False

    bootstrap_resp = client.get("/api/v1/client-bootstrap")
    assert bootstrap_resp.status_code != 200 or bootstrap_resp.json().get("enabled") is not False

    chats_resp = client.get("/api/v1/chats/threads")
    assert chats_resp.status_code == 200
    body = chats_resp.json()
    assert body["ok"] is True
    assert body["enabled"] is False
    assert body["threads"] == []


def test_subflags_gate_finance_webhooks_and_calls_with_503(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("HUB_ENABLE_HERMES", "true")
    monkeypatch.setenv("HUB_ENABLE_FINANCE", "false")
    monkeypatch.setenv("HUB_ENABLE_WEBHOOKS", "false")
    monkeypatch.setenv("HUB_ENABLE_CALLS", "false")

    app = create_unified_app(upstream_url="")
    client = TestClient(app)

    for path in ("/api/finance/overview", "/api/finance/benchmarks", "/api/v1/finance/summary"):
        resp = client.get(path)
        assert resp.status_code == 503, f"Expected 503 for {path}, got {resp.status_code}"
        assert resp.json()["feature"] == "finance"

    trade_resp = client.post("/api/webhook/alpaca", json={})
    assert trade_resp.status_code == 503
    assert trade_resp.json()["feature"] == "finance"

    hook_resp = client.post("/api/webhook/jellyfin", json={})
    assert hook_resp.status_code == 503
    assert hook_resp.json()["feature"] == "webhooks"

    call_resp = client.get("/api/calls/pending")
    assert call_resp.status_code == 503
    assert call_resp.json()["feature"] == "calls"

    rtc_resp = client.get("/api/voice/webrtc/status")
    assert rtc_resp.status_code == 503
    assert rtc_resp.json()["feature"] == "calls"


def test_hermes_startup_skips_finance_db_when_disabled(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("HUB_ENABLE_FINANCE", "false")
    fin_db = AsyncMock()
    fin_mkt = AsyncMock()
    with (
        patch.object(hermes_main, "init_pg_state", AsyncMock()),
        patch.object(hermes_main, "init_finance_db", fin_db),
        patch.object(hermes_main, "init_finance_market_db", fin_mkt),
        patch.object(hermes_main.upstream, "start", AsyncMock()),
        patch.object(hermes_main, "start_paseo_bridge", AsyncMock()),
        patch.object(hermes_main, "sync_ha_entities_from_mcp", AsyncMock()),
        patch.object(hermes_main, "start_on_demand_watchdog", lambda: None),
        patch("server.hermes_hub.update_scheduler.start_update_scheduler", lambda *_a: None),
        patch("server.hermes_hub.dnd_engine.start_dnd_scheduler", lambda: None),
        patch("server.hermes_hub.system_plugins_lifecycle.get_lifecycle_manager") as mock_lm,
        patch("server.hermes_hub.workflows.scheduler.get_workflow_scheduler") as mock_ws,
        patch("server.hermes_hub.mqtt_bridge.start_hermes_mqtt_bus", AsyncMock()),
        patch.object(hermes_main, "get_hmas_instances") as mock_hmas,
    ):
        mock_lm.return_value.startup = AsyncMock()
        mock_ws.return_value.start = lambda: None
        mock_hmas.return_value = (None, AsyncMock(start=lambda: None))
        asyncio.run(hermes_main.on_startup({}))
    fin_db.assert_not_called()
    fin_mkt.assert_not_called()


def test_subapps_persist_on_bootstrap_import_and_load_from_state(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("HUB_DATA_DIR", str(tmp_path))
    monkeypatch.setenv("DATA_DIR", str(tmp_path))
    monkeypatch.delenv("SERVER_CONFIG_PATH", raising=False)

    cfg_dir = tmp_path / "import"
    cfg_dir.mkdir(parents=True)
    cfg_file = cfg_dir / "server-config.json"
    cfg_file.write_text(
        json.dumps(
            {
                "schema_version": 1,
                "preset": "default",
                "subapps": {
                    "sso_cookie_domain": ".example.test",
                    "apps": {"media": {"subdomain": "media"}},
                },
            }
        ),
        encoding="utf-8",
    )

    result = run_startup_bootstrap_import(tmp_path)
    assert result["ok"] is True
    assert result["imported"] is True

    state = load_server_config_state(tmp_path)
    assert state["subapps"]["sso_cookie_domain"] == ".example.test"

    loaded = get_subapp_yaml_config()
    assert loaded["sso_cookie_domain"] == ".example.test"
    assert loaded["apps"]["media"]["subdomain"] == "media"


def test_oidc_issuer_auto_derives_from_hass_url_and_bootstrap_state(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("DATA_DIR", str(tmp_path))
    monkeypatch.setenv("HUB_DATA_DIR", str(tmp_path))
    monkeypatch.setenv("OIDC_ENABLED", "true")
    monkeypatch.setenv("OIDC_CLIENT_ID", "cevlon-client")
    monkeypatch.delenv("OIDC_ISSUER_URL", raising=False)
    monkeypatch.delenv("HA_URL", raising=False)
    monkeypatch.setenv("HASS_URL", "https://hass.example.test/")
    monkeypatch.setattr(hermes_config, "OIDC_ISSUER_URL", "")
    monkeypatch.setattr(hermes_config, "OIDC_CLIENT_ID", "cevlon-client")

    assert media_oidc._build_config({}).oidc_issuer_url == "https://hass.example.test/oidc"
    assert hermes_config.resolve_oidc_issuer_url() == "https://hass.example.test/oidc"
    assert hermes_oidc._build_spec("ha").issuer_url == "https://hass.example.test/oidc"

    monkeypatch.delenv("HASS_URL", raising=False)
    (tmp_path / "server_config_state.json").write_text(
        json.dumps({"integrations": {"home_assistant_url": "https://state-ha.example.test/"}}),
        encoding="utf-8",
    )
    assert media_oidc._build_config({}).oidc_issuer_url == "https://state-ha.example.test/oidc"
    assert hermes_config.resolve_oidc_issuer_url() == "https://state-ha.example.test/oidc"


def test_hermes_oidc_enforces_allowed_groups(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(hermes_config, "OIDC_ENABLED", True)
    monkeypatch.setattr(hermes_config, "OIDC_ISSUER_URL", "https://ha.example.test/oidc")
    monkeypatch.setattr(hermes_config, "OIDC_CLIENT_ID", "cevlon-client")
    monkeypatch.setattr(hermes_config, "OIDC_ALLOWED_EMAILS", set())
    monkeypatch.setattr(hermes_config, "OIDC_ALLOWED_SUBS", set())
    monkeypatch.setattr(hermes_config, "OIDC_ALLOWED_GROUPS", {"admins"})
    monkeypatch.setattr(hermes_config, "ALLOWED_USER_ID", "12345")

    hermes_oidc._TX_STORE["st1"] = {"provider": "ha", "native": False, "native_redirect": "", "exp": 9999999999.0}
    from aiohttp.test_utils import make_mocked_request

    req_bad = make_mocked_request("GET", "/api/auth/oidc/ha/callback?code=c1&state=st1")
    fake_client = AsyncMock()
    fake_client.get_provider = lambda _p: type("S", (), {"is_configured": True})()
    fake_client.exchange_code = AsyncMock(return_value=("ha", {"sub": "u1", "groups": ["users"]}))
    with patch.object(hermes_oidc, "_get_client", return_value=fake_client):
        with pytest.raises(web.HTTPFound) as exc_info:
            asyncio.run(hermes_oidc._finish_callback(req_bad, "ha"))
    assert "oidc_error=unauthorized_group" in str(exc_info.value.location)
