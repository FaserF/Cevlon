"""Local JSON persistence and SSE fan-out helpers shared by `api_v1_bridge`."""

from __future__ import annotations

import asyncio
import json
import os
import sys
import tempfile
import time
import uuid
from typing import Any

from .config import DATA_DIR

_NOTES_FILE = os.path.join(DATA_DIR, "memory_notes.json")
_BOOKMARKS_FILE = os.path.join(DATA_DIR, "news_bookmarks.json")
_OMNIDESK_FILE = os.path.join(DATA_DIR, "omnidesk_state.json")
_SSE_SUBSCRIBERS: set[asyncio.Queue[str]] = set()


def _read_json(path: str, default: Any) -> Any:
    if not os.path.isfile(path):
        return default
    try:
        with open(path, encoding="utf-8") as fh:
            return json.load(fh)
    except OSError:
        return default
    except json.JSONDecodeError:
        return default


def _write_json(path: str, data: Any) -> None:
    target_dir = os.path.dirname(path) or "."
    os.makedirs(target_dir, exist_ok=True)
    fd, tmp = tempfile.mkstemp(prefix=".store.", suffix=".tmp", dir=target_dir)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as fh:
            json.dump(data, fh, ensure_ascii=False, indent=2)
        os.replace(tmp, path)
    except Exception:
        if os.path.exists(tmp):
            os.unlink(tmp)
        raise


def broadcast_v1_event(event_type: str, payload: dict[str, Any]) -> None:
    msg = f"id: {uuid.uuid4().hex[:8]}\nevent: {event_type}\ndata: {json.dumps(payload, ensure_ascii=False)}\n\n"
    for q in list(_SSE_SUBSCRIBERS):
        try:
            q.put_nowait(msg)
        except asyncio.QueueFull:
            continue


def _resolve_path(attr: str, default: str) -> str:
    mod = sys.modules.get(f"{__package__}.api_v1_bridge") if __package__ else None
    val = getattr(mod, attr, default) if mod is not None else default
    return str(val)


def append_memory_note_local(
    title: str, content: str, pinned: bool = True, tags: list[str] | None = None
) -> dict[str, Any]:
    path = _resolve_path("_NOTES_FILE", _NOTES_FILE)
    notes = _read_json(path, [])
    if not isinstance(notes, list):
        notes = []
    entry = {
        "id": f"note_{int(time.time())}_{uuid.uuid4().hex[:6]}",
        "title": title,
        "content": content,
        "pinned": pinned,
        "tags": tags or ["note"],
        "score": 1.0,
    }
    notes.insert(0, entry)
    _write_json(path, notes[:500])
    broadcast_v1_event("memory_note", entry)
    return entry


def set_memory_note_pin_local(note_id: str, pinned: bool) -> dict[str, Any] | None:
    path = _resolve_path("_NOTES_FILE", _NOTES_FILE)
    notes = _read_json(path, [])
    if not isinstance(notes, list):
        return None
    for entry in notes:
        if str(entry.get("id")) == note_id:
            entry["pinned"] = pinned
            _write_json(path, notes)
            return entry
    return None


def set_news_bookmark_local(article_id: str, saved: bool, title: str = "", url: str = "") -> dict[str, Any]:
    path = _resolve_path("_BOOKMARKS_FILE", _BOOKMARKS_FILE)
    bms = _read_json(path, {})
    if not isinstance(bms, dict):
        bms = {}
    if saved:
        bms[article_id] = {"id": article_id, "title": title, "url": url, "saved": True, "ts": time.time()}
    else:
        bms.pop(article_id, None)
    _write_json(path, bms)
    return bms


_DEFAULT_OMNIDESK = {
    "keyboard_profile": "Gaming",
    "polling_rate_hz": 8000,
    "rapid_trigger_mm": 0.3,
    "desk_glow_enabled": True,
    "desk_glow_brightness": 0.7,
    "desk_glow_scene": "Focus",
    "ambilight_enabled": True,
    "ambilight_mode": "Screen Sync",
}


