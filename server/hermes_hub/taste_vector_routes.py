# SPDX-License-Identifier: GPL-3.0-only
"""Cross-platform PG18 `pgvector` taste graph & Shorts library/config sync routes.

Mounts:
- `POST /api/v1/shorts/library/sync`
- `GET  /api/v1/shorts/library/state`
- `POST /api/v1/vector/taste/signal`
- `GET  /api/v1/vector/taste/suggestions`

Uses `mcphub-postgres` (`hermes_memory` DB) when available and falls back cleanly
to atomic UTF-8 JSON storage under `DATA_DIR`. Redacts any accidental secrets before storage.
"""

from __future__ import annotations

import json
import logging
import time
from typing import Any

from aiohttp import web

from server.common.query_params import parse_query_int

from .hermes_mcp_memory import _fetch_query_embedding, redact_text
from .pg_pool import get_pooled_pg
from .shorts_vector_routes import (
    _PG_FALLBACK_EXC,
    _clean_slug,
    _clean_topics,
    _ema_update_vector,
    _load_json_fallback,
    _parse_pg_vector,
    _require_auth,
    _save_json_fallback,
    _vec_to_sql,
)

log = logging.getLogger("hub.taste_vector")
taste_vector_routes = web.RouteTableDef()

_ALLOWED_DOMAINS = frozenset({"music", "video", "shorts", "cinema"})
_TASTE_SCHEMA_READY = False
_LIB_FALLBACK = "shorts_library_fallback.json"
_TASTE_FALLBACK = "unified_taste_fallback.json"


def _ensure_taste_schema(pg: Any) -> None:
    global _TASTE_SCHEMA_READY
    if _TASTE_SCHEMA_READY:
        return
    with pg.cursor() as cur:
        cur.execute("CREATE EXTENSION IF NOT EXISTS vector")
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS shorts_library_state (
                profile_id TEXT PRIMARY KEY,
                liked_json JSONB NOT NULL DEFAULT '[]'::jsonb,
                saved_json JSONB NOT NULL DEFAULT '[]'::jsonb,
                subs_json JSONB NOT NULL DEFAULT '[]'::jsonb,
                feed_config_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
            )
            """
        )
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS unified_taste_vectors (
                profile_id TEXT PRIMARY KEY,
                taste_vec vector(384),
                domain_weights_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                topic_weights_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                signal_count INT NOT NULL DEFAULT 0,
                updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
            )
            """
        )
        cur.execute(
            """
            CREATE INDEX IF NOT EXISTS idx_unified_taste_vectors_hnsw
            ON unified_taste_vectors USING hnsw (taste_vec vector_cosine_ops)
            """
        )
    _TASTE_SCHEMA_READY = True


def _clean_str_list(raw: Any, cap: int = 500) -> list[str]:
    if not isinstance(raw, list):
        return []
    seen: list[str] = []
    for item in raw:
        val = str(item or "").strip()[:120]
        if val and val not in seen:
            seen.append(val)
        if len(seen) >= cap:
            break
    return seen


def _decode_json_field(raw: Any, default: Any) -> Any:
    if isinstance(raw, str):
        try:
            return json.loads(raw)
        except ValueError:
            return default
    return raw if raw is not None else default


@taste_vector_routes.post("/api/v1/shorts/library/sync")
async def sync_shorts_library(request: web.Request) -> web.Response:
    """Persist synced Shorts likes, bookmarks, subscribed creators, and feed mix config."""
    auth_uid = _require_auth(request)
    try:
        body = await request.json()
    except (ValueError, UnicodeDecodeError):
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"ok": False, "error": "json_object_required"}, status=400)
    profile_id = _clean_slug(str(body.get("profile_id") or auth_uid), auth_uid)
    liked = _clean_str_list(body.get("liked_ids"), 1000)
    saved = _clean_str_list(body.get("saved_ids"), 1000)
    subs = _clean_str_list(body.get("subscribed_creators"), 500)
    feed_config = body.get("feed_config") if isinstance(body.get("feed_config"), dict) else {}
    now_ms = int(time.time() * 1000)

    pg = get_pooled_pg("hermes_memory")
    if pg is not None:
        try:
            _ensure_taste_schema(pg)
            with pg.cursor() as cur:
                cur.execute(
                    """
                    INSERT INTO shorts_library_state
                        (profile_id, liked_json, saved_json, subs_json, feed_config_json, updated_at)
                    VALUES (%s, %s::jsonb, %s::jsonb, %s::jsonb, %s::jsonb, NOW())
                    ON CONFLICT (profile_id) DO UPDATE SET
                        liked_json = EXCLUDED.liked_json,
                        saved_json = EXCLUDED.saved_json,
                        subs_json = EXCLUDED.subs_json,
                        feed_config_json = EXCLUDED.feed_config_json,
                        updated_at = NOW()
                    """,
                    (
                        profile_id,
                        json.dumps(liked, ensure_ascii=False),
                        json.dumps(saved, ensure_ascii=False),
                        json.dumps(subs, ensure_ascii=False),
                        json.dumps(feed_config, ensure_ascii=False),
                    ),
                )
            return web.json_response({"ok": True, "backend": "pg18", "updated_at_ms": now_ms})
        except _PG_FALLBACK_EXC as exc:
            log.warning("PG18 shorts library sync failed (JSON fallback): %s", exc)

    store = _load_json_fallback(_LIB_FALLBACK)
    store[profile_id] = {
        "liked_ids": liked,
        "saved_ids": saved,
        "subscribed_creators": subs,
        "feed_config": feed_config,
        "updated_at_ms": now_ms,
    }
    _save_json_fallback(_LIB_FALLBACK, store)
    return web.json_response({"ok": True, "backend": "json_fallback", "updated_at_ms": now_ms})


