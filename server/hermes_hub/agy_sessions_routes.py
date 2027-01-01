# SPDX-License-Identifier: GPL-3.0-only
"""Unified ``/api/agents`` roster and ``/api/agy/sessions/*`` triage action routes."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import re
import time
from pathlib import Path
from typing import Any

import aiohttp
from aiohttp import web

from server.common.atomic_json import atomic_write_json

from .agents_unified import get_unified_agents_snapshot
from .agy_routes import build_agy_overview

log = logging.getLogger("hub.agy_sessions")
agy_sessions_routes = web.RouteTableDef()

_SAFE_SESSION_ID = re.compile(r"^[A-Za-z0-9_.:-]{1,128}$")
_VALID_SESSION_ACTIONS: frozenset[str] = frozenset(
    {"pin", "unpin", "archive", "unarchive", "mute", "unmute", "cancel", "handoff"}
)
_DATA_DIR = os.environ.get("HUB_DATA_DIR") or os.environ.get("DATA_DIR") or "/data"


def _session_state_file() -> Path:
    return Path(os.environ.get("AGY_SESSION_STATE_FILE", os.path.join(_DATA_DIR, "agy_sessions_state.json")))


def _load_session_state() -> dict[str, dict[str, Any]]:
    path = _session_state_file()
    if not path.is_file():
        return {}
    try:
        raw = json.loads(path.read_text(encoding="utf-8"))
        return raw if isinstance(raw, dict) else {}
    except (OSError, ValueError) as exc:
        log.warning("Failed reading AGY session state: %s", exc)
        return {}


def _save_session_state(state: dict[str, dict[str, Any]]) -> None:
    atomic_write_json(_session_state_file(), state, prefix=".agy-sess-")


def _apply_overrides(session: dict[str, Any], override: dict[str, Any] | None) -> dict[str, Any]:
    merged = dict(session)
    if not override:
        return merged
    for flag in ("pinned", "archived", "muted"):
        if flag in override:
            merged[flag] = bool(override[flag])
    if override.get("last_answer") is not None:
        merged["last_answer"] = override["last_answer"]
        merged["pending_question"] = None
        if merged.get("triage_state") in ("needs_input", "waiting_approval"):
            merged["triage_state"] = "running"
    if override.get("cancelled"):
        merged["triage_state"] = "done"
        merged["status"] = "cancelled"
    return merged


async def _collect_roster() -> tuple[list[dict[str, Any]], list[dict[str, Any]], dict[str, Any]]:
    overview, unified, overrides = await asyncio.gather(
        asyncio.to_thread(build_agy_overview),
        get_unified_agents_snapshot(include_archived=True),
        asyncio.to_thread(_load_session_state),
    )
    sessions: list[dict[str, Any]] = []
    seen: set[str] = set()

    raw_ov_sessions = overview.get("sessions") if isinstance(overview, dict) else None
    if isinstance(raw_ov_sessions, list):
        for entry in raw_ov_sessions:
            if not isinstance(entry, dict):
                continue
            sid = str(entry.get("session_id") or entry.get("id") or "").strip()
            if not sid or sid in seen:
                continue
            seen.add(sid)
            sessions.append(_apply_overrides({**entry, "session_id": sid}, overrides.get(sid)))

    agents = unified.get("agents") if isinstance(unified, dict) else []
    if not isinstance(agents, list):
        agents = []
    for agent in agents:
        if not isinstance(agent, dict):
            continue
        sid = str(agent.get("session_id") or agent.get("id") or agent.get("agent_id") or "").strip()
        if not sid or sid in seen:
            continue
        seen.add(sid)
        agent_type = str(agent.get("agentType") or agent.get("source") or "agy").lower()
        source = "paseo" if "paseo" in agent_type else "hermes" if "hermes" in agent_type else "agy"
        sessions.append(
            _apply_overrides(
                {
                    "session_id": sid,
                    "source": source,
                    "node_name": str(agent.get("target") or agent.get("node_name") or ""),
                    "title": str(agent.get("title") or agent.get("name") or sid),
                    "triage_state": str(agent.get("triage_state") or agent.get("status") or "idle"),
                    "summary_1l": str(agent.get("summary_1l") or agent.get("subtitle") or "")[:140],
                    "summary_source": "local_heuristic",
                    "child_session_ids": list(agent.get("child_session_ids") or []),
                    "status": agent.get("status"),
                },
                overrides.get(sid),
            )
        )

    quotas = unified.get("quotas") if isinstance(unified, dict) else {}
    return sessions, agents, quotas if isinstance(quotas, dict) else {}


def _session_exists(session_id: str, sessions: list[dict[str, Any]], overrides: dict[str, dict[str, Any]]) -> bool:
    return session_id in overrides or any(str(s.get("session_id")) == session_id for s in sessions)


@agy_sessions_routes.get("/api/agents")
async def get_agents_roster(_request: web.Request) -> web.Response:
    """Return active Hermes/AGY/Paseo roster in AntigravityView & HermesView compatible shape."""
    sessions, agents, quotas = await _collect_roster()
    return web.json_response(
        {
            "ok": True,
            "sessions": sessions,
            "agents": agents,
            "quotas": quotas,
            "timestamp": time.time(),
        }
    )


@agy_sessions_routes.post("/api/agy/sessions/{session_id}/answer")
async def answer_agy_session(request: web.Request) -> web.Response:
    """Record an option/text/approval answer for an active AGY session."""
    session_id = request.match_info.get("session_id", "").strip()
    if not _SAFE_SESSION_ID.match(session_id):
        return web.json_response({"ok": False, "error": "invalid_session_id"}, status=400)
    try:
        body = await request.json()
    except (ValueError, aiohttp.ContentTypeError):
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"ok": False, "error": "invalid_payload"}, status=400)

    sessions, _agents, _quotas = await _collect_roster()
    overrides = await asyncio.to_thread(_load_session_state)
    if not _session_exists(session_id, sessions, overrides):
        return web.json_response({"ok": False, "error": "session_not_found", "session_id": session_id}, status=404)

    answer_record: dict[str, Any] = {"answered_at": int(time.time())}
    if "approve" in body:
        answer_record["approve"] = bool(body["approve"])
    if isinstance(body.get("option_indices"), list):
        answer_record["option_indices"] = body["option_indices"]
    if body.get("text") is not None:
        answer_record["text"] = str(body["text"])[:4000]

    entry = dict(overrides.get(session_id) or {})
    entry["last_answer"] = answer_record
    entry["updated_at"] = answer_record["answered_at"]
    overrides[session_id] = entry
    await asyncio.to_thread(_save_session_state, overrides)
    return web.json_response({"ok": True, "session_id": session_id, "answer": answer_record, "forwarded": False, "persisted_only": True})


@agy_sessions_routes.post("/api/agy/sessions/{session_id}/{action}")
async def agy_session_action(request: web.Request) -> web.Response:
    """Apply pin/unpin/archive/unarchive/mute/unmute/cancel/handoff to an AGY session."""
    session_id = request.match_info.get("session_id", "").strip()
    action = request.match_info.get("action", "").strip().lower()
    if not _SAFE_SESSION_ID.match(session_id):
        return web.json_response({"ok": False, "error": "invalid_session_id"}, status=400)
    if action not in _VALID_SESSION_ACTIONS:
        return web.json_response({"ok": False, "error": "invalid_action", "action": action}, status=400)

    sessions, _agents, _quotas = await _collect_roster()
    overrides = await asyncio.to_thread(_load_session_state)
    if not _session_exists(session_id, sessions, overrides):
        return web.json_response({"ok": False, "error": "session_not_found", "session_id": session_id}, status=404)

    entry = dict(overrides.get(session_id) or {})
    if action == "pin":
        entry["pinned"] = True
    elif action == "unpin":
        entry["pinned"] = False
    elif action == "archive":
        entry["archived"] = True
    elif action == "unarchive":
        entry["archived"] = False
    elif action == "mute":
        entry["muted"] = True
    elif action == "unmute":
        entry["muted"] = False
    elif action == "cancel":
        entry["cancelled"] = True
    elif action == "handoff":
        entry["last_handoff_at"] = int(time.time())
    entry["updated_at"] = int(time.time())
    overrides[session_id] = entry
    await asyncio.to_thread(_save_session_state, overrides)
    return web.json_response({"ok": True, "session_id": session_id, "action": action, "state": entry, "forwarded": False, "persisted_only": action == "cancel"})
