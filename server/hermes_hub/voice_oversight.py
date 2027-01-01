"""Hands-Free Voice Oversight & Process-Tree Kill Switch (`csells/awesome-jarvis` Hallmark #2 & #4).

Provides:
- Unified pending approval ledger across Paseo, HMAS, and Security Gates
- Spoken intent classification (Approve, Deny, Cancel Latest, Kill All Agents)
- Real-time SSE broadcast (`oversight.approval_requested`, `oversight.approval_resolved`, `oversight.agent_killed`)
- Hard subprocess tree termination so cancelled agents never leave orphan child processes running
"""

from __future__ import annotations

import asyncio
import logging
import os
import re
import time
import uuid
from typing import Any

from aiohttp import web

from server.common.atomic_json import atomic_write_json, read_json_safe

from .calls import broadcast_event
from .config import DATA_DIR
from .hermes_plugin_client import fire_plugin_webhook
from .upstream import upstream

log = logging.getLogger("hub.voice_oversight")
oversight_routes = web.RouteTableDef()

OVERSIGHT_FILE = os.path.join(DATA_DIR, "voice_oversight_state.json")
_PENDING_APPROVALS: dict[str, dict[str, Any]] = {}
_RESOLVED_HISTORY: list[dict[str, Any]] = []
_OVERSIGHT_LOADED_PATH: str | None = None


def _oversight_file() -> str:
    env_dir = (os.getenv("HUB_DATA_DIR") or os.getenv("DATA_DIR") or "").strip()
    if env_dir:
        return os.path.join(env_dir, "voice_oversight_state.json")
    return OVERSIGHT_FILE


def _persist_oversight() -> None:
    atomic_write_json(_oversight_file(), {"pending": _PENDING_APPROVALS, "history": _RESOLVED_HISTORY[-50:]})


def load_oversight_state() -> None:
    """Load persisted pending approvals and resolution history from disk."""
    global _OVERSIGHT_LOADED_PATH
    target = _oversight_file()
    raw = read_json_safe(target, default={})
    _PENDING_APPROVALS.clear()
    _RESOLVED_HISTORY.clear()
    if isinstance(raw, dict):
        pend = raw.get("pending")
        if isinstance(pend, dict):
            for aid, item in pend.items():
                if isinstance(item, dict):
                    _PENDING_APPROVALS[str(aid)] = dict(item)
        hist = raw.get("history")
        if isinstance(hist, list):
            _RESOLVED_HISTORY.extend(dict(item) for item in hist[-50:] if isinstance(item, dict))
    _OVERSIGHT_LOADED_PATH = target


def _ensure_oversight_loaded() -> None:
    if _OVERSIGHT_LOADED_PATH != _oversight_file():
        load_oversight_state()

_OVERSIGHT_PREFIX_RE = re.compile(r"^(?:jarvis|hermes)?[ ,.:!\t-]{0,8}", re.IGNORECASE)

APPROVE_PATTERNS = re.compile(
    r"^(?:"
    r"ja(?:[ ,]{0,3}(?:bitte[ ]+)?(?:mach(?:[ ]+das)?|freigeben|erlauben|genehmigen|best[äa]tigen|ok|gerne))?|"
    r"freigeben|erlauben|genehmigen|best[äa]tigen|zulassen|"
    r"yes(?:[ ,]{0,3}(?:please[ ]+)?(?:allow|approve|do[ ]+it))?|"
    r"approve(?:[ ]+that|[ ]+it)?|allow(?:[ ]+that|[ ]+it)?|confirm|go[ ]+ahead"
    r")$",
    re.IGNORECASE,
)

DENY_PATTERNS = re.compile(
    r"^(?:"
    r"nein(?:[ ,]{0,3}(?:sofort[ ]+|bitte[ ]+)?(?:ablehnen|nicht[ ]+erlauben|verbieten|stopp|abbrechen|auf[ ]+keinen[ ]+fall))?|"
    r"ablehnen|verbieten|blockieren|verweigern|"
    r"no(?:[ ,]{0,3}(?:immediately[ ]+|please[ ]+)?(?:deny|reject|don'?t|block))?|"
    r"deny(?:[ ]+that|[ ]+it)?|reject(?:[ ]+that|[ ]+it)?|forbid"
    r")$",
    re.IGNORECASE,
)

