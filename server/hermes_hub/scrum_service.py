# SPDX-License-Identifier: GPL-3.0-only
"""Centralized Cevlon Scrum/Kanban service backed by faserf-scrum-core."""

from __future__ import annotations

import logging
import os
import threading
from pathlib import Path
from typing import Any

import aiohttp
from faserf_scrum_core import (
    DEFAULT_REPO_PREFIXES,
    LABEL_METADATA,
    VALID_STATUSES,
    UnifiedScrumStore,
    build_task_jump_links,
    sanitize_base_url,
)

from .api_v1_local_store import broadcast_v1_event
from .config import DATA_DIR, PUBLIC_URL

log = logging.getLogger("hub.scrum_service")

_STORE_LOCK = threading.Lock()
_STORE: UnifiedScrumStore | None = None
_STORE_PATH: str | None = None


def _default_db_path() -> Path:
    custom = os.getenv("SCRUM_DB_PATH", "").strip()
    if custom:
        return Path(custom)
    env_dir = (os.getenv("HUB_DATA_DIR") or os.getenv("DATA_DIR") or "").strip()
    if env_dir:
        return Path(env_dir) / "scrum.db"
    return Path(DATA_DIR) / "scrum.db"


def get_scrum_store() -> UnifiedScrumStore:
    """Return process-wide UnifiedScrumStore (auto-recreates if DATA_DIR/SCRUM_DB_PATH changed in tests)."""
    global _STORE, _STORE_PATH
    target = str(_default_db_path())
    with _STORE_LOCK:
        if _STORE is None or _STORE_PATH != target:
            _STORE = UnifiedScrumStore(sqlite_path=target)
            _STORE_PATH = target
        return _STORE


def reset_scrum_store_for_tests(db_path: str | Path) -> UnifiedScrumStore:
    """Reset singleton store to an explicit SQLite path (for tests)."""
    global _STORE, _STORE_PATH
    with _STORE_LOCK:
        os.environ["SCRUM_DB_PATH"] = str(db_path)
        _STORE = UnifiedScrumStore(sqlite_path=db_path, force_sqlite=True)
        _STORE_PATH = str(db_path)
        return _STORE


def resolve_peer_urls(store: UnifiedScrumStore | None = None) -> dict[str, str]:
    """Return sanitized UI jump-link base URLs (NEVER includes raw tokens)."""
    st = store or get_scrum_store()
    settings = st.get_settings()
    cevlon_base = sanitize_base_url(os.getenv("CEVLON_PUBLIC_URL") or PUBLIC_URL or "")
    agy_url = sanitize_base_url(
        os.getenv("AGY_HEADLESS_URL") or os.getenv("AGY_URL") or str(settings.get("agy_headless_url") or "")
    )
    ha_url = sanitize_base_url(os.getenv("HA_URL") or "")
    sentinel_url = sanitize_base_url(os.getenv("HA_SENTINEL_URL") or (f"{ha_url}/ha-sentinel" if ha_url else ""))
    if not agy_url and ha_url:
        agy_url = sanitize_base_url(f"{ha_url}/agy-headless")
    return {
        "cevlon_board_url": cevlon_base,
        "agy_headless_url": agy_url,
        "ha_sentinel_url": sentinel_url,
    }


def attach_jump_links(task: dict[str, Any], peer_urls: dict[str, str] | None = None) -> dict[str, Any]:
    """Attach sanitized bidirectional `jump_links` to a Scrum task dict."""
    peers = peer_urls if peer_urls is not None else resolve_peer_urls()
    out = dict(task)
    out["jump_links"] = build_task_jump_links(out, peers)
    return out


def broadcast_scrum_update(reason: str = "updated", task_key: str = "") -> None:
    """Emit a real-time SSE `scrum_update` event to connected web clients."""
    broadcast_v1_event("scrum_update", {"reason": reason, "issue_key": task_key})


def build_scrum_state(store: UnifiedScrumStore | None = None) -> dict[str, Any]:
    """Build complete `/api/scrum/state` response payload (secrets stripped)."""
    st = store or get_scrum_store()
    peers = resolve_peer_urls(st)
    tasks = [attach_jump_links(t, peers) for t in st.list_tasks(limit=300)]
    raw_settings = dict(st.get_settings())
    for secret_key in ("github_projects_token", "paseo_api_key", "cevlon_scrum_token"):
        if raw_settings.get(secret_key):
            raw_settings[secret_key] = "***"
    return {
        "ok": True,
        "tasks": tasks,
        "columns": list(VALID_STATUSES),
        "settings": raw_settings,
        "repoPrefixes": st.get_repo_prefixes() or dict(DEFAULT_REPO_PREFIXES),
        "labelTaxonomy": LABEL_METADATA,
        "links": peers,
        "dbBackend": st.backend_info(),
    }


async def dispatch_task_to_agy(task: dict[str, Any]) -> dict[str, Any]:
    """Best-effort dispatch of a Scrum task to configured AGY Headless or Paseo node."""
    target_url = (
        (os.getenv("AGY_HEADLESS_URL") or os.getenv("AGY_ORACLE_URL") or os.getenv("AGY_DELL_URL") or "")
        .strip()
        .rstrip("/")
    )
    if not target_url:
        return {"ok": False, "queued": True, "error": "no_agy_node_configured"}
    tok = (os.getenv("AGY_API_TOKEN") or os.getenv("AGY_TOKEN") or "").strip()
    headers = {"Content-Type": "application/json", "Accept": "application/json"}
    if tok:
        headers["Authorization"] = f"Bearer {tok}"
    payload = {
        "task_id": task.get("task_id"),
        "issue_key": task.get("issue_key"),
        "title": task.get("title"),
        "prompt": task.get("prompt"),
        "repo_full_name": task.get("repo_full_name"),
        "priority": task.get("priority"),
        "status": "queued",
    }
    try:
        async with aiohttp.ClientSession() as session:
            async with session.post(
                f"{target_url}/api/scrum/tasks", json=payload, headers=headers, timeout=aiohttp.ClientTimeout(total=10)
            ) as resp:
                data = await resp.json() if resp.content_type == "application/json" else {}
                return {"ok": 200 <= resp.status < 300, "status": resp.status, "remote": data}
    except (aiohttp.ClientError, TimeoutError, ValueError) as exc:
        log.warning("AGY dispatch failed for %s: %s", task.get("issue_key"), exc)
        return {"ok": False, "error": str(exc)}
