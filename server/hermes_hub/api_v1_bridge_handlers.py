"""Auth and live-engine wiring helpers for `api_v1_bridge`."""

from __future__ import annotations

import functools
import json
import logging
import time
from typing import Any

from aiohttp import web

from server.config import get_feature_flags

from .action_receipts import record_receipt
from .agora_routes import _proxy_hermes_agora
from .api_v1_local_store import _read_json
from .auth import is_allowed, request_user
from .automation_engine import execute_flow_on_hub, routine_to_flow
from .finance_engine import _ha_request
from .finance_pg import read_pg_collections, to_float
from .hmas.integrations.jules_adapter import jules_adapter
from .hmas.routes import get_hmas_instances
from .news_engine import build_personalized_news_feed
from .routines_routes import load_all_routines, save_routine
from .scrum_service import get_scrum_store
from .upstream import upstream

log = logging.getLogger("hub.api_v1.handlers")

_NEWS_CATEGORY_MAP: dict[str, tuple[str, str]] = {
    "": ("for_you", ""),
    "all": ("for_you", ""),
    "for_you": ("for_you", ""),
    "headlines": ("headlines", ""),
    "tech": ("tech", ""),
    "finance": ("finance", ""),
    "local": ("local", ""),
    "home": ("local", "smart home"),
}

_TAX_KEYWORDS: tuple[tuple[str, str], ...] = (
    ("arbeitsmittel", "werbungskosten"),
    ("büro", "werbungskosten"),
    ("bahn", "werbungskosten"),
    ("db ", "werbungskosten"),
    ("internet", "werbungskosten"),
    ("versicherung", "versicherung"),
    ("spende", "sonderausgaben"),
    ("handwerker", "35a"),
    ("dividende", "kapital"),
    ("zins", "kapital"),
    ("gehalt", "lohn"),
    ("lohn", "lohn"),
)


def require_bridge_user(request: web.Request) -> str | None:
    """Return authenticated allowed user id, or None when unauthenticated/disallowed."""
    uid = request_user(request)
    if not uid:
        return None
    if uid.startswith("local_") or is_allowed(uid):
        return uid
    return None


def unauthorized_response() -> web.Response:
    return web.json_response({"error": "unauthorized"}, status=401)


def require_bridge_auth(handler: Any) -> Any:
    """Reject unauthenticated/disallowed requests with 401 and store user id on request."""

    @functools.wraps(handler)
    async def _wrapped(request: web.Request) -> web.StreamResponse:
        uid = require_bridge_user(request)
        if not uid:
            return unauthorized_response()
        request["bridge_user_id"] = uid
        return await handler(request)

    return _wrapped


def finance_disabled_response() -> web.Response | None:
    if not get_feature_flags().get("finance", False):
        return web.json_response(
            {"ok": False, "enabled": False, "error": "finance disabled", "feature": "finance"},
            status=503,
        )
    return None


def _upstream_ready() -> bool:
    return bool(upstream.http is not None and not upstream.http.closed)


async def fetch_v1_news(category: str, user_id: str, bookmarks_file: str) -> dict[str, Any]:
    """Fetch categorized live news from `news_engine` and merge saved bookmarks."""
    cat = category.strip().lower()
    raw_bms = _read_json(bookmarks_file, {})
    bms = raw_bms if isinstance(raw_bms, dict) else {}
    bookmark_ids = set(bms.keys())
    bookmark_urls = {str(v.get("url") or "") for v in bms.values() if isinstance(v, dict) and v.get("url")}

    saved_articles = [
        {**bm, "source": str(bm.get("source") or "Bookmark"), "category": "saved", "saved": True}
        for bm in bms.values()
        if isinstance(bm, dict)
    ]
    if cat == "saved":
        return {"articles": saved_articles, "bookmarks": list(bms.keys())}

    mapped_cat, mapped_query = _NEWS_CATEGORY_MAP.get(cat, (cat or "for_you", ""))
    live_articles: list[dict[str, Any]] = []
    try:
        feed = await build_personalized_news_feed(user_id, category=mapped_cat, query=mapped_query)
        raw_articles = feed.get("articles") if isinstance(feed, dict) else []
        if isinstance(raw_articles, list):
            for item in raw_articles:
                if not isinstance(item, dict):
                    continue
                aid = str(item.get("id") or "")
                url = str(item.get("url") or "")
                live_articles.append(
                    {
                        **item,
                        "category": mapped_cat,
                        "saved": aid in bookmark_ids or (bool(url) and url in bookmark_urls),
                    }
                )
    except Exception as exc:
        log.warning("news_engine fetch unavailable for category=%s: %s", cat, exc)

    if cat in ("", "all"):
        seen = {str(a.get("id") or "") for a in live_articles}
        for bm in saved_articles:
            if str(bm.get("id") or "") not in seen:
                live_articles.append(bm)
    return {"articles": live_articles, "bookmarks": list(bms.keys())}


