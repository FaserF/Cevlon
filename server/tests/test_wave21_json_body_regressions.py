# SPDX-License-Identifier: GPL-3.0-only
"""Regression tests for Wave 21 non-dict and invalid JSON body handling."""

from __future__ import annotations

import json
from typing import Any

import pytest
from aiohttp.streams import EmptyStreamReader
from aiohttp.test_utils import make_mocked_request
from server.hermes_hub import conductor, notification_mesh, voice_oversight, webrtc_signaling


class _DummyPayload:
    def at_eof(self) -> bool:
        return False


def _json_request(method: str, path: str, payload: Any = None, *, raw_error: Exception | None = None, can_read: bool = True):
    headers = {"Content-Type": "application/json", "Content-Length": str(len(json.dumps(payload)))} if can_read else {}
    req = make_mocked_request(
        method,
        path,
        headers=headers,
        payload=_DummyPayload() if can_read else EmptyStreamReader(),
    )

    async def _json() -> Any:
        if raw_error is not None:
            raise raw_error
        return payload

    req.json = _json  # type: ignore[method-assign]
    return req


@pytest.mark.asyncio
@pytest.mark.parametrize("bad_payload", [[], "str", 123, None])
async def test_non_dict_json_returns_400_across_wave21_routes(
    monkeypatch: pytest.MonkeyPatch,
    bad_payload: Any,
) -> None:
    monkeypatch.setattr(notification_mesh, "_authorized_user", lambda _req: "user-1")

    async def _fail_kill(**_kwargs: Any) -> dict[str, Any]:
        raise AssertionError("kill_active_agents must not be called on non-dict JSON")

    monkeypatch.setattr(voice_oversight, "kill_active_agents", _fail_kill)

    assert (await voice_oversight.http_kill_switch(_json_request("POST", "/api/oversight/kill-switch", bad_payload))).status == 400
    assert (
        await notification_mesh.api_mesh_dismiss(
            _json_request("POST", "/api/v1/notifications/mesh/m1/dismiss", bad_payload)
        )
    ).status == 400
    assert (await conductor.create_task(_json_request("POST", "/conductor/v1/tasks", bad_payload))).status == 400
    assert (await conductor.execute_conductor_dag(_json_request("POST", "/conductor/v1/dag", bad_payload))).status == 400
    assert (await webrtc_signaling.handle_webrtc_offer(_json_request("POST", "/api/voice/webrtc/offer", bad_payload))).status == 400
    assert (
        await webrtc_signaling.handle_ice_candidate(_json_request("POST", "/api/voice/webrtc/candidate", bad_payload))
    ).status == 400
    assert (
        await webrtc_signaling.handle_webrtc_voice_turn(_json_request("POST", "/api/voice/webrtc/turn", bad_payload))
    ).status == 400


@pytest.mark.asyncio
async def test_kill_switch_invalid_json_returns_400_and_empty_body_defaults(monkeypatch: pytest.MonkeyPatch) -> None:
    called: list[bool] = []

    async def _fake_kill(*, kill_all: bool, agent_id: Any = None) -> dict[str, Any]:
        called.append(kill_all)
        return {"ok": True, "kill_all": kill_all, "agent_id": agent_id}

    monkeypatch.setattr(voice_oversight, "kill_active_agents", _fake_kill)

    bad = _json_request("POST", "/api/oversight/kill-switch", raw_error=ValueError("bad json"))
    assert (await voice_oversight.http_kill_switch(bad)).status == 400
    assert called == []

    empty = _json_request("POST", "/api/oversight/kill-switch", can_read=False)
    assert (await voice_oversight.http_kill_switch(empty)).status == 200
    assert called == [True]


@pytest.mark.asyncio
async def test_conductor_create_task_tolerates_non_dict_nested_fields(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(conductor, "broadcast_conductor_event", lambda _evt, _data: None)
    conductor.TASKS.clear()

    req = _json_request(
        "POST",
        "/conductor/v1/tasks",
        {"prompt": "ship fix", "repo": "not-a-dict", "spec": ["bad"], "requirements": 42},
    )
    resp = await conductor.create_task(req)
    assert resp.status == 201
    assert len(conductor.TASKS) == 1
    task = next(iter(conductor.TASKS.values()))
    assert task["repo"] == {"url": "", "base_ref": "main"}
    assert task["spec"] == {"prompt": "ship fix"}
    assert task["requirements"] == {"cli": "opencode", "model": "smart"}
