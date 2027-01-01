# SPDX-License-Identifier: GPL-3.0-only
"""Shared async ``httpx.AsyncClient`` lifecycle pool for backend outbound HTTP calls."""

from __future__ import annotations

import asyncio

import httpx

_DEFAULT_TIMEOUT = httpx.Timeout(connect=5.0, read=20.0, write=10.0, pool=5.0)
_DEFAULT_LIMITS = httpx.Limits(max_connections=100, max_keepalive_connections=30, keepalive_expiry=30.0)

_client: httpx.AsyncClient | None = None
_loop_id: int | None = None
_locks: dict[int, asyncio.Lock] = {}


def _get_loop_lock(loop_id: int) -> asyncio.Lock:
    lock = _locks.get(loop_id)
    if lock is None:
        lock = asyncio.Lock()
        _locks[loop_id] = lock
    return lock


async def get_http_client(
    *,
    timeout: httpx.Timeout | float | None = None,  # noqa: ASYNC109
    follow_redirects: bool = True,
) -> httpx.AsyncClient:
    """Return a shared ``httpx.AsyncClient`` bound to the current running event loop."""
    global _client, _loop_id
    cur_loop_id = id(asyncio.get_running_loop())
    if _client is not None and not _client.is_closed and _loop_id == cur_loop_id:
        return _client
    async with _get_loop_lock(cur_loop_id):
        if _client is not None and not _client.is_closed and _loop_id == cur_loop_id:
            return _client
        _client = httpx.AsyncClient(
            timeout=_DEFAULT_TIMEOUT if timeout is None else timeout,
            limits=_DEFAULT_LIMITS,
            follow_redirects=follow_redirects,
        )
        _loop_id = cur_loop_id
        return _client


async def close_http_client() -> None:
    """Close the shared ``httpx.AsyncClient`` if open."""
    global _client, _loop_id
    cur_loop_id = id(asyncio.get_running_loop())
    async with _get_loop_lock(cur_loop_id):
        client = _client
        _client = None
        _loop_id = None
    if client is not None and not client.is_closed:
        await client.aclose()


__all__ = ["close_http_client", "get_http_client"]
