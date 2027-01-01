"""Canonical `/api/v1/*` bridge uniting all kept former Jarvis capabilities natively."""

from __future__ import annotations

import asyncio
import json
import logging
import os
from typing import Any

from aiohttp import web

from .action_receipts import _load_receipts_from_disk, record_receipt
from .api_v1_bridge_handlers import (
    fetch_v1_agora_threads,
    fetch_v1_finance_summary,
    fetch_v1_finance_tax_summary,
    fetch_v1_finance_trading_alerts,
    fetch_v1_news,
    finance_disabled_response,
    forward_v1_coding_prompt,
    require_bridge_auth,
    run_v1_routine,
    trigger_v1_agora_cycle,
    trigger_v1_finance_sync,
)
from .api_v1_local_store import (
    _BOOKMARKS_FILE,
    _NOTES_FILE,
    _SSE_SUBSCRIBERS,
    _read_json,
    append_memory_note_local,
    broadcast_v1_event,
    execute_fleet_service_action,
    fetch_coding_agents_live,
    fetch_cron_jobs_live,
    fetch_fleet_status_live,
    fetch_ha_automations_live,
    import_automation_xml_local,
    load_omnidesk_state_local,
    load_timers_local,
    save_omnidesk_state_local,
    set_memory_note_pin_local,
    set_news_bookmark_local,
)
from .beleg_ocr_bridge import run_beleg_ocr_for_document
from .config import HASS_URL, PUBLIC_URL
from .hmas.integrations.jules_adapter import jules_adapter
from .jarvis_commute_buffer import calculate_commute_buffer, get_db_delay, get_rain_probability

log = logging.getLogger("hub.api_v1")
api_v1_routes = web.RouteTableDef()


async def _read_json_dict(request: web.Request) -> dict[str, Any]:
    if not request.can_read_body:
        return {}
    try:
        body = await request.json()
    except (ValueError, UnicodeDecodeError) as exc:
        raise web.HTTPBadRequest(text=json.dumps({"error": "invalid json"}), content_type="application/json") from exc
    if not isinstance(body, dict):
        raise web.HTTPBadRequest(text=json.dumps({"error": "json object required"}), content_type="application/json")
    return body


@api_v1_routes.get("/api/v1/fleet/status")
@require_bridge_auth
async def v1_fleet_status(_request: web.Request) -> web.Response:
    return web.json_response(await fetch_fleet_status_live())


@api_v1_routes.post("/api/v1/fleet/services/{service_id}/{action}")
@require_bridge_auth
async def v1_fleet_service_action(request: web.Request) -> web.Response:
    sid, action = request.match_info["service_id"], request.match_info["action"]
    ok, status, res = await execute_fleet_service_action(sid, action)
    if not ok:
        return web.json_response({"ok": False, "service_id": sid, "action": action, "error": res}, status=status)
    receipt = record_receipt(f"fleet.{action}", f"Fleet {action} executed for {sid}", actor="fleet", parameters={"service_id": sid}, rollback_handler="komodo")
    broadcast_v1_event("fleet_action", {"service_id": sid, "action": action, "receipt": receipt})
    return web.json_response({"ok": True, "service_id": sid, "action": action, "result": res, "receipt": receipt})


@api_v1_routes.get("/api/agy/overview")
@api_v1_routes.get("/api/v1/agy/overview")
@require_bridge_auth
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
@require_bridge_auth
async def v1_get_routines(_request: web.Request) -> web.Response:
    from .routines_routes import load_all_routines

    try:
        routines = load_all_routines()
    except Exception as exc:
        log.warning("load_all_routines unavailable: %s", exc)
        routines = []
    return web.json_response({"routines": routines, "timers": load_timers_local()})


@api_v1_routes.post("/api/v1/routines/{routine_id}/run")
@require_bridge_auth
async def v1_run_routine(request: web.Request) -> web.Response:
    uid = str(request["bridge_user_id"])
    payload, status = await run_v1_routine(request.match_info["routine_id"], uid)
    return web.json_response(payload, status=status)


@api_v1_routes.get("/api/v1/news")
@require_bridge_auth
async def v1_get_news(request: web.Request) -> web.Response:
    uid = str(request["bridge_user_id"])
    return web.json_response(await fetch_v1_news(request.query.get("category", ""), uid, _BOOKMARKS_FILE))