def load_omnidesk_state_local() -> dict[str, Any]:
    path = _resolve_path("_OMNIDESK_FILE", _OMNIDESK_FILE)
    state = _read_json(path, dict(_DEFAULT_OMNIDESK))
    return dict(state) if isinstance(state, dict) else dict(_DEFAULT_OMNIDESK)


def save_omnidesk_state_local(patch: dict[str, Any]) -> dict[str, Any]:
    path = _resolve_path("_OMNIDESK_FILE", _OMNIDESK_FILE)
    state = load_omnidesk_state_local()
    state.update({k: v for k, v in patch.items() if k != "idempotency_key"})
    _write_json(path, state)
    broadcast_v1_event("omnidesk_state", state)
    return state


async def fetch_cron_jobs_live() -> list[dict[str, Any]]:
    from .hermes_mcp_api import read_cron_jobs_fallback
    from .upstream import upstream

    try:
        res = await upstream.hermes("GET", "/api/jobs?include_disabled=true")
        if isinstance(res, list):
            return [j for j in res if isinstance(j, dict)]
        if isinstance(res, dict) and isinstance(res.get("jobs"), list):
            return [j for j in res["jobs"] if isinstance(j, dict)]
    except Exception:
        return read_cron_jobs_fallback()
    return read_cron_jobs_fallback()


async def fetch_ha_automations_live() -> list[dict[str, Any]]:
    from .smart_home import ha_get_json

    states = await ha_get_json("/api/states")
    if not isinstance(states, list):
        return []
    return [
        {
            "entity_id": s.get("entity_id"),
            "state": s.get("state"),
            "alias": (s.get("attributes") or {}).get("friendly_name") or s.get("entity_id"),
        }
        for s in states
        if isinstance(s, dict) and str(s.get("entity_id") or "").startswith("automation.")
    ]


async def fetch_fleet_status_live() -> dict[str, Any]:
    from .upstream import upstream

    try:
        stacks = await upstream.komodo("ListStacks", {})
        containers = await upstream.komodo("ListAllContainers", {})
        c_list = containers if isinstance(containers, list) else []
        running = sum(1 for c in c_list if isinstance(c, dict) and str(c.get("state") or "").lower() == "running")
        s_list = stacks if isinstance(stacks, list) else []
    except Exception:
        c_list, s_list, running = [], [], 0
    return {"services": s_list, "crons": await fetch_cron_jobs_live(), "containers_running": running, "containers_total": len(c_list)}


def import_automation_xml_local(xml_text: str, user_id: str, filename: str) -> dict[str, Any]:
    from .automation_engine import _load_flows, _save_flows, automation_xml_to_flow

    flow = automation_xml_to_flow(xml_text, user_id=user_id, name=filename or "Imported Automation Profile")
    flows = _load_flows()
    flows[str(flow.get("flow_id") or flow.get("id"))] = flow
    _save_flows(flows)
    return flow


_KOMODO_STACK_OPS = {
    "start": "StartStack",
    "stop": "StopStack",
    "restart": "RestartStack",
    "deploy": "DeployStack",
}


async def execute_fleet_service_action(service_id: str, action: str) -> tuple[bool, int, Any]:
    from .upstream import upstream

    op = _KOMODO_STACK_OPS.get(action.strip().lower())
    if not op:
        return False, 400, f"unsupported_action:{action}"
    try:
        res = await upstream.komodo(op, {"stack": service_id})
    except Exception as exc:
        return False, 502, str(exc)
    return True, 200, res


def load_timers_local() -> list[dict[str, Any]]:
    from .timers import load_timers_from_disk

    try:
        raw = load_timers_from_disk()
    except Exception:
        return []
    return list(raw.values()) if isinstance(raw, dict) else []


async def fetch_coding_agents_live() -> list[dict[str, Any]]:
    from .agents_unified import get_unified_agents_snapshot

    try:
        snap = await get_unified_agents_snapshot(include_archived=False)
    except Exception:
        return []
    agents = snap.get("agents") if isinstance(snap, dict) else None
    return [a for a in agents if isinstance(a, dict)] if isinstance(agents, list) else []
