# SPDX-License-Identifier: GPL-3.0-only
"""Tests for server-side sandboxed JS plugin runtime covering all 18 bundled plugins."""

from __future__ import annotations

import shutil
from pathlib import Path

import pytest
from server.media_hub.sandboxed_plugin_runtime import (
    CORE_FACET_HOOKS,
    ServerSandboxedPluginHost,
    validate_js_source,
)

REPO_PLUGINS_DIR = Path(__file__).resolve().parents[2] / "plugins"


def test_all_18_bundled_plugins_loaded_and_validated() -> None:
    host = ServerSandboxedPluginHost(plugins_dir=REPO_PLUGINS_DIR)
    plugins = host.list_plugins()
    assert len(plugins) == 18
    for p in plugins:
        info = host.get_facets(p["slug"])
        assert info is not None
        assert len(info["all_supported_facets"]) == len(CORE_FACET_HOOKS)
        assert info["facets"], f"{p['slug']} should bind at least one facet"


def test_validate_js_source_blocks_dangerous_constructs() -> None:
    with pytest.raises(ValueError, match="eval"):
        validate_js_source("eval('1+1')")
    with pytest.raises(ValueError, match="require"):
        validate_js_source("const fs = require('fs');")
    with pytest.raises(ValueError, match="process.env"):
        validate_js_source("const x = process.env.SECRET;")


@pytest.mark.skipif(shutil.which("node") is None, reason="node binary not available")
def test_all_18_bundled_plugins_execute_primary_hook() -> None:
    host = ServerSandboxedPluginHost(plugins_dir=REPO_PLUGINS_DIR)
    for p in host.list_plugins():
        slug = p["slug"]
        facets = p["facets"]
        if "notification_assistant" in facets:
            res = host.execute_hook(
                slug,
                "onNotificationTriage",
                {"title": "Meeting tomorrow 14:00", "body": "OTP 123456 deadline", "options": {"enabled": True}},
            )
            assert res["ok"] is True, f"{slug} triage failed: {res}"
            job = host.execute_hook(
                slug,
                "onAssistantJob",
                {"kind": "run_safe_routine", "routine_id": "set_dnd_focus", "options": {"allow_safe_routines": True}},
            )
            assert job["ok"] is True, f"{slug} job failed: {job}"
        elif "notification_source" in facets:
            poll = host.execute_hook(slug, "onNotificationSourcePoll", {"events": [], "options": {"enabled": True}})
            assert poll["ok"] is True, f"{slug} poll failed: {poll}"
            assert isinstance(poll["result"].get("items"), list)
            act = host.execute_hook(
                slug,
                "onNotificationSourceAct",
                {"item_id": "n1", "os_key": "k1", "action_id": "ack", "options": {"enabled": False}},
            )
            assert act["ok"] is True, f"{slug} act failed: {act}"
            assert act["result"].get("ok") is False, f"{slug} should respect ctx.options.enabled=false"
        elif "connector_interface" in facets:
            cards = host.execute_hook(slug, "onConnectorCards", {"options": {}})
            assert cards["ok"] is True, f"{slug} cards failed: {cards}"
            assert isinstance(cards["result"].get("items"), list)
            if slug == "wiki-js":
                srch = host.execute_hook(slug, "onSearch", {"query": "test", "options": {}})
                assert srch["ok"] is True, f"{slug} search failed: {srch}"
        else:
            pytest.fail(f"Unexpected facets for {slug}: {facets}")


def test_get_facets_resolves_canonical_aliases() -> None:
    host = ServerSandboxedPluginHost(plugins_dir=REPO_PLUGINS_DIR)
    # wiki-js declares connector_interface and settings_panel; verify aliases map cleanly.
    info = host.get_facets("wiki-js")
    assert info is not None
    assert "connector_interface" in info["facets"]
    assert "settings_panel" in info["facets"]


@pytest.mark.skipif(shutil.which("node") is None, reason="node binary not available")
def test_execute_hook_propagates_top_level_enabled_into_options() -> None:
    host = ServerSandboxedPluginHost(plugins_dir=REPO_PLUGINS_DIR)
    res = host.execute_hook(
        "action-loop-assistant",
        "onNotificationTriage",
        {"title": "Meeting tomorrow 14:00", "enabled": False},
    )
    assert res["ok"] is True
    assert res["result"]["action"] == "pass"
    assert res["result"]["reason"] == "disabled"