@taste_vector_routes.get("/api/v1/shorts/library/state")
async def get_shorts_library(request: web.Request) -> web.Response:
    """Read synced Shorts likes, bookmarks, creator subscriptions, and feed mix config."""
    auth_uid = _require_auth(request)
    profile_id = _clean_slug(request.query.get("profile_id") or auth_uid, auth_uid)
    pg = get_pooled_pg("hermes_memory")
    if pg is not None:
        try:
            _ensure_taste_schema(pg)
            with pg.cursor() as cur:
                cur.execute(
                    "SELECT liked_json, saved_json, subs_json, feed_config_json FROM shorts_library_state WHERE profile_id = %s",
                    (profile_id,),
                )
                rows = cur.fetchall()
            if rows:
                return web.json_response(
                    {
                        "ok": True,
                        "backend": "pg18",
                        "liked_ids": _decode_json_field(rows[0][0], []),
                        "saved_ids": _decode_json_field(rows[0][1], []),
                        "subscribed_creators": _decode_json_field(rows[0][2], []),
                        "feed_config": _decode_json_field(rows[0][3], {}),
                    }
                )
        except _PG_FALLBACK_EXC as exc:
            log.debug("PG18 shorts library read fallback: %s", exc)

    entry = _load_json_fallback(_LIB_FALLBACK).get(profile_id, {})
    return web.json_response(
        {
            "ok": True,
            "backend": "json_fallback",
            "liked_ids": entry.get("liked_ids", []),
            "saved_ids": entry.get("saved_ids", []),
            "subscribed_creators": entry.get("subscribed_creators", []),
            "feed_config": entry.get("feed_config", {}),
        }
    )


