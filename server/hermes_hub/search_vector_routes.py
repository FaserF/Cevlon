# SPDX-License-Identifier: GPL-3.0-only
"""REST routes for PG18 pgvector Universal Search delegating to `faserf-search-core`."""

from __future__ import annotations

import asyncio
import logging
import sys
from pathlib import Path

from aiohttp import web

from server.common.log_utils import format_exception_detail

from .auth import is_allowed, request_user
from .hermes_mcp_memory import _fetch_query_embedding, redact_text
from .pg_pool import get_pooled_pg
from .search_vector_store import fallback_path

_log = logging.getLogger("hub.search_vector")
_EMBEDDING_TIMEOUT_S = 1.5

_LOCAL_CORE = Path(__file__).resolve().parents[3] / "repo-template" / "packages" / "faserf-search-core" / "src"
if _LOCAL_CORE.is_dir() and str(_LOCAL_CORE) not in sys.path:
    sys.path.insert(0, str(_LOCAL_CORE))

from faserf_search_core import clean_slug, create_search_vector_routes  # noqa: E402  # type: ignore[import-not-found]


def _require_auth(request: web.Request) -> str:
    uid = request_user(request)
    if not uid or not is_allowed(uid):
        raise web.HTTPUnauthorized(text="Unauthorized")
    return clean_slug(str(uid), "default")


def _get_pg() -> object:
    return get_pooled_pg("hermes_memory")


async def _fetch_embedding(text: str) -> list[float] | None:
    try:
        return await asyncio.wait_for(_fetch_query_embedding(text), timeout=_EMBEDDING_TIMEOUT_S)
    except Exception as exc:
        _log.debug("Query embedding skipped/timed out: %s", format_exception_detail(exc))
        return None


search_vector_routes = create_search_vector_routes(
    get_pg=_get_pg,
    fetch_embedding=_fetch_embedding,
    redact_text=redact_text,
    require_auth=_require_auth,
    get_fallback_path=fallback_path,
)
