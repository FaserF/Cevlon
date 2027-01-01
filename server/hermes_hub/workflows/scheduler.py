# SPDX-License-Identifier: GPL-3.0-only
"""Workflow Engine v2 trigger scheduler: 5-field cron, interval, cevlon.* events, and webhooks."""

from __future__ import annotations

import asyncio
import contextlib
import datetime as dt
import hashlib
import hmac
import logging
import os
import time
from collections.abc import Awaitable, Callable
from typing import Any

from aiohttp import web

log = logging.getLogger("hub.workflows.scheduler")
workflow_scheduler_routes = web.RouteTableDef()

MAX_EVENT_DEPTH = 3


def _field_matches(expr: str, value: int, min_v: int, max_v: int) -> bool:
    for part in expr.split(","):
        part = part.strip()
        if not part:
            continue
        step = 1
        if "/" in part:
            part, step_s = part.split("/", 1)
            if not step_s.isdigit() or int(step_s) <= 0:
                return False
            step = int(step_s)
        if part == "*":
            if (value - min_v) % step == 0:
                return True
        elif "-" in part:
            lo_s, hi_s = part.split("-", 1)
            if not (lo_s.isdigit() and hi_s.isdigit()):
                return False
            lo, hi = int(lo_s), int(hi_s)
            if min_v <= lo <= value <= hi <= max_v and (value - lo) % step == 0:
                return True
        elif part.isdigit() and int(part) == value:
            return True
    return False


def cron_matches(expr: str, now: dt.datetime | None = None) -> bool:
    """Match a standard 5-field cron expression (minute hour dom month dow)."""
    parts = (expr or "").strip().split()
    if len(parts) != 5:
        return False
    ts = now or dt.datetime.now(dt.UTC)
    dow = (ts.weekday() + 1) % 7  # 0 = Sunday
    checks = [
        (parts[0], ts.minute, 0, 59),
        (parts[1], ts.hour, 0, 23),
        (parts[2], ts.day, 1, 31),
        (parts[3], ts.month, 1, 12),
        (parts[4], dow, 0, 6),
    ]
    return all(_field_matches(f, v, lo, hi) for f, v, lo, hi in checks)


FlowLoader = Callable[[], list[dict[str, Any]]]
FlowRunner = Callable[[dict[str, Any], str, dict[str, Any]], Awaitable[dict[str, Any]]]


class WorkflowScheduler:
    """Coordinates cron/interval ticks, internal events, and webhook triggers."""

    def __init__(self, *, loader: FlowLoader | None = None, runner: FlowRunner | None = None) -> None:
        self._loader = loader
        self._runner = runner
        self._task: asyncio.Task[None] | None = None
        self._last_interval_run: dict[str, float] = {}
        self._last_cron_minute: str = ""
        self._stopped = False

    def configure(self, loader: FlowLoader, runner: FlowRunner) -> None:
        self._loader = loader
        self._runner = runner

    def _get_flows(self) -> list[dict[str, Any]]:
        if self._loader is not None:
            return self._loader()
        from server.hermes_hub.automation_engine import _load_flows

        return list(_load_flows().values())

    async def _run_flow(self, flow: dict[str, Any], ctx: dict[str, Any]) -> dict[str, Any]:
        uid = str(flow.get("user_id") or "default")
        if self._runner is not None:
            return await self._runner(flow, uid, ctx)
        from server.hermes_hub.automation_engine import execute_flow_on_hub

        return await execute_flow_on_hub(flow, uid, trigger_context=ctx)

    async def tick(self, now: dt.datetime | None = None) -> list[str]:
        """Evaluate cron and interval triggers once and return triggered flow IDs."""
        cur = now or dt.datetime.now(dt.UTC)
        minute_key = cur.strftime("%Y-%m-%d %H:%M")
        check_cron = minute_key != self._last_cron_minute
        if check_cron:
            self._last_cron_minute = minute_key
        now_ts = time.time()
        fired: list[str] = []
        for flow in self._get_flows():
            if not flow.get("enabled", True):
                continue
            trig = flow.get("trigger") if isinstance(flow.get("trigger"), dict) else {}
            ttype = str(trig.get("type") or "").lower()
            fid = str(flow.get("flow_id") or "")
            if ttype == "cron" and check_cron and cron_matches(str(trig.get("cron") or ""), cur):
                try:
                    await self._run_flow(flow, {"trigger": "cron", "cron": trig.get("cron")})
                    fired.append(fid)
                except Exception:
                    log.exception("Workflow cron flow '%s' failed during tick", fid)
            elif ttype == "interval":
                sec = max(5, int(trig.get("interval_seconds") or 60))
                if now_ts - self._last_interval_run.get(fid, 0.0) >= sec:
                    self._last_interval_run[fid] = now_ts
                    try:
                        await self._run_flow(flow, {"trigger": "interval", "interval_seconds": sec})
                        fired.append(fid)
                    except Exception:
                        log.exception("Workflow interval flow '%s' failed during tick", fid)
        return fired

    async def emit_event(
        self,
        event_name: str,
        payload: dict[str, Any] | None = None,
        *,
        _depth: int = 0,
    ) -> list[str]:
        """Trigger enabled workflows listening for event_name with recursion guard."""
        if _depth >= MAX_EVENT_DEPTH:
            log.warning("Workflow event loop guard halted '%s' at depth %d", event_name, _depth)
            return []
        fired: list[str] = []
        for flow in self._get_flows():
            if not flow.get("enabled", True):
                continue
            trig = flow.get("trigger") if isinstance(flow.get("trigger"), dict) else {}
            if str(trig.get("type") or "").lower() == "event" and str(trig.get("event_name") or "") == event_name:
                fid = str(flow.get("flow_id") or "")
                try:
                    await self._run_flow(
                        flow,
                        {"trigger": "event", "event": event_name, "payload": payload or {}, "depth": _depth + 1},
                    )
                    fired.append(fid)
                except Exception:
                    log.exception("Workflow event flow '%s' failed for event '%s'", fid, event_name)
        return fired

    async def _loop(self) -> None:
        while not self._stopped:
            try:
                await self.tick()
            except Exception as exc:
                log.debug("Workflow scheduler tick error: %s", exc)
            await asyncio.sleep(15)

    def start(self) -> None:
        if self._task is not None and not self._task.done():
            return
        self._stopped = False
        self._task = asyncio.create_task(self._loop(), name="workflow-v2-scheduler")

    async def stop(self) -> None:
        self._stopped = True
        if self._task is not None:
            self._task.cancel()
            with contextlib.suppress(asyncio.CancelledError):
                await self._task
            self._task = None


