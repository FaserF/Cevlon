# SPDX-License-Identifier: GPL-3.0-only
"""Safe query-parameter parsing helpers shared by aiohttp and FastAPI routes."""

from __future__ import annotations

from collections.abc import Mapping
from typing import Any


def parse_query_int(
    query: Mapping[str, Any],
    key: str,
    default: int,
    *,
    min_value: int | None = None,
    max_value: int | None = None,
) -> int:
    """Parse an integer query parameter safely with fallback and optional clamping."""
    raw = query.get(key)
    if raw is None or isinstance(raw, bool):
        value = default
    else:
        text = str(raw).strip()
        if not text:
            value = default
        else:
            try:
                value = int(text)
            except (ValueError, TypeError, OverflowError):
                value = default
    if min_value is not None and value < min_value:
        value = min_value
    if max_value is not None and value > max_value:
        value = max_value
    return value
