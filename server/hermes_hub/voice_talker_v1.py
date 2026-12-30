"""Canonical Duplex Voice endpoint (`POST /api/v1/voice/talker`) with inline Action Receipts."""

from __future__ import annotations

import logging

from aiohttp import web

from .action_receipts import record_receipt
from .jarvis_commute_buffer import calculate_commute_buffer, get_db_delay, get_rain_probability

log = logging.getLogger("hub.voice_v1")
voice_talker_v1_routes = web.RouteTableDef()


@voice_talker_v1_routes.post("/api/v1/voice/talker")
async def v1_voice_talker(request: web.Request) -> web.Response:
    """Process a Duplex Voice query, returning reply text, spoken text, and optional receipt."""
    try:
        body = await request.json() if request.can_read_body else {}
    except (ValueError, UnicodeDecodeError):
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "json object required"}, status=400)
    text = str(body.get("text", "")).strip()
    surface = str(body.get("surface", "launcher")).strip()
    if not text:
        return web.json_response({"error": "text required"}, status=400)

    low = text.lower()
    if any(k in low for k in ("commute", "train", "bus", "pendeln", "bahn", "s-bahn", "leave")):
        delay = await get_db_delay()
        rain = await get_rain_probability()
        rec = await calculate_commute_buffer()
        leave_note = (
            "Leave 15 minutes early due to delay or rain."
            if (delay >= 5 or rain > 60)
            else "Your commute is on schedule."
        )
        reply = f"{leave_note} (Delay: {delay} min, rain: {rain}%)"
        return web.json_response(
            {
                "reply": reply,
                "spoken_text": reply,
                "action_id": "transit.commute_buffer",
                "recommended_departure": rec.isoformat() if rec else "",
                "receipt": None,
            }
        )

    if any(k in low for k in ("remember", "note", "merke", "notiz")):
        from .api_v1_bridge import append_memory_note_local

        entry = append_memory_note_local(title="Voice Note", content=text, pinned=True, tags=["voice"])
        receipt = record_receipt(
            action="memory.note.add",
            summary=f"Saved voice note: {text[:60]}",
            actor=f"voice:{surface}",
            parameters={"note_id": entry["id"]},
            previous_state={"note_id": entry["id"]},
            rollback_handler="memory_note",
        )
        reply = "Saved that note to Hermes Memory."
        return web.json_response(
            {"reply": reply, "spoken_text": reply, "action_id": "memory.note.add", "receipt": receipt}
        )

    if any(k in low for k in ("light", "licht", "lamp", "scene", "szene")):
        receipt = record_receipt(
            action="voice.intent.smarthome",
            summary=f"Queued smart home voice command: {text[:60]}",
            actor=f"voice:{surface}",
            parameters={"query": text},
        )
        reply = f"Handled smart home request: {text}"
        return web.json_response(
            {"reply": reply, "spoken_text": reply, "action_id": "smarthome.command", "receipt": receipt}
        )

    reply = f"Received: {text}"
    return web.json_response({"reply": reply, "spoken_text": reply, "action_id": "voice.reply", "receipt": None})
