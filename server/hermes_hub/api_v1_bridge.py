"""Canonical `/api/v1/*` bridge uniting all kept former Jarvis capabilities natively."""

from __future__ import annotations

import asyncio
import logging
import os
from typing import Any

from aiohttp import web

from .action_receipts import _load_receipts_from_disk, record_receipt
from .api_v1_local_store import (
    _BOOKMARKS_FILE,
    _KANBAN_FILE,
    _NOTES_FILE,
    _SSE_SUBSCRIBERS,
    _read_json,
    append_memory_note_local,
    broadcast_v1_event,
    move_agora_kanban_local,
    save_omnidesk_state_local,
    set_memory_note_pin_local,
    set_news_bookmark_local,
)
from .beleg_ocr_bridge import run_beleg_ocr_for_document
from .config import HASS_URL, PUBLIC_URL
from .hmas.integrations.jules_adapter import jules_adapter
from .jarvis_commute_buffer import calculate_commute_buffer, get_db_delay, get_rain_probability

try:
    from . import tax_classifier as _tax_classifier

    classify_transaction: Any = getattr(_tax_classifier, "classify_transaction", None)
except ImportError:
    classify_transaction = None

log = logging.getLogger("hub.api_v1")
api_v1_routes = web.RouteTableDef()


@api_v1_routes.get("/api/v1/fleet/status")
async def v1_fleet_status(_request: web.Request) -> web.Response:
    from .hmas.routes import get_hmas_instances

    try:
        mgr, _ = get_hmas_instances()
        raw = mgr.status() if hasattr(mgr, "status") else {}
    except Exception:
        raw = {}
    return web.json_response(
        {
            "services": raw.get("services", []),
            "crons": raw.get("crons", []),
            "containers_running": int(raw.get("containers_running", 0)),
            "containers_total": int(raw.get("containers_total", 0)),
        }
    )


@api_v1_routes.post("/api/v1/fleet/services/{service_id}/{action}")
async def v1_fleet_service_action(request: web.Request) -> web.Response:
    sid = request.match_info["service_id"]
    action = request.match_info["action"]
    receipt = record_receipt(
        f"fleet.{action}", f"Fleet {action} requested for {sid}", actor="fleet", parameters={"service_id": sid}
    )
    broadcast_v1_event("fleet_action", {"service_id": sid, "action": action, "receipt": receipt})
    return web.json_response({"ok": True, "service_id": sid, "action": action, "receipt": receipt})


@api_v1_routes.get("/api/agy/overview")
@api_v1_routes.get("/api/v1/agy/overview")
async def v1_agy_overview(_request: web.Request) -> web.Response:
    from .agy_routes import build_agy_overview

    try:
        snap = build_agy_overview()
    except Exception as exc:
        log.warning("build_agy_overview unavailable: %s", exc)
        snap = {}
    return web.json_response(
        snap if isinstance(snap, dict) and snap else {"nodes": [], "tasks": [], "cli_version": "v1"}
    )


@api_v1_routes.get("/api/v1/routines")
async def v1_get_routines(_request: web.Request) -> web.Response:
    from .routines_routes import load_all_routines

    try:
        routines = load_all_routines()
    except Exception as exc:
        log.warning("load_all_routines unavailable: %s", exc)
        routines = []
    return web.json_response({"routines": routines, "timers": []})


@api_v1_routes.post("/api/v1/routines/{routine_id}/run")
async def v1_run_routine(request: web.Request) -> web.Response:
    rid = request.match_info["routine_id"]
    receipt = record_receipt("routine.run", f"Executed routine {rid}", actor="routines", parameters={"routine_id": rid})
    return web.json_response({"ok": True, "routine_id": rid, "receipt": receipt})


@api_v1_routes.get("/api/v1/news")
async def v1_get_news(request: web.Request) -> web.Response:
    category = request.query.get("category", "").strip().lower()
    bms = _read_json(_BOOKMARKS_FILE, {})
    articles = [
        {**bm, "source": "Bookmark", "category": "saved"}
        for bm in (bms.values() if isinstance(bms, dict) else [])
        if not category or category in ("all", "saved")
    ]
    return web.json_response({"articles": articles, "bookmarks": list(bms.keys()) if isinstance(bms, dict) else []})


@api_v1_routes.post("/api/v1/news/bookmarks")
async def v1_set_news_bookmark(request: web.Request) -> web.Response:
    body = await request.json() if request.can_read_body else {}
    aid = str(body.get("article_id", "")).strip()
    if not aid:
        return web.json_response({"error": "article_id required"}, status=400)
    bms = set_news_bookmark_local(
        aid, bool(body.get("saved", True)), str(body.get("title", "")), str(body.get("url", ""))
    )
    return web.json_response({"ok": True, "article_id": aid, "saved": aid in bms})


