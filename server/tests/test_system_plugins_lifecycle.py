# SPDX-License-Identifier: GPL-3.0-only
"""Tests for SystemPluginLifecycleManager topological boot order and API exposure."""

from __future__ import annotations

import pytest
from aiohttp.test_utils import make_mocked_request
from server.hermes_hub import system_plugins_api
from server.hermes_hub.system_plugins_lifecycle import (
    SystemPluginLifecycleManager,
    SystemPluginSpec,
    resolve_boot_order,
)


def test_resolve_boot_order_respects_deps_and_order() -> None:
    specs = {
        "ui": SystemPluginSpec(slug="ui", initialization_order=10, system_dependencies=["core"]),
        "core": SystemPluginSpec(slug="core", initialization_order=50),
        "diag": SystemPluginSpec(slug="diag", initialization_order=5),
    }
    order = [s.slug for s in resolve_boot_order(specs)]
    assert order == ["diag", "core", "ui"]


def test_resolve_boot_order_rejects_cycles() -> None:
    specs = {
        "a": SystemPluginSpec(slug="a", system_dependencies=["b"]),
        "b": SystemPluginSpec(slug="b", system_dependencies=["a"]),
    }
    with pytest.raises(ValueError, match="Cycle detected"):
        resolve_boot_order(specs)


@pytest.mark.asyncio
async def test_startup_shutdown_hooks_order_and_required_fail_fast() -> None:
    events: list[str] = []
    specs = {
        "base": SystemPluginSpec(slug="base", initialization_order=10),
        "dependent": SystemPluginSpec(slug="dependent", initialization_order=20, system_dependencies=["base"]),
    }
    mgr = SystemPluginLifecycleManager(specs=specs)
    mgr.register_hook("base", "pre_init", lambda s, _: events.append(f"pre:{s}"))
    mgr.register_hook("base", "post_init", lambda s, _: events.append(f"post:{s}"))
    mgr.register_hook("dependent", "post_init", lambda s, _: events.append(f"post:{s}"))
    mgr.register_hook("base", "pre_shutdown", lambda s, _: events.append(f"stop:{s}"))
    mgr.register_hook("dependent", "pre_shutdown", lambda s, _: events.append(f"stop:{s}"))

    assert await mgr.startup() == ["base", "dependent"]
    assert events == ["pre:base", "post:base", "post:dependent"]
    assert await mgr.shutdown() == ["dependent", "base"]
    assert events[-2:] == ["stop:dependent", "stop:base"]

    def _boom(_slug: str, _meta: dict) -> None:
        raise OSError("boom")

    req_mgr = SystemPluginLifecycleManager(
        specs={"critical": SystemPluginSpec(slug="critical", required_for_startup=True)}
    )
    req_mgr.register_hook("critical", "pre_init", _boom)
    with pytest.raises(RuntimeError, match="critical"):
        await req_mgr.startup()


@pytest.mark.asyncio
async def test_system_plugins_api_exposes_lifecycle(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(system_plugins_api, "request_user", lambda _req: "owner-1")
    req = make_mocked_request("GET", "/api/v1/system-plugins")
    resp = await system_plugins_api.api_list_system_plugins(req)
    assert resp.status == 200
    import json

    payload = json.loads(resp.body.decode("utf-8"))
    assert payload["ok"] is True
    assert payload["plugins"]
    sample = payload["plugins"][0]
    assert "initialization_order" in sample
    assert "system_dependencies" in sample
    assert "lifecycle_status" in sample

    diag_req = make_mocked_request("GET", "/api/v1/system-plugins/diagnostics/state")
    diag_req.match_info["slug"] = "diagnostics"
    diag_resp = await system_plugins_api.api_get_system_plugin_state(diag_req)
    assert diag_resp.status == 200
    diag_payload = json.loads(diag_resp.body.decode("utf-8"))
    assert "lifecycle" in diag_payload["state"]
    assert "boot_order" in diag_payload["state"]["lifecycle"]