def _decode_json_response(resp: web.Response) -> Any:
    if resp.status >= 400 or not resp.body:
        return None
    try:
        return json.loads(resp.text or "{}")
    except ValueError:
        return None


async def fetch_v1_agora_threads() -> dict[str, Any]:
    """Read Agora projects/workers and Scrum tasks with HMAS fallback."""
    tasks = get_scrum_store().list_tasks(limit=200)
    specialists: list[Any] = []
    threads: list[Any] = []

    if _upstream_ready():
        try:
            proj_resp = await _proxy_hermes_agora("GET", "projects")
            proj_data = _decode_json_response(proj_resp)
            if isinstance(proj_data, dict):
                threads = list(proj_data.get("projects") or proj_data.get("threads") or [])
            elif isinstance(proj_data, list):
                threads = proj_data
            worker_resp = await _proxy_hermes_agora("GET", "workers")
            worker_data = _decode_json_response(worker_resp)
            if isinstance(worker_data, dict):
                specialists = list(worker_data.get("workers") or worker_data.get("specialists") or [])
            elif isinstance(worker_data, list):
                specialists = worker_data
        except Exception as exc:
            log.warning("Agora upstream read failed: %s", exc)

    if not specialists:
        try:
            ceo, _ = get_hmas_instances()
            depts = getattr(ceo, "department_heads", {}) or {}
            specialists = [
                {"id": str(key), "name": str(getattr(dh, "name", key)), "domain": str(getattr(dh, "domain", key))}
                for key, dh in depts.items()
            ]
        except Exception as exc:
            log.debug("HMAS department fallback unavailable: %s", exc)

    return {"specialists": specialists, "threads": threads, "tasks": tasks}


async def trigger_v1_agora_cycle(topic: str, project: str = "") -> dict[str, Any]:
    """Trigger an Agora cycle upstream when available, otherwise record receipt."""
    if project and (len(project) > 128 or not all(c.isalnum() or c in "_.:-" for c in project)):
        return {"ok": False, "error": "invalid project id"}
    delegated = False
    upstream_payload: Any = None
    if _upstream_ready():
        try:
            if project:
                resp = await _proxy_hermes_agora("POST", f"projects/{project}/trigger")
            else:
                resp = await _proxy_hermes_agora("POST", "projects", payload={"topic": topic})
            upstream_payload = _decode_json_response(resp)
            delegated = resp.status < 400
        except Exception as exc:
            log.warning("Agora cycle upstream trigger failed: %s", exc)
    receipt = record_receipt(
        "agora.cycle",
        f"Started Agora council cycle: {topic}",
        actor="agora",
        parameters={"topic": topic, "project": project, "delegated": delegated},
    )
    return {"ok": True, "topic": topic, "delegated": delegated, "upstream": upstream_payload, "receipt": receipt}


async def run_v1_routine(routine_id: str, user_id: str) -> tuple[dict[str, Any], int]:
    """Execute a matching learned routine via `automation_engine` and update hit count."""
    routines = load_all_routines()
    target = next((r for r in routines if str(r.get("playbook_id") or r.get("routine_id")) == routine_id), None)
    if target is None:
        return {"ok": False, "error": "routine not found", "routine_id": routine_id}, 404

    execution: dict[str, Any] | None = None
    exec_error: str | None = None
    try:
        flow = routine_to_flow(target, user_id)
        execution = await execute_flow_on_hub(flow, user_id, trigger_context={"source": "api_v1", "routine_id": routine_id})
    except Exception as exc:
        exec_error = str(exc)
        log.warning("Routine execution failed for %s: %s", routine_id, exc)

    saved = save_routine({**target, "playbook_id": routine_id})
    receipt = record_receipt(
        "routine.run",
        f"Executed routine {routine_id}",
        actor="routines",
        parameters={"routine_id": routine_id, "status": (execution or {}).get("status", "fallback")},
    )
    payload: dict[str, Any] = {
        "ok": exec_error is None,
        "routine_id": routine_id,
        "name": saved.get("name"),
        "execution": execution,
        "receipt": receipt,
    }
    if exec_error is not None:
        payload["error"] = exec_error
    return payload, 200 if exec_error is None else 502


