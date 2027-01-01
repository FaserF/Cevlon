# SPDX-License-Identifier: GPL-3.0-only
"""Tests for Workflow Engine v2 evaluator, templates, cron/event/webhook scheduler, and YAML store."""

from __future__ import annotations

import datetime as dt
import hashlib
import hmac
import json

import pytest
from aiohttp.test_utils import make_mocked_request
from server.hermes_hub.workflows import (
    ConditionRule,
    WorkflowScheduler,
    cron_matches,
    evaluate_conditions,
    execute_v2_steps,
    render_templates,
)
from server.hermes_hub.workflows.scheduler import api_trigger_workflow_webhook
from server.hermes_hub.workflows.store import (
    flow_to_yaml,
    load_builtin_catalog,
    load_builtin_yaml,
    yaml_to_flow,
)


def test_all_condition_operators_and_logic() -> None:
    ctx = {"temp": 25, "tags": ["ops", "prod"], "msg": "disk critical alert", "meta": {"host": "nas-1"}}
    assert evaluate_conditions([ConditionRule(field="temp", operator="eq", value=25)], ctx)
    assert evaluate_conditions([ConditionRule(field="temp", operator="neq", value=10)], ctx)
    assert evaluate_conditions([ConditionRule(field="msg", operator="contains", value="critical")], ctx)
    assert evaluate_conditions([ConditionRule(field="temp", operator="gt", value=20)], ctx)
    assert evaluate_conditions([ConditionRule(field="temp", operator="lt", value=30)], ctx)
    assert evaluate_conditions([ConditionRule(field="temp", operator="gte", value=25)], ctx)
    assert evaluate_conditions([ConditionRule(field="temp", operator="lte", value=25)], ctx)
    assert evaluate_conditions([ConditionRule(field="msg", operator="regex", value=r"disk\s+crit")], ctx)
    assert evaluate_conditions([ConditionRule(field="meta.host", operator="in", value=["nas-1", "nas-2"])], ctx)
    assert evaluate_conditions([ConditionRule(field="meta.host", operator="not_in", value=["dev"])], ctx)
    assert evaluate_conditions([ConditionRule(field="meta.host", operator="exists", value=True)], ctx)
    assert not evaluate_conditions([ConditionRule(field="missing.key", operator="exists", value=True)], ctx)
    assert evaluate_conditions(
        [
            ConditionRule(field="temp", operator="lt", value=10),
            ConditionRule(field="tags", operator="contains", value="prod", logic="or"),
        ],
        ctx,
    )
    assert evaluate_conditions(
        [
            ConditionRule(field="temp", operator="eq", value=25),
            ConditionRule(field="msg", operator="contains", value="healthy", logic="not"),
        ],
        ctx,
    )


def test_render_templates_safe_dot_lookup() -> None:
    ctx = {"payload": {"host": "web-01", "count": 3}}
    assert render_templates("Alert on {{payload.host}}", ctx) == "Alert on web-01"
    assert render_templates("{{payload.count}}", ctx) == 3
    assert render_templates("{{missing.path}}", ctx) == "{{missing.path}}"


@pytest.mark.asyncio
async def test_if_else_retry_and_except_execution() -> None:
    calls: list[str] = []

    async def handler(action: str, params: dict, _uid: str) -> dict:
        calls.append(f"{action}:{params.get('label', '')}")
        if action == "flaky" and calls.count("flaky:try") < 2:
            return {"ok": False, "error": "transient"}
        if action == "always_fail":
            return {"ok": False, "error": "hard_fail"}
        return {"ok": True, "result": "done"}

    steps = [
        {
            "id": "branch",
            "kind": "if_else",
            "if_condition": [{"field": "level", "operator": "eq", "value": "high"}],
            "then": [
                {
                    "id": "retry_step",
                    "kind": "action",
                    "action": "flaky",
                    "params": {"label": "try"},
                    "retry": {"max_attempts": 2, "delay_seconds": 0.0, "backoff": 1.0},
                }
            ],
            "else_": [{"id": "skip", "kind": "action", "action": "noop"}],
        },
        {
            "id": "recover",
            "kind": "action",
            "action": "always_fail",
            "except_": [{"id": "fallback", "kind": "action", "action": "notify", "params": {"label": "{{last_error}}"}}],
        },
    ]
    trace = await execute_v2_steps(steps, {"level": "high"}, "u1", action_handler=handler)
    assert any(t["step_id"] == "retry_step" and t["attempts"] == 2 and t["status"] == "completed" for t in trace)
    assert "notify:hard_fail" in calls