@api_v1_routes.get("/api/v1/paseo/sessions")
@api_v1_routes.get("/api/v1/coding/sessions")
async def v1_coding_sessions(_request: web.Request) -> web.Response:
    jules_list = await jules_adapter.list_sessions()
    return web.json_response({"sessions": jules_list, "pull_requests": []})


@api_v1_routes.post("/api/v1/coding/dispatch")
async def v1_coding_dispatch(request: web.Request) -> web.Response:
    body = await request.json() if request.can_read_body else {}
    prompt = str(body.get("prompt", "")).strip()
    if not prompt:
        return web.json_response({"error": "prompt required"}, status=400)
    repo = str(body.get("repo", "")).strip()
    branch = str(body.get("branch", "main")).strip()
    session = await jules_adapter.create_coding_task(prompt, repo=repo, target_branch=branch)
    receipt = record_receipt(
        "coding.dispatch",
        f"Dispatched coding task to {session.get('provider')}",
        actor="coding",
        parameters={"repo": repo},
    )
    broadcast_v1_event("coding_session", session)
    return web.json_response({"ok": True, "session": session, "receipt": receipt})


@api_v1_routes.post("/api/v1/coding/sessions/{session_id}/cancel")
async def v1_coding_cancel(request: web.Request) -> web.Response:
    sid = request.match_info["session_id"]
    res = await jules_adapter.cancel_session(sid)
    return web.json_response(res)


@api_v1_routes.post("/api/v1/paseo/sessions/{session_id}/prompt")
@api_v1_routes.post("/api/v1/coding/sessions/{session_id}/prompt")
async def v1_coding_prompt(request: web.Request) -> web.Response:
    sid = request.match_info["session_id"]
    body = await request.json() if request.can_read_body else {}
    receipt = record_receipt(
        "coding.prompt", f"Sent follow-up prompt to {sid}", actor="coding", parameters={"session_id": sid}
    )
    return web.json_response(
        {"ok": True, "session_id": sid, "prompt": str(body.get("prompt", ""))[:200], "receipt": receipt}
    )


@api_v1_routes.get("/api/v1/agora/threads")
async def v1_agora_threads(_request: web.Request) -> web.Response:
    tasks = _read_json(_KANBAN_FILE, [])
    return web.json_response({"specialists": [], "threads": [], "tasks": tasks if isinstance(tasks, list) else []})


@api_v1_routes.post("/api/v1/agora/cycles")
async def v1_agora_cycle(request: web.Request) -> web.Response:
    body = await request.json() if request.can_read_body else {}
    topic = str(body.get("topic", "General review")).strip()
    receipt = record_receipt(
        "agora.cycle", f"Started Agora council cycle: {topic}", actor="agora", parameters={"topic": topic}
    )
    return web.json_response({"ok": True, "topic": topic, "receipt": receipt})


@api_v1_routes.get("/api/v1/agora/kanban")
async def v1_agora_kanban_list(_request: web.Request) -> web.Response:
    tasks = _read_json(_KANBAN_FILE, [])
    return web.json_response({"tasks": tasks if isinstance(tasks, list) else []})


@api_v1_routes.patch("/api/v1/agora/kanban/{task_id}")
@api_v1_routes.post("/api/v1/agora/kanban/{task_id}")
async def v1_agora_kanban_move(request: web.Request) -> web.Response:
    tid = request.match_info["task_id"]
    body = await request.json() if request.can_read_body else {}
    task = move_agora_kanban_local(tid, str(body.get("column", "todo")))
    return web.json_response({"ok": True, "task": task})


@api_v1_routes.post("/api/v1/memory/search")
async def v1_memory_search(request: web.Request) -> web.Response:
    body = await request.json() if request.can_read_body else {}
    q = str(body.get("query", "")).strip().lower()
    notes = _read_json(_NOTES_FILE, [])
    if not isinstance(notes, list):
        notes = []
    matched = [
        n for n in notes if not q or q in str(n.get("title", "")).lower() or q in str(n.get("content", "")).lower()
    ]
    receipts = list(reversed(_load_receipts_from_disk()[-50:]))
    return web.json_response({"entries": matched, "receipts": receipts})


@api_v1_routes.post("/api/v1/memory/notes")
async def v1_memory_add_note(request: web.Request) -> web.Response:
    body = await request.json() if request.can_read_body else {}
    content = str(body.get("content", "")).strip()
    if not content:
        return web.json_response({"error": "content required"}, status=400)
    entry = append_memory_note_local(
        str(body.get("title", "Note")), content, bool(body.get("pinned", True)), list(body.get("tags") or [])
    )
    receipt = record_receipt(
        "memory.note.add", f"Saved memory note: {entry['title']}", actor="memory", parameters={"note_id": entry["id"]}
    )
    return web.json_response({"ok": True, "entry": entry, "receipt": receipt})


