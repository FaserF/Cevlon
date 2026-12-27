"""Local JSON persistence and SSE fan-out helpers shared by `api_v1_bridge`."""

from __future__ import annotations

import asyncio
import json
import os
import sys
import time
import uuid
from typing import Any

from .config import DATA_DIR

_NOTES_FILE = os.path.join(DATA_DIR, "memory_notes.json")
_BOOKMARKS_FILE = os.path.join(DATA_DIR, "news_bookmarks.json")
_OMNIDESK_FILE = os.path.join(DATA_DIR, "omnidesk_state.json")
_KANBAN_FILE = os.path.join(DATA_DIR, "agora_kanban.json")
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
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    tmp = f"{path}.tmp"
    with open(tmp, "w", encoding="utf-8") as fh:
        json.dump(data, fh, ensure_ascii=False, indent=2)
    os.replace(tmp, path)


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


def save_omnidesk_state_local(patch: dict[str, Any]) -> dict[str, Any]:
    path = _resolve_path("_OMNIDESK_FILE", _OMNIDESK_FILE)
    state = _read_json(
        path,
        {
            "keyboard_profile": "Gaming",
            "polling_rate_hz": 8000,
            "rapid_trigger_mm": 0.3,
            "desk_glow_enabled": True,
            "desk_glow_brightness": 0.7,
            "desk_glow_scene": "Focus",
            "ambilight_enabled": True,
            "ambilight_mode": "Screen Sync",
        },
    )
    if not isinstance(state, dict):
        state = {}
    state.update({k: v for k, v in patch.items() if k != "idempotency_key"})
    _write_json(path, state)
    broadcast_v1_event("omnidesk_state", state)
    return state


def move_agora_kanban_local(task_id: str, column: str) -> dict[str, Any]:
    path = _resolve_path("_KANBAN_FILE", _KANBAN_FILE)
    tasks = _read_json(path, [])
    if not isinstance(tasks, list):
        tasks = []
    target = column if column in ("todo", "in_progress", "done") else "todo"
    for t in tasks:
        if str(t.get("id")) == task_id:
            t["column"] = target
            _write_json(path, tasks)
            return t
    entry = {"id": task_id, "title": task_id, "column": target, "assignee": "hermes"}
    tasks.append(entry)
    _write_json(path, tasks)
    return entry
