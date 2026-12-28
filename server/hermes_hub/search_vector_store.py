# SPDX-License-Identifier: GPL-3.0-only
"""Storage & schema helpers for PG18 pgvector Universal Search personalization.

Reuses the existing `mcphub-postgres` (`hermes_memory` DB) Docker container on Oracle VM
via `get_pooled_pg("hermes_memory")`, with atomic UTF-8 JSON fallback under `DATA_DIR`.
"""

from __future__ import annotations

import json
import logging
import math
import os
import time
from pathlib import Path
from typing import Any

from .pg_pool import get_pooled_pg

log = logging.getLogger("hub.search_vector")

_DIM = 384
_MAX_RECENTS = 10
_SCHEMA_READY = False
PG_FALLBACK_EXC = (OSError, RuntimeError, ValueError, TypeError, KeyError)


def fallback_path() -> Path:
    data_dir = Path(os.getenv("DATA_DIR", "/data"))
    data_dir.mkdir(parents=True, exist_ok=True)
    return data_dir / "search_personalization_fallback.json"


def load_fallback() -> dict[str, Any]:
    path = fallback_path()
    if not path.exists():
        return {"users": {}, "items": {}}
    try:
        loaded = json.loads(path.read_text(encoding="utf-8"))
        if isinstance(loaded, dict):
            loaded.setdefault("users", {})
            loaded.setdefault("items", {})
            return loaded
    except (OSError, ValueError) as exc:
        log.debug("Search fallback read failed: %s", exc)
    return {"users": {}, "items": {}}


def save_fallback(payload: dict[str, Any]) -> None:
    path = fallback_path()
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
    tmp.replace(path)


def l2_normalize(vec: list[float]) -> list[float]:
    norm_sq = sum(x * x for x in vec)
    if norm_sq <= 1e-12:
        return vec
    inv = 1.0 / math.sqrt(norm_sq)
    return [round(x * inv, 6) for x in vec]


def ema_update_vector(current: list[float] | None, q_vec: list[float], lr: float = 0.30) -> list[float]:
    if not current or len(current) != len(q_vec):
        return l2_normalize(list(q_vec))
    keep = 1.0 - max(0.05, min(1.0, lr))
    return l2_normalize([(c * keep) + (v * lr) for c, v in zip(current, q_vec, strict=False)])


def cosine(a: list[float] | None, b: list[float] | None) -> float:
    if not a or not b or len(a) != len(b):
        return 0.0
    dot = sum(x * y for x, y in zip(a, b, strict=False))
    na = math.sqrt(sum(x * x for x in a))
    nb = math.sqrt(sum(y * y for y in b))
    if na <= 1e-12 or nb <= 1e-12:
        return 0.0
    return max(0.0, min(1.0, dot / (na * nb)))


def bucket_from_hour(hour: int) -> str:
    if 5 <= hour <= 10:
        return "MORNING"
    if 11 <= hour <= 16:
        return "DAY"
    if 17 <= hour <= 22:
        return "EVENING"
    return "NIGHT"


def parse_pg_vector(raw: Any) -> list[float] | None:
    if isinstance(raw, list):
        return [float(x) for x in raw] if len(raw) == _DIM else None
    text = str(raw or "").strip()
    if not (text.startswith("[") and text.endswith("]")):
        return None
    try:
        vals = [float(p) for p in text[1:-1].split(",") if p.strip()]
        return vals if len(vals) == _DIM else None
    except ValueError:
        return None


def vector_literal(vec: list[float] | None) -> str | None:
    if not vec or len(vec) != _DIM:
        return None
    return "[" + ",".join(f"{x:.6f}" for x in vec) + "]"