def test_cron_matches_five_field() -> None:
    ts = dt.datetime(2026, 12, 28, 7, 30, tzinfo=dt.UTC)  # Monday -> dow 1
    assert cron_matches("30 7 * * *", ts)
    assert cron_matches("*/15 7 * * 1", ts)
    assert not cron_matches("0 8 * * *", ts)
    assert not cron_matches("bad cron", ts)


@pytest.mark.asyncio
async def test_scheduler_cron_interval_event_depth_and_webhook(monkeypatch: pytest.MonkeyPatch) -> None:
    runs: list[dict] = []
    flows = [
        {"flow_id": "f_cron", "user_id": "u1", "enabled": True, "trigger": {"type": "cron", "cron": "30 7 * * *"}},
        {"flow_id": "f_int", "user_id": "u1", "enabled": True, "trigger": {"type": "interval", "interval_seconds": 5}},
        {"flow_id": "f_evt", "user_id": "u1", "enabled": True, "trigger": {"type": "event", "event_name": "cevlon.test"}},
        {
            "flow_id": "f_wh",
            "user_id": "u1",
            "enabled": True,
            "trigger": {"type": "webhook", "webhook_slug": "hook1", "webhook_secret_ref": "WORKFLOW_WEBHOOK_SECRET_TEST"},
        },
    ]

    async def fake_runner(flow: dict, _uid: str, ctx: dict) -> dict:
        runs.append({"fid": flow["flow_id"], "ctx": ctx})
        return {"ok": True}

    sched = WorkflowScheduler(loader=lambda: flows, runner=fake_runner)
    fired = await sched.tick(dt.datetime(2026, 12, 28, 7, 30, tzinfo=dt.UTC))
    assert set(fired) == {"f_cron", "f_int"}
    assert await sched.emit_event("cevlon.test", {"x": 1}) == ["f_evt"]
    assert await sched.emit_event("cevlon.test", {"x": 1}, _depth=3) == []

    from server.hermes_hub.workflows import scheduler as sched_mod

    monkeypatch.setattr(sched_mod, "_SCHEDULER", sched)
    monkeypatch.setenv("WORKFLOW_WEBHOOK_SECRET_TEST", "s3cr3t")
    body = json.dumps({"severity": "high"}).encode("utf-8")
    sig = hmac.new(b"s3cr3t", body, hashlib.sha256).hexdigest()
    req = make_mocked_request("POST", "/api/v1/automations/webhooks/hook1", headers={"X-Webhook-Signature": f"sha256={sig}"})
    req.match_info["slug"] = "hook1"
    req._read_bytes = body  # type: ignore[attr-defined]
    monkeypatch.setattr(req, "read", lambda: _async_val(body))
    monkeypatch.setattr(req, "json", lambda: _async_val({"severity": "high"}))
    resp = await api_trigger_workflow_webhook(req)
    assert resp.status == 200


async def _async_val(val):
    return val


def test_builtin_yaml_store_roundtrip() -> None:
    catalog = load_builtin_catalog()
    assert len(catalog) == 5
    for entry in catalog:
        raw = load_builtin_yaml(entry["id"])
        assert raw is not None
        flow = yaml_to_flow(raw, "user-1")
        assert flow["flow_id"] == entry["id"]
        exported = flow_to_yaml(flow)
        reimported = yaml_to_flow(exported, "user-1")
        assert reimported["name"] == flow["name"]
