# SPDX-License-Identifier: GPL-3.0-only
"""REST routes for PG18 pgvector Universal Search personalization & semantic recall."""

from __future__ import annotations

import logging
import re
from typing import Any

from aiohttp import web

from .auth import is_allowed, request_user
from .hermes_mcp_memory import _fetch_query_embedding, redact_text
from .pg_pool import get_pooled_pg
from .search_vector_store import (
    _MAX_RECENTS,
    PG_FALLBACK_EXC,
    cosine,
    ensure_schema,
    load_fallback,
    record_fallback,
    record_pg,
    vector_literal,
)

log = logging.getLogger("hub.search_vector")
search_vector_routes = web.RouteTableDef()

_SAFE_SLUG_RE = re.compile(r"[^a-zA-Z0-9_.:-]+")
_ALLOWED_CONTEXTS = frozenset({"home", "transit", "car", "work", "away", "vacation"})


def _require_auth(request: web.Request) -> str:
    uid = request_user(request)
    if not uid or not is_allowed(uid):
        raise web.HTTPUnauthorized(text="Unauthorized")
    return _clean_slug(str(uid), "default")


def _clean_slug(raw: str, fallback: str = "default") -> str:
    return _SAFE_SLUG_RE.sub("_", str(raw or "").strip().lower()).strip("_")[:64] or fallback


@search_vector_routes.post("/api/v1/search/signals")
async def post_search_signal(request: web.Request) -> web.Response:
    """Ingest a secret-redacted universal search selection into PG18 pgvector (or JSON fallback)."""
    user_id = _require_auth(request)
    try:
        body = await request.json()
    except ValueError, TypeError:
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"ok": False, "error": "invalid_body"}, status=400)

    item_id = str(body.get("item_id") or "").strip()[:180]
    scope_id = _clean_slug(str(body.get("scope_id") or "apps"), "apps")
    title = redact_text(str(body.get("title") or "").strip()[:160])
    subtitle = redact_text(str(body.get("subtitle") or "").strip()[:220])
    query = redact_text(str(body.get("query") or "").strip()[:120])
    hour = max(0, min(23, int(body.get("hour_of_day") or 12)))
    ctx_raw = str(body.get("context_mode") or "home").strip().lower()
    ctx_mode = ctx_raw if ctx_raw in _ALLOWED_CONTEXTS else "home"

    if not item_id or not title:
        return web.json_response({"ok": False, "error": "item_id_and_title_required"}, status=400)

    item_vec = await _fetch_query_embedding(f"{title} {subtitle} {scope_id}".strip())
    q_vec = await _fetch_query_embedding(query) if len(query) >= 2 else None

    backend = "pgvector"
    try:
        ok = record_pg(user_id, item_id, scope_id, title, subtitle, query, hour, ctx_mode, item_vec, q_vec)
        if not ok:
            backend = "json_fallback"
            record_fallback(user_id, item_id, scope_id, title, subtitle, query, hour, ctx_mode, item_vec, q_vec)
    except PG_FALLBACK_EXC as exc:
        log.debug("PG18 search signal fallback to JSON: %s", exc)
        backend = "json_fallback"
        record_fallback(user_id, item_id, scope_id, title, subtitle, query, hour, ctx_mode, item_vec, q_vec)

    return web.json_response({"ok": True, "backend": backend, "item_id": item_id, "context_mode": ctx_mode})


@search_vector_routes.get("/api/v1/search/profile")
async def get_search_profile(request: web.Request) -> web.Response:
    """Export cross-device habit & context profile compatible with UniversalSearchPersonalizer."""
    user_id = _require_auth(request)
    try:
        pg = get_pooled_pg("hermes_memory")
        if pg is not None:
            ensure_schema(pg)
            with pg.cursor() as cur:
                cur.execute(
                    """
                    SELECT item_id, scope_id, count, last_used_ms,
                           prefix_counts_json, time_buckets_json, context_buckets_json
                    FROM search_user_habits WHERE user_id = %s
                    ORDER BY last_used_ms DESC LIMIT 180
                    """,
                    (user_id,),
                )
                rows = cur.fetchall()
                cur.execute("SELECT recents_json FROM search_user_recents WHERE user_id = %s", (user_id,))
                rrow = cur.fetchone()
            records = [
                {
                    "id": r[0],
                    "s": r[1],
                    "c": int(r[2] or 1),
                    "t": int(r[3] or 0),
                    "q": dict(r[4] or {}),
                    "b": dict(r[5] or {}),
                    "ctx": dict(r[6] or {}),
                }
                for r in rows
            ]
            recents = list(rrow[0]) if (rrow and isinstance(rrow[0], list)) else []
            return web.json_response({"ok": True, "backend": "pgvector", "records": records, "recents": recents})
    except PG_FALLBACK_EXC as exc:
        log.debug("PG18 search profile fallback to JSON: %s", exc)

    store = load_fallback()
    user_entry = store["users"].get(user_id, {"records": {}, "recents": []})
    records = [{k: v for k, v in rec.items() if k != "q_vec"} for rec in user_entry.get("records", {}).values()]
    return web.json_response(
        {
            "ok": True,
            "backend": "json_fallback",
            "records": records[:180],
            "recents": list(user_entry.get("recents", []))[:_MAX_RECENTS],
        }
    )