@api_v1_routes.post("/api/v1/news/bookmarks")
@require_bridge_auth
async def v1_set_news_bookmark(request: web.Request) -> web.Response:
    body = await _read_json_dict(request)
    aid = str(body.get("article_id", "")).strip()
    if not aid:
        return web.json_response({"error": "article_id required"}, status=400)
    bms = set_news_bookmark_local(
        aid, bool(body.get("saved", True)), str(body.get("title", "")), str(body.get("url", ""))
    )
    return web.json_response({"ok": True, "article_id": aid, "saved": aid in bms})


@api_v1_routes.get("/api/v1/paseo/sessions")
@api_v1_routes.get("/api/v1/coding/sessions")
@require_bridge_auth
async def v1_coding_sessions(_request: web.Request) -> web.Response:
    jules_list = await jules_adapter.list_sessions()
    paseo_agents = await fetch_coding_agents_live()
    return web.json_response({"sessions": [*jules_list, *paseo_agents], "pull_requests": []})


@api_v1_routes.post("/api/v1/coding/dispatch")
@require_bridge_auth
async def v1_coding_dispatch(request: web.Request) -> web.Response:
    body = await _read_json_dict(request)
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
@require_bridge_auth
async def v1_coding_cancel(request: web.Request) -> web.Response:
    return web.json_response(await jules_adapter.cancel_session(request.match_info["session_id"]))


@api_v1_routes.post("/api/v1/paseo/sessions/{session_id}/prompt")
@api_v1_routes.post("/api/v1/coding/sessions/{session_id}/prompt")
@require_bridge_auth
async def v1_coding_prompt(request: web.Request) -> web.Response:
    body = await _read_json_dict(request)
    res = await forward_v1_coding_prompt(request.match_info["session_id"], str(body.get("prompt", "")))
    return web.json_response(res)


@api_v1_routes.get("/api/v1/agora/threads")
@require_bridge_auth
async def v1_agora_threads(_request: web.Request) -> web.Response:
    return web.json_response(await fetch_v1_agora_threads())


@api_v1_routes.post("/api/v1/agora/cycles")
@require_bridge_auth
async def v1_agora_cycle(request: web.Request) -> web.Response:
    body = await _read_json_dict(request)
    topic = str(body.get("topic", "General review")).strip()
    project = str(body.get("project", "")).strip()
    return web.json_response(await trigger_v1_agora_cycle(topic, project=project))


@api_v1_routes.post("/api/v1/memory/search")
@require_bridge_auth
async def v1_memory_search(request: web.Request) -> web.Response:
    body = await _read_json_dict(request)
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
@require_bridge_auth
async def v1_memory_add_note(request: web.Request) -> web.Response:
    body = await _read_json_dict(request)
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
@require_bridge_auth
async def v1_memory_pin_note(request: web.Request) -> web.Response:
    nid = request.match_info["note_id"]
    body = await _read_json_dict(request)
    entry = set_memory_note_pin_local(nid, bool(body.get("pinned", True)))
    if entry is None:
        return web.json_response({"error": "note not found"}, status=404)
    return web.json_response({"ok": True, "entry": entry})


@api_v1_routes.get("/api/v1/receipts")
@require_bridge_auth
async def v1_list_receipts(_request: web.Request) -> web.Response:
    return web.json_response({"receipts": list(reversed(_load_receipts_from_disk()[-100:]))})


@api_v1_routes.post("/api/v1/receipts/{receipt_id}/rollback")
@require_bridge_auth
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
@require_bridge_auth
async def v1_finance_summary(_request: web.Request) -> web.Response:
    if (disabled := finance_disabled_response()) is not None:
        return disabled
    return web.json_response(await fetch_v1_finance_summary())


@api_v1_routes.post("/api/v1/finance/sync")
@require_bridge_auth
async def v1_finance_sync(_request: web.Request) -> web.Response:
    if (disabled := finance_disabled_response()) is not None:
        return disabled
    return web.json_response(await trigger_v1_finance_sync())


@api_v1_routes.post("/api/v1/finance/ocr-ingest")
@require_bridge_auth
async def v1_finance_ocr_ingest(request: web.Request) -> web.Response:
    if (disabled := finance_disabled_response()) is not None:
        return disabled
    body = await _read_json_dict(request)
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
@require_bridge_auth
async def v1_finance_tax_summary(_request: web.Request) -> web.Response:
    if (disabled := finance_disabled_response()) is not None:
        return disabled
    return web.json_response(await fetch_v1_finance_tax_summary())


@api_v1_routes.get("/api/v1/finance/trading-alerts")
@require_bridge_auth
async def v1_finance_trading_alerts(_request: web.Request) -> web.Response:
    if (disabled := finance_disabled_response()) is not None:
        return disabled
    return web.json_response(await fetch_v1_finance_trading_alerts())