@pytest.mark.skipif(shutil.which("node") is None, reason="node binary not available")
def test_all_nine_core_facets_execute_via_server_host(tmp_path: Path) -> None:
    pdir = tmp_path / "all-nine-demo"
    pdir.mkdir()
    (pdir / "config.yaml").write_text(
        "\n".join(
            [
                "name: All Nine Demo",
                "version: 1.0.0",
                "engine: js:all-nine-demo",
                "facets:",
                "  - virtual_app",
                "  - media_catalog",
                "  - audio_source",
                "  - smart_home",
                "  - connector_interface",
                "  - automation",
                "  - settings_panel",
                "  - inline_preview",
                "  - update_source",
                "options:",
                "  tag: srv9",
                "schema:",
                "  tag: str",
            ]
        ),
        encoding="utf-8",
    )
    (pdir / "plugin.js").write_text(
        "\n".join(
            [
                "function onVirtualAppPage(r, p, ctx) { return { route: r, title: ctx.options.tag }; }",
                "function onMediaBrowse(lib, pg, ctx) { return { items: [{ id: 'm1', title: ctx.options.tag }] }; }",
                "function onMediaResolveStream(id, ctx) { return { item_id: id, url: 'https://example.org/' + ctx.options.tag }; }",
                "function onAudioSearch(q, ctx) { return { items: [{ id: 'a1', title: ctx.options.tag }] }; }",
                "function onAudioResolveStream(id, ctx) { return { track_id: id, url: 'https://example.org/' + ctx.options.tag + '.mp3' }; }",
                "function onSmartHomeEntities(d, ctx) { return { entities: [{ entity_id: 'light.k', state: ctx.options.tag }] }; }",
                "function onSmartHomeCall(dom, svc, eid, data, ctx) { return { success: true, message: dom + '.' + svc + ':' + ctx.options.tag }; }",
                "function onConnectorCards(ctx) { return [{ id: 'c1', title: ctx.options.tag }]; }",
                "function onAction(id, p, ctx) { return { success: true, message: id + ':' + ctx.options.tag }; }",
                "function onSettingsChanged(ctx) { return { status: 'healthy', message: ctx.options.tag }; }",
                "function resolvePreview(ctx) { return { stream_url: 'https://example.org/' + ctx.options.tag }; }",
                "function onUpdateCheck(ctx) { return { items: [{ id: ctx.options.tag }] }; }",
            ]
        ),
        encoding="utf-8",
    )
    host = ServerSandboxedPluginHost(plugins_dir=tmp_path)
    info = host.get_facets("all-nine-demo")
    assert info is not None
    for facet in (
        "virtual_app",
        "media_catalog",
        "audio_source",
        "smart_home",
        "connector_interface",
        "automation",
        "settings_panel",
        "inline_preview",
        "update_source",
    ):
        assert facet in info["facets"], f"Missing facet binding: {facet}"

    assert host.execute_hook("all-nine-demo", "onVirtualAppPage", {"route": "/"})["result"]["title"] == "srv9"
    assert host.execute_hook("all-nine-demo", "onMediaBrowse", {"libraryId": "all", "page": 1})["result"]["items"][0]["title"] == "srv9"
    assert host.execute_hook("all-nine-demo", "onMediaResolveStream", {"itemId": "m1"})["result"]["url"] == "https://example.org/srv9"
    assert host.execute_hook("all-nine-demo", "onAudioSearch", {"query": "q"})["result"]["items"][0]["title"] == "srv9"
    assert host.execute_hook("all-nine-demo", "onAudioResolveStream", {"trackId": "a1"})["result"]["url"] == "https://example.org/srv9.mp3"
    assert host.execute_hook("all-nine-demo", "onSmartHomeEntities", {"domainFilter": "light"})["result"]["entities"][0]["state"] == "srv9"
    assert host.execute_hook("all-nine-demo", "onSmartHomeCall", {"domain": "light", "service": "turn_on", "entityId": "light.k"})["result"]["message"] == "light.turn_on:srv9"
    assert host.execute_hook("all-nine-demo", "onConnectorCards", {})["result"]["items"][0]["title"] == "srv9"
    assert host.execute_hook("all-nine-demo", "onAction", {"actionId": "run"})["result"]["message"] == "run:srv9"
    assert host.execute_hook("all-nine-demo", "onSettingsChanged", {})["result"]["message"] == "srv9"
    assert host.execute_hook("all-nine-demo", "resolvePreview", {"item_id": "m1"})["result"]["stream_url"] == "https://example.org/srv9"
    assert host.execute_hook("all-nine-demo", "onUpdateCheck", {})["result"]["items"][0]["id"] == "srv9"
