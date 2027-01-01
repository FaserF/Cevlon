# SPDX-License-Identifier: GPL-3.0-only
"""Microsoft Graph credential resolution, token caching, and error helpers."""

from __future__ import annotations

import asyncio
import base64
import json
import threading
import time
from collections.abc import Mapping
from typing import Any

from .core_loader import get_switchcraft_secret, load_packaging_core

_TOKEN_CACHE_LOCK = threading.Lock()
_TOKEN_CACHE: dict[tuple[str, str], tuple[str, float]] = {}
_TOKEN_EXPIRY_MARGIN_S = 60.0


def _lookup_secret(key: str, state: Any, body: Mapping[str, Any]) -> str:
    val = str(body.get(key) or "").strip()
    if val:
        return val
    return get_switchcraft_secret(key, state)


def _jwt_exp(token: str) -> float:
    parts = token.split(".")
    if len(parts) < 2:
        return time.time() + 1800.0
    padded = parts[1] + "=" * ((4 - len(parts[1]) % 4) % 4)
    try:
        claims = json.loads(base64.urlsafe_b64decode(padded.encode("ascii")).decode("utf-8"))
        exp = float(claims.get("exp") or 0)
        return exp if exp > time.time() else time.time() + 1800.0
    except (ValueError, UnicodeDecodeError):
        return time.time() + 1800.0


def extract_graph_error(resp: Any) -> str:
    """Return a sanitized Graph error summary without leaking tokens or secrets."""
    try:
        data = resp.json()
        err = data.get("error") if isinstance(data, dict) else None
        if isinstance(err, dict):
            code = str(err.get("code") or "").strip()
            msg = str(err.get("message") or "").strip()[:240]
            if code or msg:
                return f"{code}: {msg}" if code and msg else (code or msg)
    except (ValueError, TypeError):
        return f"HTTP {getattr(resp, 'status_code', 'unknown')}"
    return f"HTTP {getattr(resp, 'status_code', 'unknown')}"


def resolve_graph_token(
    body: Mapping[str, Any],
    state: Any,
    *,
    client: Any | None = None,
) -> tuple[str | None, str | None]:
    """Return ``(token, error_message)`` from direct token or cached client-credentials auth."""
    direct = _lookup_secret("token", state, body) or _lookup_secret("access_token", state, body)
    if direct:
        return direct, None
    tenant_id = _lookup_secret("tenant_id", state, body) or _lookup_secret("intune_tenant_id", state, body)
    client_id = _lookup_secret("client_id", state, body) or _lookup_secret("intune_client_id", state, body)
    client_secret = _lookup_secret("client_secret", state, body) or _lookup_secret("intune_client_secret", state, body)
    if not (tenant_id and client_id and client_secret):
        return (
            None,
            "Missing Microsoft Graph credentials (provide token or intune_tenant_id, intune_client_id, intune_client_secret).",
        )
    cache_key = (tenant_id, client_id)
    now = time.time()
    use_cache = True
    if use_cache:
        with _TOKEN_CACHE_LOCK:
            cached = _TOKEN_CACHE.get(cache_key)
            if cached and cached[1] - _TOKEN_EXPIRY_MARGIN_S > now:
                return cached[0], None
    if client is None:
        if not load_packaging_core():
            return None, "faserf-packaging-core is not available."
        from faserf_packaging.clients.graph_intune import GraphIntuneClient

        auth_client = GraphIntuneClient()
    else:
        auth_client = client
    try:
        token = auth_client.authenticate(tenant_id, client_id, client_secret)
    except Exception as exc:  # noqa: BLE001
        return None, f"Microsoft Graph authentication failed: {exc}"
    if use_cache and token:
        with _TOKEN_CACHE_LOCK:
            _TOKEN_CACHE[cache_key] = (token, _jwt_exp(token))
    return token, None


async def resolve_graph_token_async(
    body: Mapping[str, Any],
    state: Any,
    *,
    client: Any | None = None,
) -> tuple[str | None, str | None]:
    """Non-blocking wrapper around ``resolve_graph_token`` for async FastAPI routes."""
    return await asyncio.to_thread(resolve_graph_token, body, state, client=client)


def get_intune_client(state: Any = None) -> Any:
    """Return injected test/runtime GraphIntuneClient or a new instance."""
    injected = getattr(state, "switchcraft_intune_client", None)
    if injected is not None:
        return injected
    from faserf_packaging.clients.graph_intune import GraphIntuneClient

    return GraphIntuneClient()
