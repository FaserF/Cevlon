"""Live SSE event hub and Bot API 9.x sendMessageDraft relay for thread chats."""

from __future__ import annotations

import asyncio
import json
import logging
import time
import uuid
from collections import defaultdict
from typing import Any

from aiohttp import web

from .auth import request_user
from .config import BOT_TOKEN
from .telegram_notify_state import render_safe_telegram_html
from .upstream import upstream

log = logging.getLogger("hub.telegram_sync.sse")
telegram_sync_sse_routes = web.RouteTableDef()

# user_id -> set of asyncio.Queue[(event_name, payload)]
_SSE_SUBSCRIBERS: dict[str, set[asyncio.Queue[tuple[str, dict[str, Any]]]]] = defaultdict(set)
_BG_TASKS: set[asyncio.Task[Any]] = set()
_BG_TASK_TIMEOUT_S = 4.0


def spawn_bg_task(
    coro: Any,
    *,
    name: str = "tg-sync",
    timeout_s: float = _BG_TASK_TIMEOUT_S,
) -> asyncio.Task[Any]:
    """Run a best-effort coroutine in a tracked background task with timeout & exception logging."""

    async def _runner() -> Any:
        try:
            return await asyncio.wait_for(coro, timeout=timeout_s)
        except TimeoutError:
            log.warning("Background task %s timed out after %.1fs", name, timeout_s)
        except Exception as exc:
            log.warning("Background task %s failed: %s", name, exc)
        return None

    task = asyncio.create_task(_runner(), name=name)
    _BG_TASKS.add(task)
    task.add_done_callback(_BG_TASKS.discard)
    return task


async def broadcast_thread_event(user_id: str, event_name: str, payload: dict[str, Any]) -> int:
    """Publish a canonical SSE event (`draft`, `message`, `action_sync`, `pin_update`) to subscribers."""
    uid = str(user_id)
    queues = list(_SSE_SUBSCRIBERS.get(uid, ()))
    delivered = 0
    for q in queues:
        try:
            q.put_nowait((event_name, payload))
            delivered += 1
        except asyncio.QueueFull:
            log.debug("Dropping slow SSE frame %s for user %s", event_name, uid)
    return delivered


async def relay_telegram_draft(
    *,
    chat_id: str,
    topic_id: int,
    text: str,
    draft_id: int | None = None,
) -> bool:
    """Best-effort Bot API 9.x `sendMessageDraft` relay for streaming replies."""
    if not BOT_TOKEN or not chat_id or chat_id.startswith("local_") or not text.strip():
        return False
    payload: dict[str, Any] = {
        "chat_id": int(chat_id) if chat_id.lstrip("-").isdigit() else chat_id,
        "draft_id": draft_id or (int(time.time() * 1000) % 2_000_000_000),
        "text": render_safe_telegram_html(text[:4000])[:4096],
        "parse_mode": "HTML",
    }
    if topic_id > 0:
        payload["message_thread_id"] = topic_id
    try:
        async with upstream.http.post(
            f"https://api.telegram.org/bot{BOT_TOKEN}/sendMessageDraft",
            json=payload,
        ) as resp:
            return resp.status < 400
    except Exception as exc:
        log.debug("sendMessageDraft relay skipped: %s", exc)
        return False


async def mirror_and_persist_telegram(
    db_path: str,
    msg_id: str,
    chat_id: str,
    topic_id: int,
    text: str,
) -> str:
    """Mirror message text as safe Telegram HTML and persist returned telegram_message_id."""
    if not chat_id or chat_id.startswith("local_"):
        return ""
    from .aegisbot_client import send_via_aegisbot
    from .telegram_sync_db import update_message_telegram_id_record

    try:
        res = await send_via_aegisbot(
            render_safe_telegram_html(text[:4000])[:4096],
            chat_id=chat_id,
            thread_id=topic_id if topic_id > 0 else None,
            disable_notification=True,
            parse_mode="HTML",
        )
        tg_mid = str((res.get("result") or {}).get("message_id") or res.get("message_id") or "")
        if tg_mid and msg_id:
            await asyncio.to_thread(update_message_telegram_id_record, db_path, msg_id, tg_mid)
        return tg_mid
    except Exception as exc:
        log.warning("Telegram mirror skipped: %s", exc)
        return ""


def format_sse_frame(event_name: str, payload: dict[str, Any]) -> bytes:
    """Serialize an SSE frame using explicit UTF-8 encoding."""
    return f"event: {event_name}\ndata: {json.dumps(payload, ensure_ascii=False)}\n\n".encode()


async def _serve_sse_stream(request: web.Request) -> web.StreamResponse:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    thread_filter = request.query.get("thread_id", "").strip()
    queue: asyncio.Queue[tuple[str, dict[str, Any]]] = asyncio.Queue(maxsize=128)
    _SSE_SUBSCRIBERS[str(uid)].add(queue)

    from server.common.aiohttp_bridge import create_stream_response

    resp = create_stream_response(
        request,
        status=200,
        headers={
            "Content-Type": "text/event-stream; charset=utf-8",
            "Cache-Control": "no-cache",
            "X-Accel-Buffering": "no",
        },
    )
    await resp.prepare(request)
    await resp.write(format_sse_frame("connected", {"id": uuid.uuid4().hex[:8], "ts": time.time()}))
    try:
        while True:
            try:
                ev_name, payload = await asyncio.wait_for(queue.get(), timeout=20.0)
            except TimeoutError:
                await resp.write(b": keepalive\n\n")
                continue
            if thread_filter and str(payload.get("thread_id") or "") not in ("", thread_filter):
                continue
            await resp.write(format_sse_frame(ev_name, payload))
    except (ConnectionResetError, asyncio.CancelledError):
        log.debug("SSE client disconnected for user %s", uid)
    finally:
        _SSE_SUBSCRIBERS[str(uid)].discard(queue)
    return resp


@telegram_sync_sse_routes.get("/api/v1/chats/threads/stream")
async def api_threads_sse_stream(request: web.Request) -> web.StreamResponse:
    """Canonical live SSE stream emitting `draft`, `message`, `action_sync`, `pin_update`."""
    return await _serve_sse_stream(request)


@telegram_sync_sse_routes.get("/api/v1/threads/stream")
async def api_threads_sse_stream_alias(request: web.Request) -> web.StreamResponse:
    """Backwards-compatible alias for `/api/v1/chats/threads/stream`."""
    return await _serve_sse_stream(request)
