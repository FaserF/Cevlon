# SPDX-License-Identifier: GPL-3.0-only
"""Pydantic models and safe {{var.path}} template renderer for Workflow Engine v2."""

from __future__ import annotations

import re
from typing import Any, Literal

from pydantic import BaseModel, Field

TRIGGER_TYPES = ("manual", "cron", "interval", "webhook", "event")
CONDITION_OPERATORS = (
    "eq",
    "neq",
    "contains",
    "gt",
    "lt",
    "gte",
    "lte",
    "regex",
    "in",
    "not_in",
    "exists",
)
STEP_KINDS = (
    "action",
    "condition",
    "if_else",
    "script_js",
    "script_python",
    "script_powershell",
    "delay",
    "connector",
)

_TEMPLATE_RE = re.compile(r"\{\{\s*([a-zA-Z0-9_.\-]+)\s*\}\}")


class WorkflowTrigger(BaseModel):
    type: Literal["manual", "cron", "interval", "webhook", "event"] = "manual"
    cron: str | None = None
    interval_seconds: int | None = Field(default=None, ge=5, le=86400)
    event_name: str | None = None
    webhook_slug: str | None = None
    webhook_secret_ref: str | None = None


class ConditionRule(BaseModel):
    field: str
    operator: Literal["eq", "neq", "contains", "gt", "lt", "gte", "lte", "regex", "in", "not_in", "exists"] = "eq"
    value: Any = None
    logic: Literal["and", "or", "not"] = "and"


class RetryPolicy(BaseModel):
    max_attempts: int = Field(default=1, ge=1, le=5)
    delay_seconds: float = Field(default=0.25, ge=0.0, le=30.0)
    backoff: float = Field(default=2.0, ge=1.0, le=5.0)


class WorkflowStep(BaseModel):
    id: str = "step"
    kind: Literal[
        "action",
        "condition",
        "if_else",
        "script_js",
        "script_python",
        "script_powershell",
        "delay",
        "connector",
    ] = "action"
    label: str = ""
    action: str = ""
    params: dict[str, Any] = Field(default_factory=dict)
    code: str = ""
    connector: str = ""
    if_condition: list[ConditionRule] = Field(default_factory=list)
    then: list[WorkflowStep] = Field(default_factory=list)
    else_: list[WorkflowStep] = Field(default_factory=list)
    except_: list[WorkflowStep] = Field(default_factory=list)
    retry: RetryPolicy = Field(default_factory=RetryPolicy)
    continue_on_error: bool = False
    assign_to: str | None = None


def lookup_context_path(ctx: dict[str, Any], path: str) -> tuple[bool, Any]:
    """Resolve dot-separated paths safely against workflow context dicts/lists."""
    cur: Any = ctx
    for part in path.split("."):
        if isinstance(cur, dict) and part in cur:
            cur = cur[part]
        elif isinstance(cur, list) and part.isdigit() and 0 <= int(part) < len(cur):
            cur = cur[int(part)]
        else:
            return False, None
    return True, cur


def render_templates(obj: Any, ctx: dict[str, Any]) -> Any:
    """Recursively substitute {{path.to.var}} placeholders without eval."""
    if isinstance(obj, str):
        full = _TEMPLATE_RE.fullmatch(obj.strip())
        if full:
            found, val = lookup_context_path(ctx, full.group(1))
            return val if found else obj

        def _repl(match: re.Match[str]) -> str:
            found, val = lookup_context_path(ctx, match.group(1))
            return str(val) if found else match.group(0)

        return _TEMPLATE_RE.sub(_repl, obj)
    if isinstance(obj, list):
        return [render_templates(item, ctx) for item in obj]
    if isinstance(obj, dict):
        return {k: render_templates(v, ctx) for k, v in obj.items()}
    return obj


WorkflowStep.model_rebuild()