async def fetch_v1_finance_summary() -> dict[str, Any]:
    """Build v1 finance summary from PostgreSQL collections with safe empty fallback."""
    pg = await read_pg_collections()
    snapshots = pg.get("snapshots") or []
    latest = snapshots[-1] if snapshots else {}
    prev = snapshots[-2] if len(snapshots) >= 2 else {}
    net_worth = to_float(latest.get("net_worth"))
    prev_nw = to_float(prev.get("net_worth"))
    delta_pct = round(((net_worth - prev_nw) / prev_nw) * 100.0, 2) if prev_nw else 0.0

    cutoff = time.time() - 30 * 86400
    monthly_cashflow = 0.0
    income_30d = 0.0
    for tx in pg.get("transactions") or []:
        ts_val = to_float(tx.get("tx_date") or tx.get("timestamp"))
        if ts_val and ts_val < cutoff:
            continue
        amt = to_float(tx.get("amount"))
        monthly_cashflow += amt
        if amt > 0:
            income_30d += amt
    savings_rate = round((monthly_cashflow / income_30d) * 100.0, 2) if income_30d > 0 else 0.0

    allocations = [
        {"label": label, "value_eur": round(to_float(latest.get(key)), 2)}
        for label, key in (
            ("Cash", "total_cash"),
            ("ETFs", "etfs_total"),
            ("Stocks", "stocks_total"),
            ("Crypto", "crypto_total"),
        )
        if to_float(latest.get(key)) > 0
    ]
    return {
        "net_worth_eur": round(net_worth, 2),
        "monthly_cashflow_eur": round(monthly_cashflow, 2),
        "savings_rate_percent": savings_rate,
        "monthly_delta_percent": delta_pct,
        "allocations": allocations,
        "accounts": pg.get("accounts") or [],
    }


async def trigger_v1_finance_sync() -> dict[str, Any]:
    """Trigger finance sync in Home Assistant when configured, always logging a receipt."""
    synced = False
    ha_error: str | None = None
    if _upstream_ready():
        resp = await _ha_request("POST", "/services/finance_hub/sync", {})
        synced = bool(resp.get("ok"))
        ha_error = None if synced else str(resp.get("error") or "sync_unavailable")
    else:
        ha_error = "upstream_uninitialized"
    receipt = record_receipt("finance.sync", "Triggered finance sync", actor="finance", parameters={"synced": synced})
    return {"ok": True, "synced": synced, "error": ha_error, "receipt": receipt}


def _infer_tax_category(tx: dict[str, Any]) -> str:
    explicit = str(tx.get("tax_category") or "").strip().lower()
    if explicit:
        return explicit
    haystack = f"{tx.get('description') or ''} {tx.get('merchant') or ''} {tx.get('category') or ''}".lower()
    for needle, cat in _TAX_KEYWORDS:
        if needle in haystack:
            return cat
    return ""


async def fetch_v1_finance_tax_summary() -> dict[str, Any]:
    """Aggregate tax-relevant transaction totals from PostgreSQL."""
    pg = await read_pg_collections()
    grouped: dict[str, dict[str, Any]] = {}
    for tx in pg.get("transactions") or []:
        cat = _infer_tax_category(tx)
        if not cat:
            continue
        bucket = grouped.setdefault(cat, {"category": cat, "count": 0, "total_eur": 0.0})
        bucket["count"] += 1
        bucket["total_eur"] = round(bucket["total_eur"] + abs(to_float(tx.get("amount"))), 2)
    return {"categories": sorted(grouped.values(), key=lambda x: x["category"])}


async def fetch_v1_finance_trading_alerts() -> dict[str, Any]:
    """Expose recent portfolio movements from PostgreSQL as trading alerts."""
    pg = await read_pg_collections()
    alerts = [
        {
            "id": str(m.get("id") or ""),
            "event_type": str(m.get("event_type") or "movement"),
            "entity_id": str(m.get("entity_id") or ""),
            "delta": to_float(m.get("delta")),
            "recorded_at": m.get("recorded_at"),
        }
        for m in (pg.get("movements") or [])
        if isinstance(m, dict)
    ]
    return {"alerts": alerts}


async def forward_v1_coding_prompt(session_id: str, prompt: str) -> dict[str, Any]:
    """Forward follow-up prompt to Jules or Paseo when available alongside receipt logging."""
    forwarded = False
    provider = "receipt_only"
    error: str | None = None

    if _upstream_ready():
        is_jules = session_id in getattr(jules_adapter, "_sessions", {}) and (
            jules_adapter._sessions[session_id].get("provider") == "jules"
        )
        if is_jules and jules_adapter.enabled:
            try:
                await upstream.mcphub_call_tool(
                    "jules",
                    "jules_send_message",
                    {"id": session_id, "prompt": prompt},
                )
                forwarded = True
                provider = "jules"
            except Exception as exc:
                error = str(exc)
                log.warning("Jules prompt forward failed for %s: %s", session_id, exc)
        else:
            try:
                await upstream.paseo("send_agent_prompt", {"agentId": session_id, "prompt": prompt, "background": True})
                forwarded = True
                provider = "paseo"
            except Exception as exc:
                error = str(exc)
                log.warning("Paseo prompt forward failed for %s: %s", session_id, exc)

    receipt = record_receipt(
        "coding.prompt",
        f"Sent follow-up prompt to {session_id}",
        actor="coding",
        parameters={"session_id": session_id, "provider": provider, "forwarded": forwarded},
    )
    return {
        "ok": True,
        "session_id": session_id,
        "prompt": prompt[:200],
        "forwarded": forwarded,
        "provider": provider,
        "error": error,
        "receipt": receipt,
    }
