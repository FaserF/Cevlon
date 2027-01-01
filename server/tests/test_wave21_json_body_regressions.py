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


def _json_request(
    method: str,
    path: str,
    payload: Any = None,
    *,
    raw_error: Exception | None = None,
    can_read: bool = True,
    match_info: dict[str, str] | None = None,
) -> Any:
    headers = {"Content-Type": "application/json", "Content-Length": str(len(json.dumps(payload)))} if can_read else {}
    req: Any = make_mocked_request(
        method,
        path,
        headers=headers,
        payload=_DummyPayload() if can_read else EmptyStreamReader(),
        match_info=match_info or {},
    )

    async def _json() -> Any:
        if raw_error is not None:
            raise raw_error
        return payload

    req.json = _json
    return req


@pytest.mark.asyncio
@pytest.mark.parametrize("bad_payload", [[], "str", 123, None])
async def test_non_dict_json_returns_400_across_wave21_routes(
    monkeypatch: pytest.MonkeyPatch,
    bad_payload: Any,
) -> None:
    monkeypatch.setattr(notification_mesh, "_authorized_user", lambda _req: "user-1")
    monkeypatch.setattr(notification_mesh, "_load_mesh", lambda: None)
    monkeypatch.setattr(notification_mesh, "_MESH_ITEMS", {"m1": {"ai_draft_reply": "ok", "title": "hi"}})

    async def _fail_kill(**_kwargs: Any) -> dict[str, Any]:
        raise AssertionError("kill_active_agents must not be called on non-dict JSON")

    monkeypatch.setattr(voice_oversight, "kill_active_agents", _fail_kill)

    assert (await voice_oversight.http_kill_switch(_json_request("POST", "/api/oversight/kill-switch", bad_payload))).status == 400
    assert (
        await notification_mesh.api_mesh_dismiss(
            _json_request("POST", "/api/v1/notifications/mesh/m1/dismiss", bad_payload)
        )
    ).status == 400
    assert (
        await notification_mesh.api_mesh_send_draft(
            _json_request("POST", "/api/v1/notifications/mesh/m1/send_draft", bad_payload, match_info={"id": "m1"})
        )
    ).status == 400
    assert (
        await notification_mesh.api_mesh_reflex(
            _json_request("POST", "/api/v1/notifications/mesh/m1/reflex", bad_payload, match_info={"id": "m1"})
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
async def test_notification_mesh_invalid_json_returns_400(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(notification_mesh, "_authorized_user", lambda _req: "user-1")
    monkeypatch.setattr(notification_mesh, "_load_mesh", lambda: None)
    monkeypatch.setattr(notification_mesh, "_MESH_ITEMS", {"m1": {"ai_draft_reply": "should not send", "title": "hi"}})

    async def _fail_action(*_args: Any, **_kwargs: Any) -> Any:
        raise AssertionError("mutation helper must not be called on invalid JSON")

    monkeypatch.setattr(notification_mesh, "dismiss_mesh_notification", _fail_action)
    monkeypatch.setattr(notification_mesh, "dispatch_mobile_command", _fail_action)
    monkeypatch.setattr(notification_mesh.learner, "save_reflex_playbook", _fail_action)

    def bad(path: str) -> Any:
        return _json_request("POST", path, raw_error=ValueError("corrupt"), match_info={"id": "m1"})
    assert (await notification_mesh.api_mesh_dismiss(bad("/api/v1/notifications/mesh/m1/dismiss"))).status == 400
    assert (await notification_mesh.api_mesh_send_draft(bad("/api/v1/notifications/mesh/m1/send_draft"))).status == 400
    assert (await notification_mesh.api_mesh_reflex(bad("/api/v1/notifications/mesh/m1/reflex"))).status == 400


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
    monkeypatch.setattr(conductor, "TASKS", {})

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


@pytest.mark.asyncio
@pytest.mark.parametrize("bad_payload", [[], "str", 123, None])
async def test_pairing_and_routes_reject_non_dict_json(
    monkeypatch: pytest.MonkeyPatch,
    bad_payload: Any,
) -> None:
    from server.hermes_hub import auth, instance_config, pairing, routes, users

    monkeypatch.setattr(auth, "request_user", lambda _req: "user-1")
    monkeypatch.setattr(users, "has_perm", lambda _uid, _perm: True)
    monkeypatch.setattr(instance_config, "load_instance_config", lambda: {"allow_local_auth": True})
    monkeypatch.setattr(routes, "_require_perm", lambda _req, _perm: None)
    monkeypatch.setattr(routes, "_uid", lambda _req: "user-1")
    monkeypatch.setattr(routes, "_id", lambda _req, _k: "s1")
    monkeypatch.setattr(routes, "resolve_session_alias", lambda sid: sid)
    monkeypatch.setattr(routes, "can_access_session", lambda _sid, _uid: True)
    monkeypatch.setattr(routes, "get_user_profile", lambda _uid: {"role": "owner", "first_name": "Owner", "role_title": "Owner"})

    assert (await pairing.api_pairing_revoke(_json_request("POST", "/api/v1/pairing/revoke", bad_payload))).status == 400
    assert (await pairing.api_local_register(_json_request("POST", "/api/v1/auth/local/register", bad_payload))).status == 400
    assert (await pairing.api_local_login(_json_request("POST", "/api/v1/auth/local/login", bad_payload))).status == 400
    assert (await routes.users_set_role(_json_request("POST", "/api/users/u1/role", bad_payload))).status == 400
    assert (await routes.hermes_new_session(_json_request("POST", "/api/hermes/sessions", bad_payload))).status == 400
    assert (await routes.hermes_chat(_json_request("POST", "/api/hermes/sessions/s1/chat", bad_payload))).status == 400


@pytest.mark.asyncio
@pytest.mark.parametrize("bad_topic", ["abc", "1_2", "-", "--5", {}, True, 3.9, float("inf"), float("-inf"), float("nan"), "1" * 5000])
async def test_hermes_new_session_rejects_invalid_topic_id(monkeypatch: pytest.MonkeyPatch, bad_topic: Any) -> None:
    from server.hermes_hub import routes

    monkeypatch.setattr(routes, "_uid", lambda _req: "user-1")
    monkeypatch.setattr(routes, "get_user_profile", lambda _uid: {"role": "owner", "first_name": "Owner", "role_title": "Owner"})
    req = _json_request("POST", "/api/hermes/sessions", {"title": "Test", "topic_id": bad_topic})
    assert (await routes.hermes_new_session(req)).status == 400
