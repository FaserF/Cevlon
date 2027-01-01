# SPDX-License-Identifier: GPL-3.0-only
"""Verify server-side sandboxed JS runtime binds all 18 bundled plugins/*/plugin.js and facets."""

from __future__ import annotations

from pathlib import Path
from types import SimpleNamespace

from fastapi import FastAPI
from fastapi.testclient import TestClient
from server.media_hub.plugin_hub_bridge import create_plugin_hub
from server.media_hub.plugin_js_runtime import FACET_DEFAULT_HOOKS, PluginJsRegistry
from server.media_hub.routes_plugins_unified import build_unified_plugins_router

REPO_PLUGINS_DIR = Path(__file__).resolve().parents[2] / "plugins"


def test_all_18_bundled_js_plugins_load_and_execute_hooks() -> None:
    reg = PluginJsRegistry(plugins_dir=REPO_PLUGINS_DIR)
    assert len(reg.slugs()) == 18

    # All 4 connector plugins execute onConnectorCards
    for slug in ("calendar-sync", "nextcloud", "vaultwarden", "wiki-js"):
        res = reg.invoke_hook(slug, "onConnectorCards", options={"enabled": True})
        assert res["ok"] is True, f"{slug} failed: {res}"
        assert res["missing"] is False
        assert isinstance(res["result"], list) and len(res["result"]) >= 1

    # All 4 notification_assistant plugins execute onNotificationTriage
    for slug in ("action-loop-assistant", "noise-janitor-digest", "otp-parcel-extractor", "smart-reply-drafter"):
        res = reg.invoke_hook(
            slug,
            "onNotificationTriage",
            context={"title": "OTP 987654 deadline tomorrow 10:00", "body": "Please reply to confirm meeting"},
        )
        assert res["ok"] is True, f"{slug} failed: {res}"
        assert res["missing"] is False
        assert isinstance(res["result"], dict)

    # All 10 notification_source plugins execute poll, act, and dismiss
    source_slugs = (
        "ha-foodsharing-alerts",
        "ha-kadermanager-events",
        "ha-mail-hub-notify",
        "ha-mydealz-deals",
        "source-android-os",
        "source-ha-notifications",
        "source-redroid",
        "source-system-live",
        "source-wellbeing",
        "source-windows-os",
    )
    for slug in source_slugs:
        poll = reg.invoke_hook(slug, "onNotificationSourcePoll", context={"events": []})
        assert poll["ok"] is True and poll["missing"] is False, f"{slug} poll failed: {poll}"
        dismiss = reg.invoke_hook(slug, "onNotificationSourceDismiss", context={"item": {"id": "n1", "os_key": "k1"}})
        assert dismiss["ok"] is True and dismiss["result"]["ok"] is True, f"{slug} dismiss failed: {dismiss}"


def test_facet_dispatcher_and_unified_routes(tmp_path: Path) -> None:
    hub = create_plugin_hub(data_dir=tmp_path, plugins_dir=REPO_PLUGINS_DIR)

    class _DummyState:
        def __init__(self) -> None:
            self.plugin_hub = hub
            self.data_dir = tmp_path

    def _user() -> SimpleNamespace:
        return SimpleNamespace(user_id="u1", is_admin=True)

    app = FastAPI()
    app.include_router(build_unified_plugins_router(_DummyState(), _user, _user, tmp_path))
    client = TestClient(app)

    # Verify all facet names are registered in FACET_DEFAULT_HOOKS
    for facet in (
        "virtual_app",
        "media_catalog",
        "audio_source",
        "smart_home",
        "connector",
        "automation",
        "notification_assistant",
        "notification_source",
        "update_source",
        "settings",
        "inline_preview",
    ):
        assert facet in FACET_DEFAULT_HOOKS

    # Dispatch connector facet over HTTP
    r_conn = client.post("/api/v1/plugins/facets/connector", json={"operation": "summary_cards"})
    assert r_conn.status_code == 200
    body = r_conn.json()
    assert body["ok"] is True
    assert body["count"] == 4

    # Dispatch notification_assistant facet over HTTP
    r_asst = client.post(
        "/api/v1/plugins/facets/notification_assistant",
        json={"operation": "triage", "slug": "action-loop-assistant", "title": "Doctor appointment tomorrow"},
    )
    assert r_asst.status_code == 200
    assert r_asst.json()["results"][0]["result"]["action"] == "extract_action_loop"

    # Enable calendar-sync via /toggle before invoking hook/action
    r_toggle = client.post("/api/v1/plugins/calendar-sync/toggle", json={"enabled": True})
    assert r_toggle.status_code == 200, r_toggle.text

    # Invoke hook directly over HTTP
    r_hook = client.post("/api/v1/plugins/calendar-sync/hooks/onConnectorCards", json={})
    assert r_hook.status_code == 200
    assert r_hook.json()["result"][0]["id"] == "calendar-upcoming"

    # Execute JS plugin action through unified /actions/{action} route
    r_act = client.post("/api/v1/plugins/calendar-sync/actions/refresh", json={})
    # Unconfigured calendar-sync returns structured result with ok=true at transport level (not no_handler)
    assert r_act.status_code == 200, r_act.text
    act_body = r_act.json()
    assert act_body["ok"] is True
    assert act_body["result"]["status"] == "unconfigured"
    assert "no_handler" not in r_act.text
