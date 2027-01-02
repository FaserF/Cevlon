"""Deterministic fast-path router and HA reply helper for WhatsApp DMs."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import random
import re
from typing import Any

import aiohttp

from .ha_notification_client import ha_get_json, ha_post_json

log = logging.getLogger("hub.webhooks.whatsapp_bot")

DEFAULT_WHATSAPP_ACCOUNT = os.getenv("WHATSAPP_ACCOUNT_ID", "").strip()
WEATHER_LABEL = os.getenv("WHATSAPP_WEATHER_LABEL", "Lokal").strip() or "Lokal"
WEATHER_ENTITY = os.getenv("WHATSAPP_WEATHER_ENTITY", "weather.home").strip()
TEMP_ENTITY = os.getenv("WHATSAPP_TEMP_ENTITY", "").strip()
RAIN_ENTITY = os.getenv("WHATSAPP_RAIN_ENTITY", "").strip()
BOULDERWELT_OST_ENTITY = os.getenv("WHATSAPP_BOULDERWELT_OST_ENTITY", "").strip()
BOULDERWELT_SUED_ENTITY = os.getenv("WHATSAPP_BOULDERWELT_SUED_ENTITY", "").strip()
POOL_KEYWORD = os.getenv("WHATSAPP_POOL_KEYWORD", "pool").strip().lower()
POOL_LABEL = os.getenv("WHATSAPP_POOL_LABEL", "Pool / Bad").strip() or "Pool / Bad"
_PREFIX_RE = re.compile(r"^[!/#]+")
_WHATSAPP_SESSION_CACHE: dict[str, str] = {}

_FALLBACK_JOKES: tuple[str, ...] = (
    "Warum können Geister so schlecht lügen? Weil man direkt durch sie hindurchsieht.",
    "Was sagt ein Informatiker, wenn er ein Problem gelöst hat? Das war bestimmt ein DNS-Problem.",
    "Treffen sich zwei Magnete. Sagt der eine: Was soll ich heute bloß anziehen?",
    "Warum gehen Pilze so gerne auf Partys? Weil sie gute Stimmung machen — oder zumindest ein paar Champignons sind.",
    "Ich wollte einen Witz über UDP erzählen, aber vielleicht kommt er ja gar nicht an.",
)

WHATSAPP_HELP_TEXT = (
    "🤖 *WhatsApp Bot Hilfe*\n\n"
    "*Direkte Befehle (sofortige Antwort):*\n"
    "• `help` / `hilfe` / `befehle` — Diese Übersicht\n"
    "• `status` / `ping` — Erreichbarkeit & Hub-Status\n"
    f"• `wetter` / `weather` — Aktuelles Wetter ({WEATHER_LABEL})\n"
    f"• `phoenix` / `phönix` — Auslastung {POOL_LABEL}\n"
    "• `boulderwelt` / `bw` — Auslastung Boulderwelt\n"
    "• `witz` / `joke` — Kurzer Witz (OmniRoute + Fallback)\n\n"
    "*Freitext:*\n"
    "Alle anderen Nachrichten gehen direkt an deine eigene Hermes-WhatsApp-Session.\n\n"
    "*Gateway-Admin:*\n"
    "Für technische Diagnosen nutze `ha-app-help` (z. B. `ha-app-status`, `ha-app-errors`, `ha-app-logs`)."
)


def normalize_whatsapp_command(text: str) -> str:
    """Normalize a raw DM text into a lowercase single-word command token."""
    cleaned = _PREFIX_RE.sub("", (text or "").strip()).strip().lower()
    if not cleaned:
        return ""
    return cleaned.split()[0]


def build_hermes_whatsapp_prompt(sender_name: str, target_number: str, sanitized_text: str) -> str:
    """Build the Hermes prompt with the valid HA WhatsApp reply service notice."""
    return (
        f"[WhatsApp direct message from {sender_name} ({target_number})]\n"
        f"{sanitized_text}\n\n"
        "(System Notice: To reply via WhatsApp, invoke Home Assistant service "
        f"`whatsapp.send_message` with account='{DEFAULT_WHATSAPP_ACCOUNT}', "
        f"target='{target_number}', and your response as message. "
        "Legacy fallback if needed: `notify.whatsapp` with target and message.)"
    )


async def send_whatsapp_reply(target_number: str, message: str, *, account: str | None = None) -> dict[str, Any]:
    """Send a WhatsApp reply via HA `whatsapp.send_message`, falling back to `notify.whatsapp`."""
    acct = (account or DEFAULT_WHATSAPP_ACCOUNT).strip()
    primary_payload = {
        "account": acct,
        "target": target_number,
        "message": message,
    }
    res = await ha_post_json("/api/services/whatsapp/send_message", primary_payload, timeout_s=8.0)
    if res.get("ok"):
        return {"ok": True, "service": "whatsapp.send_message", "result": res}
    log.warning("HA whatsapp.send_message failed (%s), falling back to notify.whatsapp", res.get("error"))
    fb_payload = {"target": target_number, "message": message}
    fb = await ha_post_json("/api/services/notify/whatsapp", fb_payload, timeout_s=8.0)
    if fb.get("ok"):
        return {"ok": True, "service": "notify.whatsapp", "result": fb}
    log.warning("HA notify.whatsapp fallback failed: %s", fb.get("error"))
    return {"ok": False, "service": "none", "error": fb.get("error") or res.get("error")}


async def _fetch_ha_state(entity_id: str) -> dict[str, Any] | None:
    data = await ha_get_json(f"/api/states/{entity_id}", timeout_s=5.0)
    return data if isinstance(data, dict) else None


def _fmt_state(entity: dict[str, Any] | None, suffix: str = "") -> str:
    if not entity:
        return "n/v"
    val = entity.get("state")
    if val in (None, "", "unknown", "unavailable"):
        return "n/v"
    return f"{val}{suffix}"


async def _format_weather() -> str:
    weather = await _fetch_ha_state(WEATHER_ENTITY) if WEATHER_ENTITY else None
    temp = await _fetch_ha_state(TEMP_ENTITY) if TEMP_ENTITY else None
    rain = await _fetch_ha_state(RAIN_ENTITY) if RAIN_ENTITY else None
    return (
        f"🌦️ *Wetter {WEATHER_LABEL}*\n"
        f"• Zustand: {_fmt_state(weather)}\n"
        f"• Temperatur: {_fmt_state(temp, ' °C')}\n"
        f"• Regenwahrscheinlichkeit: {_fmt_state(rain, ' %')}"
    )


async def _format_boulderwelt() -> str:
    if not BOULDERWELT_OST_ENTITY and not BOULDERWELT_SUED_ENTITY:
        return "🧗 *Boulderwelt Auslastung*\nKeine Sensoren konfiguriert (`WHATSAPP_BOULDERWELT_*_ENTITY`)."
    ost = await _fetch_ha_state(BOULDERWELT_OST_ENTITY) if BOULDERWELT_OST_ENTITY else None
    sued = await _fetch_ha_state(BOULDERWELT_SUED_ENTITY) if BOULDERWELT_SUED_ENTITY else None
    return (
        "🧗 *Boulderwelt Auslastung*\n"
        f"• Ost: {_fmt_state(ost, ' %')}\n"
        f"• Süd: {_fmt_state(sued, ' %')}"
    )


async def _format_phoenix() -> str:
    states = await ha_get_json("/api/states", timeout_s=6.0)
    if not isinstance(states, list):
        return f"🏊 *{POOL_LABEL}*\nAktuell nicht erreichbar."
    kw = POOL_KEYWORD
    matches = [
        item
        for item in states
        if isinstance(item, dict)
        and str(item.get("entity_id", "")).startswith("sensor.")
        and (not kw or kw in str(item.get("entity_id", "")).lower())
        and any(k in str(item.get("entity_id", "")).lower() for k in ("occupancy", "pool", "sauna", "auslastung", "bad"))
    ]
    if not matches:
        return f"🏊 *{POOL_LABEL}*\nKeine Live-Sensoren gefunden."
    lines = [f"🏊 *{POOL_LABEL}*"]
    for item in matches[:6]:
        name = (item.get("attributes") or {}).get("friendly_name") or item.get("entity_id")
        unit = (item.get("attributes") or {}).get("unit_of_measurement") or ""
        lines.append(f"• {name}: {_fmt_state(item, f' {unit}'.rstrip())}")
    return "\n".join(lines)


async def _fetch_joke() -> str:
    base_url = (os.getenv("OMNIROUTE_URL") or "").rstrip("/")
    api_key = (os.getenv("OMNIROUTE_API_KEY") or os.getenv("OMNIROUTE_HERMES_API_KEY") or "").strip()
    if base_url and api_key:
        try:
            timeout = aiohttp.ClientTimeout(total=6.0)
            headers = {"Authorization": f"Bearer {api_key}", "Content-Type": "application/json"}
            payload = {
                "model": "auto/fast",
                "messages": [
                    {
                        "role": "user",
                        "content": "Erzähle einen kurzen, jugendfreien deutschen Witz in 1–2 Sätzen ohne Einleitung.",
                    }
                ],
                "max_tokens": 120,
            }
            async with (
                aiohttp.ClientSession(timeout=timeout) as session,
                session.post(f"{base_url}/chat/completions", headers=headers, json=payload) as resp,
            ):
                if resp.status == 200:
                    data = await resp.json(content_type=None)
                    content = (
                        ((data.get("choices") or [{}])[0].get("message") or {}).get("content") or ""
                    ).strip()
                    if content:
                        return f"😄 {content}"
        except (aiohttp.ClientError, OSError, TimeoutError, ValueError) as exc:
            log.debug("OmniRoute joke fetch failed, using fallback: %s", exc)
    return f"😄 {random.choice(_FALLBACK_JOKES)}"


async def resolve_fast_path_command(text: str) -> tuple[str, str] | None:
    """Return ``(command_name, reply_text)`` for deterministic DM commands, else ``None``."""
    cmd = normalize_whatsapp_command(text)
    if not cmd:
        return None
    if cmd in ("help", "hilfe", "befehle", "start", "menu"):
        return ("help", WHATSAPP_HELP_TEXT)
    if cmd in ("status", "ping"):
        return ("status", "✅ *WhatsApp Bot online*\n• Cevlon Hub: erreichbar\n• Schnelle Befehle aktiv (`help` für Übersicht)")
    if cmd in ("wetter", "weather"):
        return ("weather", await _format_weather())
    if cmd in ("boulderwelt", "bw"):
        return ("boulderwelt", await _format_boulderwelt())
    if cmd in ("phoenix", "phönix", "phoenixbad"):
        return ("phoenix", await _format_phoenix())
    if cmd in ("witz", "joke"):
        return ("joke", await _fetch_joke())
    return None


async def get_or_create_whatsapp_session(sender_number: str, sender_name: str) -> str:
    """Return a dedicated Hermes session id for a WhatsApp sender (cached)."""
    from .upstream import UpstreamError, upstream

    key = sender_number or sender_name or "default"
    cached = _WHATSAPP_SESSION_CACHE.get(key)
    if cached:
        return cached
    target_title = f"WhatsApp: {sender_name} ({key})"
    try:
        listing = await upstream.hermes("GET", "/api/sessions?limit=50")
        for sess in listing.get("data") or []:
            if isinstance(sess, dict) and sess.get("title") == target_title and sess.get("id"):
                sid = str(sess["id"])
                _WHATSAPP_SESSION_CACHE[key] = sid
                return sid
    except UpstreamError as exc:
        log.debug("WhatsApp session lookup failed: %s", exc)
    sess = await upstream.hermes(
        "POST",
        "/api/sessions",
        {"title": target_title, "source": "whatsapp"},
    )
    sid = str(sess.get("id") or sess.get("session_id") or "")
    if not sid:
        raise UpstreamError("Hermes did not return a session id for WhatsApp DM")
    _WHATSAPP_SESSION_CACHE[key] = sid
    return sid


async def forward_whatsapp_to_hermes(prompt: str, sender_name: str, sender_number: str = "") -> dict[str, Any]:
    """Forward a free-form WhatsApp DM to the sender's dedicated Hermes session."""
    from .upstream import UpstreamError, upstream

    key = sender_number or sender_name or "default"
    sid = await get_or_create_whatsapp_session(sender_number, sender_name)
    try:
        return await upstream.hermes("POST", f"/api/sessions/{sid}/chat", {"message": prompt, "source": "whatsapp"})
    except UpstreamError as exc:
        log.warning("WhatsApp Hermes session %s failed (%s), recreating", sid, exc)
        _WHATSAPP_SESSION_CACHE.pop(key, None)
        sid = await get_or_create_whatsapp_session(sender_number, sender_name)
        return await upstream.hermes("POST", f"/api/sessions/{sid}/chat", {"message": prompt, "source": "whatsapp"})