def ensure_schema(pg: Any) -> None:
    global _SCHEMA_READY
    if _SCHEMA_READY:
        return
    with pg.cursor() as cur:
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS search_item_vectors (
                item_id TEXT PRIMARY KEY,
                scope_id TEXT NOT NULL,
                title TEXT NOT NULL,
                subtitle TEXT NOT NULL DEFAULT '',
                metadata_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                embedding vector(384),
                updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
            )
            """
        )
        cur.execute(
            """
            CREATE INDEX IF NOT EXISTS idx_search_item_vectors_hnsw
            ON search_item_vectors USING hnsw (embedding vector_cosine_ops)
            """
        )
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS search_user_habits (
                user_id TEXT NOT NULL,
                item_id TEXT NOT NULL,
                scope_id TEXT NOT NULL,
                count INT NOT NULL DEFAULT 1,
                last_used_ms BIGINT NOT NULL,
                prefix_counts_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                time_buckets_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                context_buckets_json JSONB NOT NULL DEFAULT '{}'::jsonb,
                query_embedding vector(384),
                updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                PRIMARY KEY (user_id, item_id)
            )
            """
        )
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS search_user_recents (
                user_id TEXT PRIMARY KEY,
                recents_json JSONB NOT NULL DEFAULT '[]'::jsonb,
                updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
            )
            """
        )
    pg.commit()
    _SCHEMA_READY = True


def record_fallback(
    user_id: str,
    item_id: str,
    scope_id: str,
    title: str,
    subtitle: str,
    query: str,
    hour: int,
    ctx_mode: str,
    item_vec: list[float] | None,
    q_vec: list[float] | None,
) -> None:
    store = load_fallback()
    now_ms = int(time.time() * 1000)
    store["items"][item_id] = {
        "item_id": item_id,
        "scope_id": scope_id,
        "title": title,
        "subtitle": subtitle,
        "embedding": item_vec,
        "updated_ms": now_ms,
    }
    user_entry = store["users"].setdefault(user_id, {"records": {}, "recents": []})
    rec = user_entry["records"].setdefault(
        item_id,
        {"id": item_id, "s": scope_id, "c": 0, "t": now_ms, "q": {}, "b": {}, "ctx": {}},
    )
    rec["s"] = scope_id
    rec["c"] = int(rec.get("c", 0)) + 1
    rec["t"] = now_ms
    prefix = query.strip().lower()[:12]
    if len(prefix) >= 2:
        rec["q"][prefix] = int(rec["q"].get(prefix, 0)) + 1
    bucket = bucket_from_hour(hour)
    rec["b"][bucket] = int(rec["b"].get(bucket, 0)) + 1
    rec["ctx"][ctx_mode] = int(rec["ctx"].get(ctx_mode, 0)) + 1
    if q_vec:
        rec["q_vec"] = ema_update_vector(rec.get("q_vec"), q_vec)
    cleaned_q = query.strip()
    if len(cleaned_q) >= 2:
        recents = [r for r in user_entry["recents"] if str(r).lower() != cleaned_q.lower()]
        recents.insert(0, cleaned_q)
        user_entry["recents"] = recents[:_MAX_RECENTS]
    save_fallback(store)


def record_pg(
    user_id: str,
    item_id: str,
    scope_id: str,
    title: str,
    subtitle: str,
    query: str,
    hour: int,
    ctx_mode: str,
    item_vec: list[float] | None,
    q_vec: list[float] | None,
) -> bool:
    pg = get_pooled_pg("hermes_memory")
    if pg is None:
        return False
    ensure_schema(pg)
    now_ms = int(time.time() * 1000)
    prefix = query.strip().lower()[:12]
    bucket = bucket_from_hour(hour)
    with pg.cursor() as cur:
        cur.execute(
            """
            INSERT INTO search_item_vectors (item_id, scope_id, title, subtitle, embedding, updated_at)
            VALUES (%s, %s, %s, %s, %s::vector, NOW())
            ON CONFLICT (item_id) DO UPDATE SET
                scope_id = EXCLUDED.scope_id, title = EXCLUDED.title, subtitle = EXCLUDED.subtitle,
                embedding = COALESCE(EXCLUDED.embedding, search_item_vectors.embedding), updated_at = NOW()
            """,
            (item_id, scope_id, title, subtitle, vector_literal(item_vec)),
        )
        cur.execute(
            """
            SELECT count, prefix_counts_json, time_buckets_json, context_buckets_json, query_embedding::text
            FROM search_user_habits WHERE user_id = %s AND item_id = %s
            """,
            (user_id, item_id),
        )
        row = cur.fetchone()
        if row:
            cnt, p_json, b_json, c_json, qe_txt = row
            prefixes, buckets, contexts = dict(p_json or {}), dict(b_json or {}), dict(c_json or {})
            next_cnt = int(cnt or 0) + 1
            prev_vec = parse_pg_vector(qe_txt)
        else:
            prefixes, buckets, contexts, next_cnt, prev_vec = {}, {}, {}, 1, None
        if len(prefix) >= 2:
            prefixes[prefix] = int(prefixes.get(prefix, 0)) + 1
        buckets[bucket] = int(buckets.get(bucket, 0)) + 1
        contexts[ctx_mode] = int(contexts.get(ctx_mode, 0)) + 1
        next_vec = ema_update_vector(prev_vec, q_vec) if q_vec else prev_vec
        cur.execute(
            """
            INSERT INTO search_user_habits
                (user_id, item_id, scope_id, count, last_used_ms, prefix_counts_json,
                 time_buckets_json, context_buckets_json, query_embedding, updated_at)
            VALUES (%s, %s, %s, %s, %s, %s::jsonb, %s::jsonb, %s::jsonb, %s::vector, NOW())
            ON CONFLICT (user_id, item_id) DO UPDATE SET
                scope_id = EXCLUDED.scope_id, count = EXCLUDED.count, last_used_ms = EXCLUDED.last_used_ms,
                prefix_counts_json = EXCLUDED.prefix_counts_json, time_buckets_json = EXCLUDED.time_buckets_json,
                context_buckets_json = EXCLUDED.context_buckets_json,
                query_embedding = COALESCE(EXCLUDED.query_embedding, search_user_habits.query_embedding),
                updated_at = NOW()
            """,
            (
                user_id,
                item_id,
                scope_id,
                next_cnt,
                now_ms,
                json.dumps(prefixes),
                json.dumps(buckets),
                json.dumps(contexts),
                vector_literal(next_vec),
            ),
        )
        cleaned_q = query.strip()
        if len(cleaned_q) >= 2:
            cur.execute("SELECT recents_json FROM search_user_recents WHERE user_id = %s", (user_id,))
            rrow = cur.fetchone()
            recents = list(rrow[0]) if (rrow and isinstance(rrow[0], list)) else []
            recents = [r for r in recents if str(r).lower() != cleaned_q.lower()]
            recents.insert(0, cleaned_q)
            cur.execute(
                """
                INSERT INTO search_user_recents (user_id, recents_json, updated_at)
                VALUES (%s, %s::jsonb, NOW())
                ON CONFLICT (user_id) DO UPDATE SET recents_json = EXCLUDED.recents_json, updated_at = NOW()
                """,
                (user_id, json.dumps(recents[:_MAX_RECENTS])),
            )
    pg.commit()
    return True
