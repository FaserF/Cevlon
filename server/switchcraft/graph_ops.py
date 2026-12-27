# SPDX-License-Identifier: GPL-3.0-only
"""Microsoft Graph credential resolution helpers strictly for Intune App Packaging."""

from __future__ import annotations

from collections.abc import Mapping
from typing import Any

from .core_loader import get_switchcraft_secret, load_packaging_core


def _lookup_secret(key: str, state: Any, body: Mapping[str, Any]) -> str:
    val = str(body.get(key) or "").strip()
    if val:
        return val
    return get_switchcraft_secret(key, state)


def resolve_graph_token(
    body: Mapping[str, Any],
    state: Any,
    *,
    client: Any | None = None,
) -> tuple[str | None, str | None]:
    """Return ``(token, error_message)`` from direct token or client-credentials auth."""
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
    if not load_packaging_core():
        return None, "faserf-packaging-core is not available."
    from faserf_packaging.clients.graph_intune import GraphIntuneClient

    auth_client = client if client is not None else GraphIntuneClient()
    token = auth_client.authenticate(tenant_id, client_id, client_secret)
    return token, None


def get_intune_client(state: Any = None) -> Any:
    """Return injected test/runtime GraphIntuneClient or a new instance."""
    injected = getattr(state, "switchcraft_intune_client", None)
    if injected is not None:
        return injected
    from faserf_packaging.clients.graph_intune import GraphIntuneClient

    return GraphIntuneClient()