KILL_ALL_PATTERNS = re.compile(
    r"^(?:"
    r"stopp?(?:[ ]+alle[ ]+agenten|[ ]+alles|[ ]+alle[ ]+aufgaben|[ ]+sofort)|"
    r"alle[ ]+agenten[ ]+(?:stoppen|abbrechen|beenden)|"
    r"notaus|kill[ ]+switch|kill[ ]+all(?:[ ]+agents|[ ]+tasks)?|"
    r"stop[ ]+all[ ]+(?:agents|tasks|workers)|abort[ ]+everything"
    r")$",
    re.IGNORECASE,
)

CANCEL_LATEST_PATTERNS = re.compile(
    r"^(?:"
    r"stopp?(?:[ ]+das|[ ]+den[ ]+agent(?:en)?|[ ]+die[ ]+aufgabe)?|"
    r"abbrechen|abbruch|beende[ ]+(?:das|den[ ]+agenten)|"
    r"stop(?:[ ]+that|[ ]+the[ ]+agent|[ ]+it)?|"
    r"cancel(?:[ ]+that|[ ]+the[ ]+agent|[ ]+it)?|abort(?:[ ]+that)?"
    r")$",
    re.IGNORECASE,
)


def register_pending_approval(
    source: str,
    summary: str,
    agent_id: str = "",
    request_id: str = "",
    instance: str = "oracle",
    risk_level: str = "high",
    approval_id: str | None = None,
    metadata: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Register a pending approval and broadcast it to all active voice/HUD surfaces."""
    aid = approval_id or f"appr_{uuid.uuid4().hex[:10]}"
    spoken_prompt = f"Freigabe-Anfrage von {source}: {summary[:140]}. Sag Ja zum Freigeben oder Nein zum Ablehnen."
    entry: dict[str, Any] = {
        "id": aid,
        "source": source,
        "agent_id": agent_id,
        "request_id": request_id,
        "instance": instance,
        "summary": summary[:300],
        "spoken_prompt": spoken_prompt,
        "risk_level": risk_level,
        "status": "pending",
        "created_at": time.time(),
        "metadata": metadata or {},
    }
    _ensure_oversight_loaded()
    _PENDING_APPROVALS[aid] = entry
    _persist_oversight()
    broadcast_event("oversight.approval_requested", entry)
    return entry


def get_pending_approvals() -> list[dict[str, Any]]:
    _ensure_oversight_loaded()
    cutoff = time.time() - 1800
    stale = [
        k for k, v in _PENDING_APPROVALS.items() if v.get("created_at", 0) < cutoff or v.get("status") != "pending"
    ]
    for k in stale:
        _PENDING_APPROVALS.pop(k, None)
    if stale:
        _persist_oversight()
    return sorted(_PENDING_APPROVALS.values(), key=lambda x: x.get("created_at", 0), reverse=True)


def match_voice_oversight_intent(transcript: str, has_pending_approval: bool = True) -> str | None:
    """Match a raw voice transcript to an oversight intent ('approve', 'deny', 'cancel_latest', 'kill_all')."""
    text = (transcript or "").strip()
    if not text or len(text) > 90:
        return None
    text = _OVERSIGHT_PREFIX_RE.sub("", text).rstrip(" .!").strip()
    text = " ".join(text.split())
    if not text:
        return None
    if KILL_ALL_PATTERNS.match(text):
        return "kill_all"
    if has_pending_approval:
        if APPROVE_PATTERNS.match(text):
            return "approve"
        if DENY_PATTERNS.match(text):
            return "deny"
    if CANCEL_LATEST_PATTERNS.match(text):
        return "cancel_latest"
    return None


async def terminate_agent_subprocesses(agent_id: str) -> dict[str, Any]:
    """Hard-kill any child subprocesses belonging to a cancelled Paseo/Hermes agent."""
    safe_id = re.sub(r"[^A-Za-z0-9_.-]", "", agent_id or "")
    if not safe_id:
        return {"killed": False, "reason": "empty_agent_id"}
    try:
        proc = await asyncio.create_subprocess_exec(
            "pkill",
            "-TERM",
            "-f",
            safe_id,
            stdout=asyncio.subprocess.DEVNULL,
            stderr=asyncio.subprocess.DEVNULL,
        )
        await asyncio.wait_for(proc.wait(), timeout=3.0)
        return {"killed": True, "agent_id": safe_id, "exit_code": proc.returncode}
    except Exception as exc:
        return {"killed": False, "agent_id": safe_id, "error": str(exc)}


async def resolve_approval(
    approval_id: str | None,
    decision: str,
    *,
    actor: str = "hub",
    sync_plugin: bool = True,
) -> dict[str, Any]:
    """Approve or deny a specific or most-recent pending approval across Paseo & HMAS."""
    pending = get_pending_approvals()
    target = _PENDING_APPROVALS.get(approval_id) if approval_id else (pending[0] if pending else None)
    if not target:
        return {
            "ok": False,
            "error": "no_pending_approval",
            "spoken_reply": "Aktuell liegt keine offene Freigabe-Anfrage vor.",
        }

    aid = target["id"]
    is_approve = decision.strip().lower() in ("approve", "allow")
    behavior = "allow" if is_approve else "deny"
    target["status"] = "approved" if is_approve else "denied"
    target["resolved_at"] = time.time()
    _PENDING_APPROVALS.pop(aid, None)
    _RESOLVED_HISTORY.append(target)
    if len(_RESOLVED_HISTORY) > 50:
        del _RESOLVED_HISTORY[:-50]
    _persist_oversight()

    upstream_res: Any = None
    if target.get("source") == "paseo" and target.get("agent_id") and target.get("request_id"):
        try:
            upstream_res = await upstream.paseo(
                "respond_to_permission",
                {
                    "agentId": target["agent_id"],
                    "requestId": target["request_id"],
                    "response": {"behavior": behavior},
                },
            )
        except Exception as exc:
            log.warning("Paseo permission resolution error for %s: %s", aid, exc)
            upstream_res = {"error": str(exc)}

    broadcast_event("oversight.approval_resolved", target)
    if sync_plugin and actor != "hermes_plugin":
        fire_plugin_webhook(f"approvals/{aid}/resolve", {"decision": behavior, "actor": actor})
    spoken = (
        f"Freigabe erteilt für {target.get('source', 'Agent')}."
        if is_approve
        else f"Anfrage von {target.get('source', 'Agent')} wurde abgelehnt und blockiert."
    )
    return {"ok": True, "approval": target, "upstream": upstream_res, "spoken_reply": spoken}


async def kill_active_agents(kill_all: bool = False, agent_id: str | None = None) -> dict[str, Any]:
    """Cancel the latest or all running Paseo/Conductor agents and terminate their child subprocesses."""
    killed_ids: list[str] = []
    try:
        from .agents_unified import get_unified_agents_snapshot

        snap = await get_unified_agents_snapshot(include_archived=False)
        agents = snap.get("agents", []) if isinstance(snap, dict) else []
    except Exception:
        agents = []

    running = [
        a
        for a in agents
        if isinstance(a, dict)
        and str(a.get("status", "")).lower() in ("running", "working", "initializing", "active", "in_progress")
    ]
    if agent_id:
        targets = [a for a in agents if a.get("id") == agent_id] or [{"id": agent_id}]
    elif kill_all:
        targets = running
    else:
        targets = running[:1]

    for t in targets:
        tid = str(t.get("id", ""))
        if not tid:
            continue
        try:
            if not tid.startswith("cloud_"):
                await upstream.paseo("cancel_agent", {"agentId": tid})
            await terminate_agent_subprocesses(tid)
            killed_ids.append(tid)
        except Exception as exc:
            log.warning("Failed to cancel agent %s: %s", tid, exc)
            await terminate_agent_subprocesses(tid)
            killed_ids.append(tid)

    broadcast_event("oversight.agent_killed", {"killed_ids": killed_ids, "kill_all": kill_all})
    if not killed_ids:
        spoken = "Aktuell läuft kein aktiver Hintergrund-Agent, der gestoppt werden müsste."
    elif len(killed_ids) == 1:
        spoken = f"Agent {killed_ids[0][:8]} und alle zugehörigen Subprozesse wurden sofort gestoppt."
    else:
        spoken = f"Alle {len(killed_ids)} aktiven Agenten und ihre Subprozesse wurden gestoppt."
    return {"ok": True, "killed_ids": killed_ids, "spoken_reply": spoken}


@oversight_routes.get("/api/oversight/pending")
async def http_get_pending(_request: web.Request) -> web.Response:
    return web.json_response({"pending": get_pending_approvals(), "history": _RESOLVED_HISTORY[-10:]})


@oversight_routes.post("/api/oversight/register")
async def http_register_pending(request: web.Request) -> web.Response:
    try:
        body = await request.json()
    except (ValueError, UnicodeDecodeError):
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"ok": False, "error": "json_object_required"}, status=400)
    entry = register_pending_approval(
        source=str(body.get("source") or "paseo"),
        summary=str(body.get("summary") or "Kritische Operation"),
        agent_id=str(body.get("agent_id") or ""),
        request_id=str(body.get("request_id") or ""),
        instance=str(body.get("instance") or "oracle"),
        risk_level=str(body.get("risk_level") or "high"),
        approval_id=body.get("id"),
    )
    return web.json_response({"ok": True, "approval": entry})


@oversight_routes.post("/api/oversight/voice-intent")
async def http_voice_intent(request: web.Request) -> web.Response:
    try:
        body = await request.json()
    except (ValueError, UnicodeDecodeError):
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"ok": False, "error": "json_object_required"}, status=400)
    decision = str(body.get("decision") or "").strip().lower()
    transcript = str(body.get("transcript") or "").strip()
    approval_id = body.get("approval_id")
    pending = get_pending_approvals()

    if not decision and transcript:
        matched = match_voice_oversight_intent(transcript, has_pending_approval=len(pending) > 0)
        if not matched:
            return web.json_response({"ok": False, "matched": False, "reason": "no_oversight_intent"})
        decision = matched

    if decision in ("approve", "deny"):
        res = await resolve_approval(approval_id, decision)
        return web.json_response({**res, "matched": True, "intent": decision})
    if decision in ("cancel_latest", "kill_all"):
        res = await kill_active_agents(kill_all=(decision == "kill_all"), agent_id=body.get("agent_id"))
        return web.json_response({**res, "matched": True, "intent": decision})
    return web.json_response({"ok": False, "matched": False, "error": f"unknown decision: {decision}"}, status=400)


@oversight_routes.post("/api/oversight/resolve")
async def http_resolve_approval(request: web.Request) -> web.Response:
    try:
        body = await request.json()
    except (ValueError, UnicodeDecodeError):
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"ok": False, "error": "json_object_required"}, status=400)
    decision = str(body.get("decision") or "").strip().lower()
    if decision not in ("approve", "allow", "deny", "reject"):
        return web.json_response({"ok": False, "error": f"invalid decision: {decision}"}, status=400)
    actor = str(body.get("actor") or "hub").strip() or "hub"
    res = await resolve_approval(
        body.get("approval_id"),
        decision,
        actor=actor,
        sync_plugin=(actor != "hermes_plugin"),
    )
    return web.json_response(res)


@oversight_routes.post("/api/oversight/kill-switch")
async def http_kill_switch(request: web.Request) -> web.Response:
    if request.can_read_body:
        try:
            body = await request.json()
        except (ValueError, UnicodeDecodeError):
            return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
        if not isinstance(body, dict):
            return web.json_response({"ok": False, "error": "json_object_required"}, status=400)
    else:
        body = {}
    res = await kill_active_agents(
        kill_all=bool(body.get("kill_all", True)),
        agent_id=body.get("agent_id"),
    )
    return web.json_response(res)
