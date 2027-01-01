# SPDX-License-Identifier: GPL-3.0-only
"""Lightweight HTTP/WS fallback relay hub matching DesktopRelayClient protocol."""

from __future__ import annotations

import json
import logging
import time
import uuid
from collections import deque
from typing import Any

from aiohttp import WSMsgType, web

from server.common.aiohttp_bridge import create_ws_response
from server.common.query_params import parse_query_int

log = logging.getLogger("hub.relay")
relay_routes = web.RouteTableDef()

MAX_RELAY_EVENTS = 200
MAX_RELAY_TOPICS = 200
MAX_PAYLOAD_BYTES = 262_144


class RelayHubState:
    """Bounded in-memory topic state & event ring buffer with WebSocket fan-out."""

    def __init__(self, *, max_events: int = MAX_RELAY_EVENTS, max_topics: int = MAX_RELAY_TOPICS) -> None:
        self._max_events = max_events
        self._max_topics = max_topics
        self._events: deque[dict[str, Any]] = deque(maxlen=max_events)
        self._topics: dict[str, dict[str, Any]] = {}
        self._clients: set[Any] = set()

    def publish(self, topic: str, payload: str, *, sender: str = "") -> dict[str, Any]:
        """Record an event and update latest topic snapshot (evicting oldest topic if full)."""
        now_ms = int(time.time() * 1000)
        event: dict[str, Any] = {
            "id": uuid.uuid4().hex[:16],
            "topic": topic,
            "payload": payload,
            "timestamp_ms": now_ms,
        }
        if sender:
            event["sender"] = sender
        self._events.append(event)
        if topic in self._topics:
            del self._topics[topic]
        elif len(self._topics) >= self._max_topics:
            oldest_key = next(iter(self._topics))
            del self._topics[oldest_key]
        self._topics[topic] = event
        return event

    async def broadcast(self, event: dict[str, Any], *, exclude: Any = None) -> int:
        """Broadcast JSON frame to connected WS clients, pruning closed sockets."""
        frame = json.dumps(
            {
                "id": event["id"],
                "topic": event["topic"],
                "payload": event["payload"],
                "timestamp_ms": event["timestamp_ms"],
            },
            ensure_ascii=False,
        )
        dead: list[Any] = []
        sent = 0
        for ws in list(self._clients):
            if ws is exclude:
                continue
            try:
                if getattr(ws, "closed", False):
                    dead.append(ws)
                    continue
                await ws.send_str(frame)
                sent += 1
            except (ConnectionError, RuntimeError, OSError) as exc:
                log.debug("Dropping disconnected relay WS client: %s", exc)
                dead.append(ws)
        for ws in dead:
            self._clients.discard(ws)
        return sent

    def snapshot(self, *, topic: str = "", prefix: str = "", limit: int = 50) -> dict[str, Any]:
        """Return bounded event list and latest topic map matching DesktopRelayClient."""
        clamped = max(1, min(int(limit), self._max_events))
        events = list(self._events)
        topics = dict(self._topics)
        if topic:
            events = [e for e in events if e["topic"] == topic]
            topics = {k: v for k, v in topics.items() if k == topic}
        elif prefix:
            events = [e for e in events if e["topic"].startswith(prefix)]
            topics = {k: v for k, v in topics.items() if k.startswith(prefix)}
        return {
            "ok": True,
            "events": events[-clamped:],
            "topics": topics,
            "ws_clients": len(self._clients),
        }

    def add_client(self, ws: Any) -> None:
        self._clients.add(ws)

    def remove_client(self, ws: Any) -> None:
        self._clients.discard(ws)


_RELAY_HUB = RelayHubState()


def get_relay_hub() -> RelayHubState:
    """Return the singleton in-memory relay hub."""
    return _RELAY_HUB


def reset_relay_hub() -> None:
    """Reset the relay hub state (for unit tests)."""
    global _RELAY_HUB
    _RELAY_HUB = RelayHubState()


def _extract_payload_str(raw_payload: Any) -> tuple[str | None, str | None]:
    if isinstance(raw_payload, str):
        encoded = raw_payload
    else:
        try:
            encoded = json.dumps(raw_payload, ensure_ascii=False)
        except (TypeError, ValueError):
            return None, "invalid_payload"
    if len(encoded.encode("utf-8")) > MAX_PAYLOAD_BYTES:
        return None, "payload_too_large"
    return encoded, None


@relay_routes.post("/api/v1/relay/publish")
async def relay_publish(request: web.Request) -> web.Response:
    """Publish a topic/payload envelope into the relay hub and fan out to WS subscribers."""
    try:
        body = await request.json()
    except (ValueError, UnicodeDecodeError):
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"ok": False, "error": "invalid_body"}, status=400)
    topic = str(body.get("topic") or "").strip()
    if not topic or len(topic) > 256:
        return web.json_response({"ok": False, "error": "invalid_topic"}, status=400)
    if "payload" not in body:
        return web.json_response({"ok": False, "error": "missing_payload"}, status=400)
    payload_str, err = _extract_payload_str(body["payload"])
    if err is not None or payload_str is None:
        status = 413 if err == "payload_too_large" else 400
        return web.json_response({"ok": False, "error": err or "invalid_payload"}, status=status)
    hub = get_relay_hub()
    sender = str(request.get("auth_device_id") or request.get("user_id") or "")
    event = hub.publish(topic, payload_str, sender=sender)
    subscribers = await hub.broadcast(event)
    return web.json_response(
        {
            "ok": True,
            "event_id": event["id"],
            "topic": topic,
            "timestamp_ms": event["timestamp_ms"],
            "subscribers": subscribers,
            "transport": "hub_rest",
        }
    )


@relay_routes.get("/api/v1/relay/state")
async def relay_state(request: web.Request) -> web.Response:
    """Return buffered relay events and latest per-topic state."""
    topic = request.query.get("topic", "").strip()
    prefix = request.query.get("prefix", "").strip()
    limit = parse_query_int(request.query, "limit", 50, min_value=1, max_value=500)
    return web.json_response(get_relay_hub().snapshot(topic=topic, prefix=prefix, limit=limit))


@relay_routes.get("/api/v1/relay/ws")
async def relay_ws(request: web.Request) -> web.StreamResponse:
    """WebSocket fallback stream pushing ``{"topic", "payload", "timestamp_ms"}`` envelopes."""
    ws = create_ws_response(request, heartbeat=30.0)
    await ws.prepare(request)
    hub = get_relay_hub()
    hub.add_client(ws)
    sender = str(request.get("auth_device_id") or request.get("user_id") or "")
    try:
        async for msg in ws:
            if msg.type == WSMsgType.TEXT:
                try:
                    data = json.loads(msg.data)
                except ValueError:
                    continue
                if not isinstance(data, dict):
                    continue
                if data.get("type") == "ping":
                    await ws.send_str(json.dumps({"type": "pong", "ts": int(time.time() * 1000)}))
                    continue
                topic = str(data.get("topic") or "").strip()
                if not topic or "payload" not in data or len(topic) > 256:
                    continue
                payload_str, err = _extract_payload_str(data["payload"])
                if err is None and payload_str is not None:
                    event = hub.publish(topic, payload_str, sender=sender)
                    await hub.broadcast(event, exclude=ws)
            elif msg.type in (WSMsgType.ERROR, WSMsgType.CLOSE):
                break
    finally:
        hub.remove_client(ws)
    return ws