_SCHEDULER = WorkflowScheduler()


def get_workflow_scheduler() -> WorkflowScheduler:
    return _SCHEDULER


_ALLOWED_SECRET_REF_PREFIXES = ("WORKFLOW_SECRET_", "WORKFLOW_WEBHOOK_SECRET_")


def _is_allowed_secret_ref(secret_ref: str) -> bool:
    if not secret_ref or secret_ref == "WORKFLOW_WEBHOOK_SECRET":
        return True
    return secret_ref.startswith(_ALLOWED_SECRET_REF_PREFIXES)


def _verify_webhook_secret(request: web.Request, raw_body: bytes, secret_ref: str) -> bool:
    if not _is_allowed_secret_ref(secret_ref):
        return False
    secret = os.getenv(secret_ref, "").strip() if secret_ref else os.getenv("WORKFLOW_WEBHOOK_SECRET", "").strip()
    if not secret:
        return False
    auth_hdr = request.headers.get("Authorization", "")
    if auth_hdr.startswith("Bearer ") and hmac.compare_digest(
        auth_hdr[7:].strip().encode("utf-8"), secret.encode("utf-8")
    ):
        return True
    sig = request.headers.get("X-Webhook-Signature", "").strip().removeprefix("sha256=")
    if sig:
        expected = hmac.new(secret.encode("utf-8"), raw_body, hashlib.sha256).hexdigest()
        return hmac.compare_digest(sig.encode("utf-8"), expected.encode("utf-8"))
    return False


@workflow_scheduler_routes.post("/api/v1/automations/webhooks/{slug}")
async def api_trigger_workflow_webhook(request: web.Request) -> web.Response:
    slug = request.match_info["slug"].strip()
    if not slug:
        return web.json_response({"ok": False, "error": "webhook workflow not found"}, status=404)
    raw_body = await request.read()
    matching = [
        f
        for f in _SCHEDULER._get_flows()
        if f.get("enabled", True)
        and isinstance(f.get("trigger"), dict)
        and str(f["trigger"].get("type") or "").lower() == "webhook"
        and str(f["trigger"].get("webhook_slug") or "") == slug
    ]
    if not matching:
        return web.json_response({"ok": False, "error": "webhook workflow not found"}, status=404)
    authorized = [
        f
        for f in matching
        if _verify_webhook_secret(request, raw_body, str(f["trigger"].get("webhook_secret_ref") or "").strip())
    ]
    if not authorized:
        return web.json_response({"ok": False, "error": "invalid webhook auth"}, status=401)
    try:
        payload = await request.json() if raw_body else {}
    except (ValueError, TypeError):
        payload = {}
    runs = []
    for flow in authorized:
        try:
            runs.append(await _SCHEDULER._run_flow(flow, {"trigger": "webhook", "slug": slug, "payload": payload}))
        except Exception as exc:
            log.warning("Webhook flow %s failed: %s", flow.get("flow_id"), exc)
            runs.append({"ok": False, "flow_id": flow.get("flow_id"), "error": type(exc).__name__})
    return web.json_response({"ok": True, "triggered": len(runs), "runs": runs})