@api_v1_routes.get("/api/v1/transit/commute-buffer")
@require_bridge_auth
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
@require_bridge_auth
async def v1_omnidesk_state(_request: web.Request) -> web.Response:
    return web.json_response(load_omnidesk_state_local())


@api_v1_routes.post("/api/v1/omnidesk/command")
@require_bridge_auth
async def v1_omnidesk_command(request: web.Request) -> web.Response:
    body = await _read_json_dict(request)
    state = save_omnidesk_state_local(body if isinstance(body, dict) else {})
    return web.json_response({"ok": True, "state": state})


@api_v1_routes.get("/api/v1/cron/jobs")
@require_bridge_auth
async def v1_cron_jobs(_request: web.Request) -> web.Response:
    return web.json_response({"jobs": await fetch_cron_jobs_live()})


@api_v1_routes.post("/api/v1/cron/jobs/{job_id}/{action}")
@require_bridge_auth
async def v1_cron_action(request: web.Request) -> web.Response:
    from .upstream import upstream

    jid, action = request.match_info["job_id"].strip(), request.match_info["action"].strip().lower()
    if not jid or len(jid) > 128 or not all(c.isalnum() or c in "_.:-" for c in jid) or action not in ("run", "pause", "resume"):
        return web.json_response({"ok": False, "error": "invalid job_id or action"}, status=400)
    try:
        res = await upstream.hermes("POST", f"/api/jobs/{jid}/{action}", {})
    except Exception as exc:
        return web.json_response({"ok": False, "error": str(exc)}, status=502)
    receipt = record_receipt(f"cron.{action}", f"Cron job {jid}: {action}", actor="cron", parameters={"job_id": jid})
    return web.json_response({"ok": True, "job_id": jid, "action": action, "result": res, "receipt": receipt})


@api_v1_routes.get("/api/v1/ha/automations")
@require_bridge_auth
async def v1_ha_automations(_request: web.Request) -> web.Response:
    return web.json_response({"automations": await fetch_ha_automations_live()})


@api_v1_routes.post("/api/v1/ha/automations/{action}")
@require_bridge_auth
async def v1_ha_automation_action(request: web.Request) -> web.Response:
    from .smart_home import call_ha_mcp_service

    action = request.match_info["action"]
    body = await _read_json_dict(request)
    eid = str(body.get("entity_id", "")).strip()
    if not eid.startswith("automation."):
        return web.json_response({"ok": False, "error": "invalid_entity_id"}, status=400)
    res = await call_ha_mcp_service("automation", action, eid)
    if res is None:
        return web.json_response({"ok": False, "error": "ha_service_failed"}, status=502)
    receipt = record_receipt(f"ha.automation.{action}", f"HA automation {eid}: {action}", actor="homeassistant", parameters={"entity_id": eid}, rollback_handler="homeassistant")
    return web.json_response({"ok": True, "entity_id": eid, "action": action, "receipt": receipt})


@api_v1_routes.get("/api/v1/windows/automations")
@require_bridge_auth
async def v1_windows_automations(_request: web.Request) -> web.Response:
    return web.json_response({"rules": [], "paired": False})


@api_v1_routes.post("/api/v1/windows/automations/{action}")
@require_bridge_auth
async def v1_windows_automation_action(request: web.Request) -> web.Response:
    body = await _read_json_dict(request)
    return web.json_response({"ok": False, "error": "windows_automations_not_implemented", "action": request.match_info["action"], "rule_id": str(body.get("rule_id", ""))}, status=501)


@api_v1_routes.post("/api/v1/automations/import-xml")
@require_bridge_auth
async def v1_import_xml(request: web.Request) -> web.Response:
    body = await _read_json_dict(request)
    xml_text = str(body.get("xml") or body.get("content") or "").strip()
    if not xml_text:
        return web.json_response({"ok": False, "error": "xml_required"}, status=400)
    filename = str(body.get("filename") or "import.xml")
    try:
        flow = import_automation_xml_local(xml_text, str(request["bridge_user_id"]), filename)
    except Exception as exc:
        return web.json_response({"ok": False, "error": f"invalid_xml: {exc}"}, status=400)
    receipt = record_receipt("automations.import_xml", f"Imported automation XML {filename}", actor="automations")
    return web.json_response({"ok": True, "flow": flow, "receipt": receipt})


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
            "plugin_sync_url": f"{base}/api/v1/plugins/sync" if base else "/api/v1/plugins/sync",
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
@require_bridge_auth
async def v1_events_stream(request: web.Request) -> web.StreamResponse:
    from server.common.aiohttp_bridge import create_stream_response

    resp = create_stream_response(
        request,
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