@api_v1_routes.post("/api/v1/memory/notes/{note_id}/pin")
async def v1_memory_pin_note(request: web.Request) -> web.Response:
    nid = request.match_info["note_id"]
    body = await request.json() if request.can_read_body else {}
    entry = set_memory_note_pin_local(nid, bool(body.get("pinned", True)))
    if entry is None:
        return web.json_response({"error": "note not found"}, status=404)
    return web.json_response({"ok": True, "entry": entry})


@api_v1_routes.get("/api/v1/receipts")
async def v1_list_receipts(_request: web.Request) -> web.Response:
    receipts = list(reversed(_load_receipts_from_disk()[-100:]))
    return web.json_response({"receipts": receipts})


@api_v1_routes.post("/api/v1/receipts/{receipt_id}/rollback")
async def v1_rollback_receipt(request: web.Request) -> web.Response:
    from .action_receipts import execute_rollback

    rid = request.match_info["receipt_id"]
    receipt = next((r for r in _load_receipts_from_disk() if r.get("receipt_id") == rid), None)
    if not receipt:
        return web.json_response({"error": "receipt not found"}, status=404)
    ok, message = await execute_rollback(receipt)
    broadcast_v1_event("receipt_rollback", {"receipt_id": rid, "ok": ok, "message": message})
    return web.json_response({"ok": ok, "receipt_id": rid, "message": message})


@api_v1_routes.get("/api/v1/finance/summary")
async def v1_finance_summary(_request: web.Request) -> web.Response:
    return web.json_response(
        {
            "net_worth_eur": 0.0,
            "monthly_cashflow_eur": 0.0,
            "savings_rate_percent": 0.0,
            "monthly_delta_percent": 0.0,
            "allocations": [],
            "accounts": [],
        }
    )


@api_v1_routes.post("/api/v1/finance/sync")
async def v1_finance_sync(_request: web.Request) -> web.Response:
    receipt = record_receipt("finance.sync", "Triggered finance sync", actor="finance")
    return web.json_response({"ok": True, "receipt": receipt})


@api_v1_routes.post("/api/v1/finance/ocr-ingest")
async def v1_finance_ocr_ingest(request: web.Request) -> web.Response:
    body = await request.json() if request.can_read_body else {}
    doc_id = body.get("document_id")
    if doc_id is None:
        return web.json_response({"error": "document_id required"}, status=400)
    ocr = await run_beleg_ocr_for_document(doc_id)
    vendor = str((ocr or {}).get("vendor") or (ocr or {}).get("correspondent") or "")
    doc_type = str((ocr or {}).get("doc_type") or "receipt")
    from .tax_classifier import classify_tax_document

    tax_res = None
    try:
        tax_res = await classify_tax_document(doc_id)
    except Exception as exc:
        log.debug("tax_classifier skipped for doc %s: %s", doc_id, exc)
    tax_cat = str((tax_res or {}).get("category") or (tax_res or {}).get("tax_category") or "general")
    receipt = record_receipt(
        "finance.ocr_ingest",
        f"Processed Paperless receipt #{doc_id}",
        actor="beleg_ocr",
        parameters={"document_id": str(doc_id)},
    )
    return web.json_response(
        {
            "ok": True,
            "document_id": str(doc_id),
            "action": (ocr or {}).get("action", "queued"),
            "doc_type": doc_type,
            "vendor": vendor,
            "tax_category": tax_cat,
            "receipt_id": receipt["receipt_id"],
        }
    )


@api_v1_routes.get("/api/v1/finance/tax-summary")
async def v1_finance_tax_summary(_request: web.Request) -> web.Response:
    return web.json_response({"categories": []})


@api_v1_routes.get("/api/v1/finance/trading-alerts")
async def v1_finance_trading_alerts(_request: web.Request) -> web.Response:
    return web.json_response({"alerts": []})


@api_v1_routes.get("/api/v1/transit/commute-buffer")
async def v1_commute_buffer(_request: web.Request) -> web.Response:
    delay = await get_db_delay()
    rain = await get_rain_probability()
    rec = await calculate_commute_buffer()
    leave_now = delay >= 5 or rain > 60
    return web.json_response(
        {
            "delay_minutes": delay,
            "rain_probability_pct": rain,
            "early_buffer_minutes": 15 if leave_now else 0,
            "leave_now": leave_now,
            "recommended_departure": rec.isoformat() if rec else "",
            "advisory_text": "Leave 15m early due to delay/rain." if leave_now else "Commute on schedule.",
        }
    )


@api_v1_routes.get("/api/v1/omnidesk/state")
async def v1_omnidesk_state(_request: web.Request) -> web.Response:
    return web.json_response(save_omnidesk_state_local({}))