@taste_vector_routes.post("/api/v1/vector/taste/signal")
async def ingest_taste_signal(request: web.Request) -> web.Response:
    """Ingest a cross-platform taste signal (music/video/shorts/cinema) into `unified_taste_vectors`."""
    auth_uid = _require_auth(request)
    try:
        body = await request.json()
    except (ValueError, UnicodeDecodeError):
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"ok": False, "error": "json_object_required"}, status=400)
    profile_id = _clean_slug(str(body.get("profile_id") or auth_uid), auth_uid)
    domain = str(body.get("domain") or "shorts").strip().lower()
    if domain not in _ALLOWED_DOMAINS:
        raise web.HTTPBadRequest(text="Unsupported taste domain")

    raw_title = str(body.get("title") or "")[:200]
    title = redact_text(raw_title)
    clean_title_for_topics = title.replace("[REDACTED_SECRET]", " ").replace("[REDACTED]", " ")
    tags = [t for t in _clean_topics(body.get("tags"), clean_title_for_topics) if t not in {"redacted", "redacted_secret"}]
    weight = max(-2.5, min(2.5, float(body.get("weight") or 0.5)))
    embed_text = redact_text(f"{domain} {title} {' '.join(tags)}").strip()
    item_vec = await _fetch_query_embedding(embed_text) if embed_text else None

    pg = get_pooled_pg("hermes_memory")
    if pg is not None:
        try:
            _ensure_taste_schema(pg)
            with pg.cursor() as cur:
                cur.execute(
                    "SELECT taste_vec, domain_weights_json, topic_weights_json, signal_count FROM unified_taste_vectors WHERE profile_id = %s",
                    (profile_id,),
                )
                rows = cur.fetchall()
            if rows:
                cur_vec = _parse_pg_vector(rows[0][0])
                dom_w = _decode_json_field(rows[0][1], {})
                top_w = _decode_json_field(rows[0][2], {})
                sig_count = int(rows[0][3] or 0)
            else:
                cur_vec, dom_w, top_w, sig_count = None, {}, {}, 0

            next_vec = _ema_update_vector(cur_vec, item_vec, weight) if item_vec else cur_vec
            dom_w[domain] = round(float(dom_w.get(domain, 0.0)) + abs(weight), 4)
            for tag in tags:
                top_w[tag] = round(max(-10.0, min(25.0, float(top_w.get(tag, 0.0)) + weight)), 4)
            sig_count += 1

            with pg.cursor() as cur:
                cur.execute(
                    """
                    INSERT INTO unified_taste_vectors
                        (profile_id, taste_vec, domain_weights_json, topic_weights_json, signal_count, updated_at)
                    VALUES (%s, %s::vector, %s::jsonb, %s::jsonb, %s, NOW())
                    ON CONFLICT (profile_id) DO UPDATE SET
                        taste_vec = COALESCE(EXCLUDED.taste_vec, unified_taste_vectors.taste_vec),
                        domain_weights_json = EXCLUDED.domain_weights_json,
                        topic_weights_json = EXCLUDED.topic_weights_json,
                        signal_count = EXCLUDED.signal_count,
                        updated_at = NOW()
                    """,
                    (
                        profile_id,
                        _vec_to_sql(next_vec),
                        json.dumps(dom_w, ensure_ascii=False),
                        json.dumps(top_w, ensure_ascii=False),
                        sig_count,
                    ),
                )
            return web.json_response({"ok": True, "backend": "pg18_pgvector", "embedded": item_vec is not None, "signal_count": sig_count})
        except _PG_FALLBACK_EXC as exc:
            log.warning("PG18 unified taste update failed (JSON fallback): %s", exc)

    store = _load_json_fallback(_TASTE_FALLBACK)
    entry = store.get(profile_id, {"domain_weights": {}, "topic_weights": {}, "signal_count": 0})
    dom_w = entry.setdefault("domain_weights", {})
    top_w = entry.setdefault("topic_weights", {})
    dom_w[domain] = round(float(dom_w.get(domain, 0.0)) + abs(weight), 4)
    for tag in tags:
        top_w[tag] = round(max(-10.0, min(25.0, float(top_w.get(tag, 0.0)) + weight)), 4)
    entry["signal_count"] = int(entry.get("signal_count", 0)) + 1
    store[profile_id] = entry
    _save_json_fallback(_TASTE_FALLBACK, store)
    return web.json_response({"ok": True, "backend": "json_fallback", "embedded": False, "signal_count": entry["signal_count"]})


@taste_vector_routes.get("/api/v1/vector/taste/suggestions")
async def get_taste_suggestions(request: web.Request) -> web.Response:
    """Return top positive cross-platform topic seeds and domain affinity weights."""
    auth_uid = _require_auth(request)
    profile_id = _clean_slug(request.query.get("profile_id") or auth_uid, auth_uid)
    limit = parse_query_int(request.query, "limit", 10, min_value=1, max_value=50)
    dom_w: dict[str, Any] = {}
    top_w: dict[str, Any] = {}
    backend = "json_fallback"

    pg = get_pooled_pg("hermes_memory")
    if pg is not None:
        try:
            _ensure_taste_schema(pg)
            with pg.cursor() as cur:
                cur.execute(
                    "SELECT domain_weights_json, topic_weights_json FROM unified_taste_vectors WHERE profile_id = %s",
                    (profile_id,),
                )
                rows = cur.fetchall()
            if rows:
                dom_w = _decode_json_field(rows[0][0], {})
                top_w = _decode_json_field(rows[0][1], {})
                backend = "pg18_pgvector"
        except _PG_FALLBACK_EXC as exc:
            log.debug("PG18 unified taste read fallback: %s", exc)

    if not top_w and backend != "pg18_pgvector":
        entry = _load_json_fallback(_TASTE_FALLBACK).get(profile_id, {})
        dom_w = entry.get("domain_weights", {})
        top_w = entry.get("topic_weights", {})

    ranked = sorted(
        ((str(k), float(v)) for k, v in top_w.items() if float(v) > 0.0),
        key=lambda pair: pair[1],
        reverse=True,
    )
    suggestions = [k for k, _ in ranked[:limit]]
    return web.json_response({"ok": True, "backend": backend, "suggestions": suggestions, "domain_weights": dom_w})
