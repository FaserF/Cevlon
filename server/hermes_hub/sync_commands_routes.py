"""Transactional offline outbox processor for `/api/v1/sync/commands`."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import tempfile
from typing import Any

from aiohttp import web

from .action_receipts import record_receipt
from .config import DATA_DIR

log = logging.getLogger("hub.sync_commands")
sync_commands_routes = web.RouteTableDef()

SEEN_KEYS_FILE = os.path.join(DATA_DIR, "sync_idempotency.json")
MAX_SEEN_KEYS = 1000


def _load_seen_keys() -> list[str]:
    if not os.path.isfile(SEEN_KEYS_FILE):
        return []
    try:
        with open(SEEN_KEYS_FILE, encoding="utf-8") as fh:
            data = json.load(fh)
            return [str(x) for x in data] if isinstance(data, list) else []
    except OSError, json.JSONDecodeError:
        return []


def _save_seen_keys(keys: list[str]) -> None:
    target_dir = os.path.dirname(SEEN_KEYS_FILE) or "."
    os.makedirs(target_dir, exist_ok=True)
    fd, tmp = tempfile.mkstemp(prefix=".sync_idem.", suffix=".tmp", dir=target_dir)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as fh:
            json.dump(keys[-MAX_SEEN_KEYS:], fh)
        os.replace(tmp, SEEN_KEYS_FILE)
    except Exception:
        if os.path.exists(tmp):
            os.unlink(tmp)
        raise


async def _apply_single_command(mini_app: str, payload: dict[str, Any]) -> tuple[bool, str]:
    action = str(payload.get("action", "")).strip().lower()
    if mini_app == "memory" and action in ("add_note", "pin"):
        from .api_v1_bridge import append_memory_note_local, set_memory_note_pin_local

        if action == "add_note":
            append_memory_note_local(
                title=str(payload.get("title", "Note")),
                content=str(payload.get("content", "")),
                pinned=bool(payload.get("pinned", True)),
                tags=list(payload.get("tags") or []),
            )
            return True, "memory note saved"
        updated = set_memory_note_pin_local(str(payload.get("note_id", "")), bool(payload.get("pinned", False)))
        if updated is None:
            return False, "memory note not found"
        return True, "memory pin updated"

    if mini_app == "news" and "article_id" in payload:
        from .api_v1_bridge import set_news_bookmark_local

        set_news_bookmark_local(
            article_id=str(payload.get("article_id", "")),
            saved=bool(payload.get("saved", False)),
            title=str(payload.get("title", "")),
            url=str(payload.get("url", "")),
        )
        return True, "news bookmark updated"

    if mini_app == "omnidesk":
        from .api_v1_bridge import save_omnidesk_state_local

        save_omnidesk_state_local(payload)
        return True, "omnidesk state updated"

    if mini_app == "agora" and action == "move":
        from .scrum_service import get_scrum_store

        col = str(payload.get("column") or payload.get("status") or "backlog").lower()
        get_scrum_store().upsert_task({"task_id": str(payload.get("task_id", "")), "status": col})
        return True, "scrum task moved"

    return False, f"unsupported command: {mini_app}/{action}"


@sync_commands_routes.post("/api/v1/sync/commands")
async def process_sync_commands(request: web.Request) -> web.Response:
    """Replay queued offline client commands idempotently and return acked IDs."""
    try:
        body = await request.json() if request.can_read_body else {}
    except (ValueError, UnicodeDecodeError):
        return web.json_response({"error": "invalid json"}, status=400)
    commands = body.get("commands") if isinstance(body, dict) else []
    if not isinstance(commands, list):
        return web.json_response({"error": "commands must be a list"}, status=400)

    seen = await asyncio.to_thread(_load_seen_keys)
    seen_set = set(seen)
    acked_ids: list[str] = []
    results: list[dict[str, Any]] = []

    for cmd in commands:
        if not isinstance(cmd, dict):
            continue
        cmd_id = str(cmd.get("id", "")).strip()
        mini_app = str(cmd.get("mini_app", "")).strip().lower()
        payload = cmd.get("payload") if isinstance(cmd.get("payload"), dict) else {}
        if not cmd_id:
            continue
        if cmd_id in seen_set:
            acked_ids.append(cmd_id)
            results.append({"id": cmd_id, "status": "duplicate"})
            continue

        ok, detail = await _apply_single_command(mini_app, payload)
        if ok:
            seen.append(cmd_id)
            seen_set.add(cmd_id)
            acked_ids.append(cmd_id)
            record_receipt(
                action=f"sync.{mini_app}.{payload.get('action', 'apply')}",
                summary=detail,
                actor="outbox_sync",
                parameters={"command_id": cmd_id, "mini_app": mini_app},
                rollback_handler="default",
            )
            results.append({"id": cmd_id, "status": "applied", "detail": detail})
        else:
            results.append({"id": cmd_id, "status": "failed", "detail": detail})

    await asyncio.to_thread(_save_seen_keys, seen)
    return web.json_response({"ok": True, "acked_ids": acked_ids, "results": results})
