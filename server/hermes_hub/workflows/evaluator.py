# SPDX-License-Identifier: GPL-3.0-only
"""Condition evaluator and recursive Workflow Engine v2 step runner."""

from __future__ import annotations

import asyncio
import logging
import re
from collections.abc import Awaitable, Callable
from typing import Any

from .models import ConditionRule, WorkflowStep, lookup_context_path, render_templates
from .sandboxes import run_js_sandbox, run_powershell_relay, run_python_ast_sandbox

log = logging.getLogger("hub.workflows.evaluator")

MAX_REGEX_LEN = 200
MAX_REGEX_INPUT = 4096
MAX_STEP_DEPTH = 6
_REDOS_RE = re.compile(r"\([^()]*[+*][^()]*\)[+*?{]")

ActionHandler = Callable[[str, dict[str, Any], str], Awaitable[dict[str, Any]]]


def _to_float(val: Any) -> float | None:
    if isinstance(val, bool) or val is None:
        return None
    try:
        return float(val)
    except (TypeError, ValueError):
        return None


def _eval_single(rule: ConditionRule, ctx: dict[str, Any]) -> bool:
    found, actual = lookup_context_path(ctx, rule.field)
    op = rule.operator
    target = render_templates(rule.value, ctx)
    if op == "exists":
        return found if target is not False else not found
    if not found:
        return op == "neq"
    if op == "eq":
        return actual == target
    if op == "neq":
        return actual != target
    if op == "contains":
        if isinstance(actual, (list, tuple, set, dict)):
            return target in actual
        return str(target) in str(actual)
    if op in ("gt", "lt", "gte", "lte"):
        a_num, b_num = _to_float(actual), _to_float(target)
        if a_num is None or b_num is None:
            return False
        if op == "gt":
            return a_num > b_num
        if op == "lt":
            return a_num < b_num
        if op == "gte":
            return a_num >= b_num
        return a_num <= b_num
    if op == "regex":
        pat = str(target)
        if len(pat) > MAX_REGEX_LEN:
            log.warning("Regex condition rejected (length %d > %d)", len(pat), MAX_REGEX_LEN)
            return False
        if _REDOS_RE.search(pat):
            log.warning("Regex condition rejected (potential ReDoS nested quantifier)")
            return False
        try:
            return re.search(pat, str(actual)[:MAX_REGEX_INPUT]) is not None
        except re.error:
            return False
    if op == "in":
        return isinstance(target, (list, tuple, set, str)) and actual in target
    if op == "not_in":
        return isinstance(target, (list, tuple, set, str)) and actual not in target
    return False


def evaluate_conditions(rules: list[ConditionRule | dict[str, Any]], ctx: dict[str, Any]) -> bool:
    """Evaluate a list of ConditionRule items honoring and/or/not logic."""
    if not rules:
        return True
    parsed = [r if isinstance(r, ConditionRule) else ConditionRule.model_validate(r) for r in rules]
    result = _eval_single(parsed[0], ctx)
    if parsed[0].logic == "not":
        result = not result
    for rule in parsed[1:]:
        val = _eval_single(rule, ctx)
        if rule.logic == "or":
            result = result or val
        elif rule.logic == "not":
            result = result and (not val)
        else:
            result = result and val
    return result


async def _run_leaf_step(
    step: WorkflowStep,
    ctx: dict[str, Any],
    uid: str,
    action_handler: ActionHandler | None,
) -> dict[str, Any]:
    params = render_templates(step.params, ctx)
    if step.kind == "delay":
        sec = min(float(params.get("seconds") or 0.1), 5.0)
        await asyncio.sleep(max(0.0, sec))
        return {"ok": True, "delayed_seconds": sec}
    if step.kind == "script_js":
        code = str(step.code or params.get("code") or "")
        return await run_js_sandbox(code, ctx, timeout_s=float(params.get("timeout_s") or 5.0))
    if step.kind == "script_python":
        code = str(step.code or params.get("code") or "")
        return await run_python_ast_sandbox(code, ctx, timeout_s=float(params.get("timeout_s") or 5.0))
    if step.kind == "script_powershell":
        script = str(step.code or params.get("script") or params.get("code") or "")
        return await run_powershell_relay(
            script,
            ctx,
            agent_id=str(params.get("agent_id") or "") or None,
            timeout_s=float(params.get("timeout_s") or 25.0),
        )
    if step.kind == "connector":
        from server.hermes_hub.connectors.registry import invoke_connector_action

        slug = str(step.connector or params.get("connector") or params.get("slug") or "")
        action = str(step.action or params.get("action") or "send")
        return await invoke_connector_action(slug, action, params, uid=uid)
    if step.kind == "action":
        if action_handler is None:
            return {"ok": False, "error": "no action_handler configured", "action": step.action, "params": params}
        return await action_handler(step.action, params, uid)
    return {"ok": True, "action": step.action, "params": params}


async def execute_v2_steps(
    steps: list[WorkflowStep | dict[str, Any]],
    ctx: dict[str, Any],
    uid: str,
    *,
    action_handler: ActionHandler | None = None,
    _depth: int = 0,
) -> list[dict[str, Any]]:
    """Execute Workflow Engine v2 steps with if/then/else, retry/backoff, and except_."""
    if _depth > MAX_STEP_DEPTH:
        return [{"step_id": "depth_guard", "status": "failed", "error": "max nesting depth exceeded"}]
    ctx.setdefault("steps", {})
    trace: list[dict[str, Any]] = []
    for raw in steps:
        step = raw if isinstance(raw, WorkflowStep) else WorkflowStep.model_validate(raw)
        if step.kind in ("condition", "if_else"):
            matched = evaluate_conditions(step.if_condition, ctx)
            trace.append({"step_id": step.id, "kind": step.kind, "branch": "then" if matched else "else"})
            branch = step.then if matched else step.else_
            if branch:
                sub = await execute_v2_steps(branch, ctx, uid, action_handler=action_handler, _depth=_depth + 1)
                trace.extend(sub)
            continue

        if step.if_condition and not evaluate_conditions(step.if_condition, ctx):
            trace.append({"step_id": step.id, "kind": step.kind, "status": "skipped"})
            continue

        attempts = 0
        delay = step.retry.delay_seconds
        last_res: dict[str, Any] = {"ok": False, "error": "not executed"}
        while attempts < step.retry.max_attempts:
            attempts += 1
            try:
                last_res = await _run_leaf_step(step, ctx, uid, action_handler)
                if last_res.get("ok", True):
                    break
            except Exception as exc:
                last_res = {"ok": False, "error": str(exc)}
            if attempts < step.retry.max_attempts:
                await asyncio.sleep(min(delay, 5.0))
                delay *= step.retry.backoff

        ok = bool(last_res.get("ok", True))
        ctx["steps"][step.id] = last_res
        if step.assign_to:
            ctx[step.assign_to] = last_res.get("result", last_res)
        trace.append(
            {
                "step_id": step.id,
                "label": step.label or step.action or step.kind,
                "kind": step.kind,
                "attempts": attempts,
                "status": "completed" if ok else "failed",
                "output": last_res,
            }
        )
        if not ok:
            if step.except_:
                ctx["last_error"] = last_res.get("error", "step failed")
                sub = await execute_v2_steps(step.except_, ctx, uid, action_handler=action_handler, _depth=_depth + 1)
                trace.extend(sub)
            elif not step.continue_on_error:
                break
    return trace
