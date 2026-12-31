# SPDX-License-Identifier: GPL-3.0-only
"""Persistent local JSON fallback entity store when external FalkorDB ``graph_memory`` is absent."""

from __future__ import annotations

import logging
import os
import threading
import time
from pathlib import Path
from typing import Any

from server.common.atomic_json import atomic_write_json, read_json_safe

from .config import DATA_DIR

log = logging.getLogger("hub.memory_graph")
_LOCK = threading.Lock()


def _store_path() -> Path:
    base = Path(os.getenv("HUB_DATA_DIR") or os.getenv("DATA_DIR") or DATA_DIR)
    return base / "memory_graph_entities.json"


def _load_entities() -> dict[str, dict[str, Any]]:
    raw = read_json_safe(_store_path(), default={})
    if not isinstance(raw, dict):
        return {}
    return {str(k): v for k, v in raw.items() if isinstance(v, dict)}


def query_entities(query: str = "", limit: int = 50) -> list[dict[str, Any]]:
    """Query entities from external ``graph_memory`` when installed, else local JSON store."""
    clean_q = (query or "").strip()
    lim = max(1, min(int(limit or 50), 200))
    try:
        from graph_memory import query_knowledge_graph  # type: ignore[import-not-found]

        q_esc = clean_q.replace("'", "")
        if q_esc:
            cypher = (
                f"MATCH (n) WHERE toLower(n.name) CONTAINS toLower('{q_esc}') "
                f"OR toLower(coalesce(n.summary, '')) CONTAINS toLower('{q_esc}') "
                f"RETURN labels(n)[0] AS label, n.name AS name, "
                f"coalesce(n.summary, n.role, n.rule, n.host, '') AS summary, "
                f"coalesce(n.source, 'graph') AS source, coalesce(n.valid_from, 0) AS valid_from LIMIT {lim}"
            )
        else:
            cypher = (
                f"MATCH (n) RETURN labels(n)[0] AS label, n.name AS name, "
                f"coalesce(n.summary, n.role, n.rule, n.host, '') AS summary, "
                f"coalesce(n.source, 'graph') AS source, coalesce(n.valid_from, 0) AS valid_from LIMIT {lim}"
            )
        return list(query_knowledge_graph(cypher))
    except ImportError:
        log.debug("graph_memory not installed; querying local fallback store")
    except Exception as exc:
        log.debug("External graph_memory query skipped; using local store: %s", exc)

    with _LOCK:
        items = list(_load_entities().values())
    if clean_q:
        needle = clean_q.lower()
        items = [
            e
            for e in items
            if needle in str(e.get("name") or "").lower()
            or needle in str(e.get("summary") or "").lower()
            or needle in str(e.get("label") or "").lower()
        ]
    items.sort(key=lambda e: float(e.get("valid_from") or 0.0), reverse=True)
    return items[:lim]


def upsert_memory_entity(label: str, name: str, props: dict[str, Any] | None = None) -> bool:
    """Upsert an entity into external ``graph_memory`` when installed, else local JSON store."""
    clean_name = str(name or "").strip()
    if not clean_name:
        return False
    clean_label = str(label or "Fact").strip() or "Fact"
    data = dict(props or {})
    try:
        from graph_memory import upsert_entity  # type: ignore[import-not-found]

        return bool(upsert_entity(clean_label, clean_name, data))
    except ImportError:
        log.debug("graph_memory not installed; querying local fallback store")
    except Exception as exc:
        log.debug("External graph_memory upsert skipped; using local store: %s", exc)

    entry = {
        "label": clean_label,
        "name": clean_name,
        "summary": str(data.get("summary") or data.get("rule") or data.get("role") or ""),
        "source": str(data.get("source") or "local_graph"),
        "valid_from": time.time(),
    }
    if data.get("category"):
        entry["category"] = str(data["category"])
    with _LOCK:
        entities = _load_entities()
        entities[clean_name] = entry
        atomic_write_json(_store_path(), entities)
    return True


def delete_memory_entity(name: str) -> bool:
    """Delete an entity from external ``graph_memory`` when installed, else local JSON store."""
    clean_name = str(name or "").strip()
    if not clean_name:
        return False
    try:
        from graph_memory import delete_entity  # type: ignore[import-not-found]

        return bool(delete_entity(clean_name))
    except ImportError:
        log.debug("graph_memory not installed; querying local fallback store")
    except Exception as exc:
        log.debug("External graph_memory delete skipped; using local store: %s", exc)

    with _LOCK:
        entities = _load_entities()
        if clean_name not in entities:
            return False
        del entities[clean_name]
        atomic_write_json(_store_path(), entities)
    return True