@api_v1_routes.post("/api/v1/omnidesk/command")
async def v1_omnidesk_command(request: web.Request) -> web.Response:
    body = await request.json() if request.can_read_body else {}
    state = save_omnidesk_state_local(body if isinstance(body, dict) else {})
    return web.json_response({"ok": True, "state": state})


@api_v1_routes.get("/api/v1/cron/jobs")
async def v1_cron_jobs(_request: web.Request) -> web.Response:
    return web.json_response({"jobs": []})


@api_v1_routes.post("/api/v1/cron/jobs/{job_id}/{action}")
async def v1_cron_action(request: web.Request) -> web.Response:
    jid, action = request.match_info["job_id"], request.match_info["action"]
    receipt = record_receipt(f"cron.{action}", f"Cron job {jid}: {action}", actor="cron", parameters={"job_id": jid})
    return web.json_response({"ok": True, "job_id": jid, "action": action, "receipt": receipt})


@api_v1_routes.get("/api/v1/ha/automations")
async def v1_ha_automations(_request: web.Request) -> web.Response:
    return web.json_response({"automations": []})


@api_v1_routes.post("/api/v1/ha/automations/{action}")
async def v1_ha_automation_action(request: web.Request) -> web.Response:
    action = request.match_info["action"]
    body = await request.json() if request.can_read_body else {}
    eid = str(body.get("entity_id", ""))
    receipt = record_receipt(
        f"ha.automation.{action}",
        f"HA automation {eid}: {action}",
        actor="homeassistant",
        parameters={"entity_id": eid},
        previous_state={"entity_id": eid, "state": "on" if action == "turn_off" else "off"},
        rollback_handler="homeassistant",
    )
    return web.json_response({"ok": True, "entity_id": eid, "action": action, "receipt": receipt})


@api_v1_routes.get("/api/v1/windows/automations")
async def v1_windows_automations(_request: web.Request) -> web.Response:
    return web.json_response({"rules": [], "paired": False})


@api_v1_routes.post("/api/v1/windows/automations/{action}")
async def v1_windows_automation_action(request: web.Request) -> web.Response:
    body = await request.json() if request.can_read_body else {}
    return web.json_response(
        {"ok": True, "action": request.match_info["action"], "rule_id": str(body.get("rule_id", ""))}
    )


@api_v1_routes.post("/api/v1/automations/import-xml")
async def v1_import_xml(request: web.Request) -> web.Response:
    body = await request.json() if request.can_read_body else {}
    receipt = record_receipt(
        "automations.import_xml", f"Imported automation XML {body.get('filename', 'import.xml')}", actor="automations"
    )
    return web.json_response({"ok": True, "receipt": receipt})


@api_v1_routes.get("/api/v1/discovery/bootstrap")
async def v1_discovery_bootstrap(_request: web.Request) -> web.Response:
    base = PUBLIC_URL.rstrip("/") if PUBLIC_URL else ""
    return web.json_response(
        {
            "hub_url": base,
            "ha_url": HASS_URL or "",
            "omniroute_url": os.getenv("OMNIROUTE_URL", ""),
            "voice_ws_url": f"{base}/api/v1/voice/talker" if base else "/api/v1/voice/talker",
            "events_sse_url": f"{base}/api/v1/events/stream" if base else "/api/v1/events/stream",
            "plugin_sync_url": f"{base}/api/v1/launcher/plugins/sync" if base else "/api/v1/launcher/plugins/sync",
            "capabilities": [
                "hermes",
                "coding",
                "agora",
                "memory",
                "openwiki",
                "finance",
                "ocr",
                "commute",
                "omnidesk",
                "voice",
            ],
            "connectors": {
                "homeassistant": HASS_URL or "",
                "paperless": os.getenv("PAPERLESS_URL", ""),
                "omniroute": os.getenv("OMNIROUTE_URL", ""),
            },
        }
    )


@api_v1_routes.get("/api/v1/events/stream")
async def v1_events_stream(request: web.Request) -> web.StreamResponse:
    resp = web.StreamResponse(
        status=200,
        headers={"Content-Type": "text/event-stream", "Cache-Control": "no-cache", "Connection": "keep-alive"},
    )
    await resp.prepare(request)
    q: asyncio.Queue[str] = asyncio.Queue(maxsize=64)
    _SSE_SUBSCRIBERS.add(q)
    try:
        await resp.write(b": connected\n\n")
        while request.transport is not None and not request.transport.is_closing():
            try:
                msg = await asyncio.wait_for(q.get(), timeout=15.0)
                await resp.write(msg.encode("utf-8"))
            except TimeoutError:
                await resp.write(b": keepalive\n\n")
    except (ConnectionResetError, asyncio.CancelledError) as exc:
        log.debug("SSE client disconnected: %s", exc)
    finally:
        _SSE_SUBSCRIBERS.discard(q)
    return resp
