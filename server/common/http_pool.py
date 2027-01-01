# SPDX-License-Identifier: GPL-3.0-only
"""Shared async ``httpx.AsyncClient`` lifecycle pool for backend outbound HTTP calls."""

from __future__ import annotations

import asyncio
import logging
import weakref

import httpx

_LOGGER = logging.getLogger("server.common.http_pool")

_DEFAULT_TIMEOUT = httpx.Timeout(connect=5.0, read=20.0, write=10.0, pool=5.0)
_DEFAULT_LIMITS = httpx.Limits(max_connections=100, max_keepalive_connections=30, keepalive_expiry=30.0)

_client: httpx.AsyncClient | None = None
_client_loop_ref: weakref.ReferenceType[asyncio.AbstractEventLoop] | None = None
_locks: weakref.WeakKeyDictionary[asyncio.AbstractEventLoop, asyncio.Lock] = weakref.WeakKeyDictionary()


def _get_loop_lock(loop: asyncio.AbstractEventLoop) -> asyncio.Lock:
    lock = _locks.get(loop)
    if lock is None:
        lock = asyncio.Lock()
        _locks[loop] = lock
    return lock


def _is_client_bound_to(loop: asyncio.AbstractEventLoop) -> bool:
    return _client is not None and not _client.is_closed and _client_loop_ref is not None and _client_loop_ref() is loop


async def get_http_client(
    *,
    timeout: httpx.Timeout | float | None = None,  # noqa: ASYNC109
    follow_redirects: bool = True,
) -> httpx.AsyncClient:
    """Return a shared ``httpx.AsyncClient`` bound to the current running event loop.

    The ``timeout`` argument is retained for signature compatibility and intentionally ignored when
    constructing the shared singleton; pass ``timeout=`` on individual requests instead.
    """
    del timeout
    global _client, _client_loop_ref
    cur_loop = asyncio.get_running_loop()
    if _is_client_bound_to(cur_loop):
        assert _client is not None
        return _client
    stale: httpx.AsyncClient | None = None
    async with _get_loop_lock(cur_loop):
        if _is_client_bound_to(cur_loop):
            assert _client is not None
            return _client
        if _client is not None and not _client.is_closed:
            stale = _client
        _client = httpx.AsyncClient(
            timeout=_DEFAULT_TIMEOUT,
            limits=_DEFAULT_LIMITS,
            follow_redirects=follow_redirects,
        )
        _client_loop_ref = weakref.ref(cur_loop)
        client = _client
    if stale is not None:
        try:
            await stale.aclose()
        except RuntimeError as exc:
            _LOGGER.debug("Could not close stale HTTP client from previous loop: %s", exc)
    return client


async def close_http_client() -> None:
    """Close the shared ``httpx.AsyncClient`` if open."""
    global _client, _client_loop_ref
    cur_loop = asyncio.get_running_loop()
    async with _get_loop_lock(cur_loop):
        client = _client
        _client = None
        _client_loop_ref = None
    if client is not None and not client.is_closed:
        await client.aclose()


__all__ = ["close_http_client", "get_http_client"]
