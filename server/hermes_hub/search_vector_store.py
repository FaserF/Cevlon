# SPDX-License-Identifier: GPL-3.0-only
"""Thin adapter delegating Cevlon PG18 pgvector search store to `faserf-search-core`."""

from __future__ import annotations

import os
import sys
from pathlib import Path
from typing import Any

from .pg_pool import get_pooled_pg

# Allow sibling repo-template editable usage before v12.7.0 wheel publication
_LOCAL_CORE = Path(__file__).resolve().parents[3] / "repo-template" / "packages" / "faserf-search-core" / "src"
if _LOCAL_CORE.is_dir() and str(_LOCAL_CORE) not in sys.path:
    sys.path.insert(0, str(_LOCAL_CORE))

from faserf_search_core import (  # noqa: E402  # type: ignore[import-not-found]
    MAX_RECENTS as _MAX_RECENTS,
)
from faserf_search_core import (  # noqa: E402
    PG_FALLBACK_EXC,
    bucket_from_hour,
    cosine,
    ema_update_vector,
    ensure_schema,
    l2_normalize,
    parse_pg_vector,
    vector_literal,
)
from faserf_search_core import (  # noqa: E402
    load_fallback as _core_load_fallback,
)
from faserf_search_core import (  # noqa: E402
    record_fallback as _core_record_fallback,
)
from faserf_search_core import (  # noqa: E402
    record_pg as _core_record_pg,
)
from faserf_search_core import (  # noqa: E402
    save_fallback as _core_save_fallback,
)

__all__ = [
    "_MAX_RECENTS",
    "PG_FALLBACK_EXC",
    "bucket_from_hour",
    "cosine",
    "ema_update_vector",
    "ensure_schema",
    "fallback_path",
    "l2_normalize",
    "load_fallback",
    "parse_pg_vector",
    "record_fallback",
    "record_pg",
    "save_fallback",
    "vector_literal",
]


def fallback_path() -> Path:
    data_dir = Path(os.getenv("DATA_DIR", "/data"))
    data_dir.mkdir(parents=True, exist_ok=True)
    return data_dir / "search_personalization_fallback.json"


def load_fallback() -> dict[str, Any]:
    return _core_load_fallback(fallback_path())


def save_fallback(payload: dict[str, Any]) -> None:
    _core_save_fallback(fallback_path(), payload)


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
    *,
    event_type: str = "select",
    day_type: str | None = None,
) -> None:
    _core_record_fallback(
        fallback_path(),
        user_id,
        item_id,
        scope_id,
        title,
        subtitle,
        query,
        hour,
        ctx_mode,
        item_vec,
        q_vec,
        event_type=event_type,
        day_type=day_type,
    )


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
    *,
    event_type: str = "select",
    day_type: str | None = None,
) -> bool:
    return _core_record_pg(
        get_pooled_pg("hermes_memory"),
        user_id,
        item_id,
        scope_id,
        title,
        subtitle,
        query,
        hour,
        ctx_mode,
        item_vec,
        q_vec,
        event_type=event_type,
        day_type=day_type,
    )
