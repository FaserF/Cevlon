# SPDX-License-Identifier: GPL-3.0-only
"""Tests for server JS plugin runtime executing all 18 bundled plugins/*/plugin.js modules."""

from __future__ import annotations

import pytest
from server.hermes_hub.js_plugin_runtime import (
    HOOK_CANDIDATES,
    execute_js_plugin_hook,
    is_js_plugin,
    list_js_plugins,
    validate_js_source,
)

CONNECTOR_SLUGS = ("calendar-sync", "nextcloud", "vaultwarden", "wiki-js")
ASSISTANT_SLUGS = (
    "action-loop-assistant",
    "noise-janitor-digest",
    "otp-parcel-extractor",
    "smart-reply-drafter",
)
SOURCE_SLUGS = (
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


def test_discovers_all_18_bundled_js_plugins() -> None:
    slugs = {entry["slug"] for entry in list_js_plugins()}
    expected = set(CONNECTOR_SLUGS) | set(ASSISTANT_SLUGS) | set(SOURCE_SLUGS)
    assert expected.issubset(slugs)
    assert len(expected) == 18
    assert all(is_js_plugin(slug) for slug in expected)
    assert not is_js_plugin("../escape")


def test_hook_candidates_cover_all_9_facets_plus_notification_hooks() -> None:
    required = {
        "onVirtualAppPage",
        "onMediaBrowse",
        "onMediaResolveStream",
        "onAudioSearch",
        "onAudioResolveStream",
        "onSmartHomeEntities",
        "onSmartHomeCall",
        "onConnectorCards",
        "onAction",
        "onUpdateCheck",
        "onUpdateInstall",
        "onUpdateSkip",
        "onUpdateClearSkip",
        "onUpdateCancel",
        "onUpdateReleaseNotes",
        "resolvePreview",
        "onNotificationTriage",
        "onAssistantJob",
        "onReflexFeedback",
        "onNotificationSourcePoll",
        "onNotificationSourceAct",
        "onNotificationSourceDismiss",
    }
    assert required.issubset(HOOK_CANDIDATES.keys())


def test_security_validation_blocks_forbidden_patterns() -> None:
    assert validate_js_source("function onConnectorCards() { return []; }") is None
    assert validate_js_source("eval('1+1')") is not None
    assert validate_js_source("const f = new Function('return 1');") is not None
    assert validate_js_source("require('fs')") is not None


@pytest.mark.asyncio
@pytest.mark.parametrize("slug", CONNECTOR_SLUGS)
async def test_connector_plugins_execute_on_connector_cards(slug: str) -> None:
    res = await execute_js_plugin_hook(slug, "onConnectorCards", {"options": {"enabled": True}})
    assert res["ok"] is True, res
    assert res["hook"] == "onConnectorCards"
    assert isinstance(res["result"], list) and len(res["result"]) >= 1
    assert res["result"][0].get("id")


@pytest.mark.asyncio
@pytest.mark.parametrize("slug", ASSISTANT_SLUGS)
async def test_assistant_plugins_execute_triage_hook(slug: str) -> None:
    res = await execute_js_plugin_hook(
        slug,
        "onNotificationTriage",
        {"title": "Meeting tomorrow at 10:00", "body": "Code 123456 deadline Friday", "options": {"enabled": True}},
    )
    assert res["ok"] is True, res
    assert res["hook"] == "onNotificationTriage"
    assert isinstance(res["result"], dict)


@pytest.mark.asyncio
@pytest.mark.parametrize("slug", SOURCE_SLUGS)
async def test_notification_source_plugins_execute_poll_hook(slug: str) -> None:
    res = await execute_js_plugin_hook(
        slug,
        "onNotificationSourcePoll",
        {"events": [], "options": {"enabled": True}},
    )
    assert res["ok"] is True, res
    assert res["hook"] == "onNotificationSourcePoll"
    assert isinstance(res["result"], dict)
    assert res["result"].get("ok") is True


@pytest.mark.asyncio
@pytest.mark.parametrize(
    ("slug", "action_id"),
    [
        ("calendar-sync", "refresh"),
        ("nextcloud", "status"),
        ("vaultwarden", "alive"),
        ("wiki-js", "search"),
    ],
)
async def test_connector_plugins_execute_on_action(slug: str, action_id: str) -> None:
    res = await execute_js_plugin_hook(
        slug,
        "onAction",
        {"actionId": action_id, "params": {}, "options": {"enabled": True}},
    )
    assert res["ok"] is True, res
    assert res["hook"] == "onAction"
    assert isinstance(res["result"], dict)
    assert res["result"].get("status") == "unconfigured"


@pytest.mark.asyncio
async def test_wiki_js_executes_on_search() -> None:
    res = await execute_js_plugin_hook("wiki-js", "onSearch", {"query": "homelab"})
    assert res["ok"] is True, res
    assert res["hook"] == "onSearch"
    assert isinstance(res["result"], list)


@pytest.mark.asyncio
@pytest.mark.parametrize("slug", ASSISTANT_SLUGS)
async def test_assistant_plugins_execute_job_and_feedback_hooks(slug: str) -> None:
    job_res = await execute_js_plugin_hook(
        slug,
        "onAssistantJob",
        {"job": {"kind": "check_open_loops", "loops": []}, "options": {"enabled": True}},
    )
    assert job_res["ok"] is True, job_res
    assert job_res["hook"] == "onAssistantJob"
    assert isinstance(job_res["result"], dict)

    fb_res = await execute_js_plugin_hook(
        slug,
        "onReflexFeedback",
        {"feedback": {"decision": "approve_routine", "routine_id": "set_dnd_focus"}, "options": {"enabled": True}},
    )
    assert fb_res["ok"] is True, fb_res
    assert fb_res["hook"] == "onReflexFeedback"
    assert isinstance(fb_res["result"], dict)


@pytest.mark.asyncio
@pytest.mark.parametrize("slug", SOURCE_SLUGS)
async def test_notification_source_plugins_execute_act_and_dismiss_hooks(slug: str) -> None:
    act_res = await execute_js_plugin_hook(
        slug,
        "onNotificationSourceAct",
        {"action": {"action_id": "open", "item_id": "item_1", "os_key": "k1"}, "options": {"enabled": True}},
    )
    assert act_res["ok"] is True, act_res
    assert act_res["hook"] == "onNotificationSourceAct"
    assert isinstance(act_res["result"], dict)

    dismiss_res = await execute_js_plugin_hook(
        slug,
        "onNotificationSourceDismiss",
        {"item": {"id": "item_1", "os_key": "k1"}, "options": {"enabled": True}},
    )
    assert dismiss_res["ok"] is True, dismiss_res
    assert dismiss_res["hook"] == "onNotificationSourceDismiss"
    assert isinstance(dismiss_res["result"], dict)


def test_unified_plugin_routes_expose_cards_hooks_and_action_fallback(tmp_path) -> None:
    from types import SimpleNamespace

    from fastapi import FastAPI
    from fastapi.testclient import TestClient
    from server.media_hub.auth import AuthPrincipal
    from server.media_hub.routes_plugins_unified import build_unified_plugins_router

    principal = AuthPrincipal(user_id="owner", role="owner")
    app = FastAPI()
    app.include_router(
        build_unified_plugins_router(
            state=SimpleNamespace(),
            get_user=lambda: principal,
            get_admin=lambda: principal,
            data_dir=tmp_path,
        )
    )
    client = TestClient(app)

    # Disabled by default (opt-in connector) returns empty cards and status=disabled
    cards_disabled = client.get("/api/v1/plugins/calendar-sync/cards")
    assert cards_disabled.status_code == 200, cards_disabled.text
    assert cards_disabled.json()["cards"] == []

    action_disabled = client.post("/api/v1/plugins/calendar-sync/actions/calendar_sync.refresh", json={})
    assert action_disabled.status_code == 200, action_disabled.text
    assert action_disabled.json()["result"]["status"] == "disabled"

    # Enabling the plugin via /toggle activates cards and action dispatch
    toggle_resp = client.post("/api/v1/plugins/calendar-sync/toggle", json={"enabled": True})
    assert toggle_resp.status_code == 200, toggle_resp.text

    cards_resp = client.get("/api/v1/plugins/calendar-sync/cards")
    assert cards_resp.status_code == 200, cards_resp.text
    cards_body = cards_resp.json()
    assert cards_body["ok"] is True
    assert len(cards_body["cards"]) >= 1

    hook_resp = client.post(
        "/api/v1/plugins/otp-parcel-extractor/hooks/onNotificationTriage",
        json={"title": "Security Code", "body": "Your code is 123456", "options": {"enabled": True}},
    )
    assert hook_resp.status_code == 200, hook_resp.text
    assert hook_resp.json()["ok"] is True

    action_resp = client.post(
        "/api/v1/plugins/calendar-sync/actions/calendar_sync.refresh",
        json={},
    )
    assert action_resp.status_code == 200, action_resp.text
    action_body = action_resp.json()
    assert action_body["ok"] is True
    assert action_body["result"]["status"] == "unconfigured"