def log_bg_task_result(task: asyncio.Task[object], label: str) -> None:
    """Log exceptions from fire-and-forget WhatsApp webhook background tasks."""
    try:
        task.result()
    except asyncio.CancelledError:
        return
    except Exception as exc:
        log.error("Background WhatsApp task '%s' failed: %s", label, exc)


def _append_whatsapp_jsonl_sync(target: str, record: dict[str, Any]) -> bool:
    if not os.path.isdir(os.path.dirname(target)):
        return False
    with open(target, "a", encoding="utf-8") as fh:
        fh.write(json.dumps(record, ensure_ascii=False) + "\n")
    return True


async def append_whatsapp_jsonl(record: dict[str, Any]) -> bool:
    """Append an inbound WhatsApp message record to the first writable RAG JSONL path."""
    for path in (
        os.getenv("WHATSAPP_KNOWLEDGE_JSONL", ""),
        os.path.join(os.getenv("HERMES_DATA_DIR", "/hermes-data"), "knowledge/whatsapp_messages.jsonl"),
        "/opt/data/knowledge/whatsapp_messages.jsonl",
        os.path.join(os.getenv("HUB_DATA_DIR", "/data"), "knowledge/whatsapp_messages.jsonl"),
        os.path.join(os.getenv("HUB_DATA_DIR", "/data"), "whatsapp_messages.jsonl"),
    ):
        if not path:
            continue
        try:
            if await asyncio.to_thread(_append_whatsapp_jsonl_sync, path, record):
                return True
        except Exception as exc:
            log.debug("Could not write WhatsApp event to %s: %s", path, exc)
    return False