@search_vector_routes.get("/api/v1/search/semantic")
async def get_semantic_search(request: web.Request) -> web.Response:
    """Semantic HNSW recall enforcing 4+ chars (or 2+ chars when explicit=1)."""
    user_id = _require_auth(request)
    q = (request.query.get("q") or "").strip()
    explicit = (request.query.get("explicit") or "0") in ("1", "true", "yes")
    scope = (request.query.get("scope") or "all").strip().lower()
    limit = max(1, min(25, int(request.query.get("limit") or 8)))

    min_len = 2 if explicit else 4
    if len(q) < min_len:
        return web.json_response({"ok": True, "items": [], "gated": True, "min_length": min_len})

    q_vec = await _fetch_query_embedding(q)
    q_lit = vector_literal(q_vec)
    items: list[dict[str, Any]] = []
    backend = "pgvector"

    try:
        pg = get_pooled_pg("hermes_memory")
        if pg is not None:
            ensure_schema(pg)
            with pg.cursor() as cur:
                if q_lit:
                    cur.execute(
                        """
                        SELECT i.item_id, i.scope_id, i.title, i.subtitle,
                               GREATEST(0.0, 1.0 - (i.embedding <=> %s::vector)) AS sim,
                               COALESCE(h.count, 0) AS habit_cnt
                        FROM search_item_vectors i
                        LEFT JOIN search_user_habits h ON h.item_id = i.item_id AND h.user_id = %s
                        WHERE i.embedding IS NOT NULL AND (%s = 'all' OR i.scope_id = %s)
                        ORDER BY i.embedding <=> %s::vector LIMIT %s
                        """,
                        (q_lit, user_id, scope, scope, q_lit, limit),
                    )
                    for r in cur.fetchall():
                        sim = float(r[4] or 0.0)
                        if sim >= 0.20:
                            items.append(
                                {
                                    "id": r[0],
                                    "scope_id": r[1],
                                    "title": r[2],
                                    "subtitle": r[3],
                                    "score": round(min(1.0, sim + min(0.15, int(r[5] or 0) * 0.02)), 4),
                                }
                            )
                else:
                    like = f"%{q}%"
                    cur.execute(
                        """
                        SELECT item_id, scope_id, title, subtitle FROM search_item_vectors
                        WHERE (%s = 'all' OR scope_id = %s) AND (title ILIKE %s OR subtitle ILIKE %s)
                        ORDER BY updated_at DESC LIMIT %s
                        """,
                        (scope, scope, like, like, limit),
                    )
                    for r in cur.fetchall():
                        items.append({"id": r[0], "scope_id": r[1], "title": r[2], "subtitle": r[3], "score": 0.65})
            return web.json_response({"ok": True, "backend": backend, "items": items})
    except PG_FALLBACK_EXC as exc:
        log.debug("PG18 semantic search fallback to JSON: %s", exc)

    backend = "json_fallback"
    store = load_fallback()
    ql = q.lower()
    scored: list[dict[str, Any]] = []
    for meta in store.get("items", {}).values():
        if scope != "all" and meta.get("scope_id") != scope:
            continue
        title, subtitle = str(meta.get("title") or ""), str(meta.get("subtitle") or "")
        score = max(
            cosine(q_vec, meta.get("embedding")) if q_vec else 0.0,
            0.62 if (ql in title.lower() or ql in subtitle.lower()) else 0.0,
        )
        if score >= 0.25:
            scored.append(
                {
                    "id": meta["item_id"],
                    "scope_id": meta.get("scope_id", "all"),
                    "title": title,
                    "subtitle": subtitle,
                    "score": round(score, 4),
                }
            )
    scored.sort(key=lambda x: x["score"], reverse=True)
    return web.json_response({"ok": True, "backend": backend, "items": scored[:limit]})
