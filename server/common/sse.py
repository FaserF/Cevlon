# SPDX-License-Identifier: GPL-3.0-only
"""Canonical Server-Sent Events (SSE) formatting and FastAPI StreamingResponse helper."""

from __future__ import annotations

import json
from collections.abc import AsyncIterator
from typing import Any

from fastapi.responses import StreamingResponse

SSE_HEADERS: dict[str, str] = {
    "Content-Type": "text/event-stream; charset=utf-8",
    "Cache-Control": "no-cache",
    "Connection": "keep-alive",
    "X-Accel-Buffering": "no",
}


def format_sse(
    data: Any,
    *,
    event: str | None = None,
    event_id: str | None = None,
    retry_ms: int | None = None,
) -> str:
    """Format a single SSE frame from a string or JSON-serializable payload."""
    lines: list[str] = []
    if event_id is not None:
        lines.append(f"id: {event_id}")
    if event is not None:
        lines.append(f"event: {event}")
    if retry_ms is not None:
        lines.append(f"retry: {int(retry_ms)}")
    raw = data if isinstance(data, str) else json.dumps(data, ensure_ascii=False)
    for line in raw.splitlines() or [""]:
        lines.append(f"data: {line}")
    return "\n".join(lines) + "\n\n"


def make_sse_response(
    generator: AsyncIterator[str],
    *,
    headers: dict[str, str] | None = None,
) -> StreamingResponse:
    """Wrap an async iterator of SSE strings in a properly headed FastAPI StreamingResponse."""
    merged = dict(SSE_HEADERS)
    if headers:
        merged.update(headers)
    return StreamingResponse(generator, media_type="text/event-stream", headers=merged)


__all__ = ["SSE_HEADERS", "format_sse", "make_sse_response"]
