# SPDX-License-Identifier: GPL-3.0-only
"""Shared helpers for unified Account Hub routes (status assembly, mirroring, Spotify PKCE)."""

from __future__ import annotations

import logging
import time
from typing import Any

from .auth import AuthPrincipal
from .oidc import oidc_config_summary
from .provider_auth_verifier import ProviderOAuthConfigStore
from .routes_auth_helpers import import_provider_cookie, normalize_provider, request_base_url

_LOGGER = logging.getLogger("media_hub.routes_accounts_helpers")
HUB_PROVIDERS: tuple[str, ...] = ("spotify", "youtube_music", "youtube", "github")
SPOTIFY_SCOPES = (
    "user-read-private user-read-email user-library-read user-library-modify "
    "playlist-read-private playlist-read-collaborative playlist-modify-public "
    "playlist-modify-private user-read-playback-state user-modify-playback-state "
    "user-read-recently-played"
)


def get_oauth_config_store(state: Any) -> ProviderOAuthConfigStore:
    store = getattr(state, "provider_oauth_config", None)
    if isinstance(store, ProviderOAuthConfigStore):
        return store
    store = ProviderOAuthConfigStore()
    state.provider_oauth_config = store
    return store


async def broadcast_accounts_synced(state: Any, user_id: str, revision: int) -> None:
    ws_bus = getattr(state, "ws_bus", None)
    if ws_bus is not None and callable(getattr(ws_bus, "broadcast", None)):
        try:
            await ws_bus.broadcast("accounts_synced", {"user_id": user_id, "revision": revision})
        except Exception as exc:  # noqa: BLE001
            _LOGGER.debug("ws_bus accounts_synced broadcast failed: %s", exc)


def canonical_sync_user_id(principal: AuthPrincipal) -> str:
    """Normalize owner aliases ('owner', 'oidc:owner', HA API ingress owner) to 'owner'."""
    uid = (principal.user_id or "").strip()
    if uid in ("owner", "oidc:owner") or (principal.via_ingress and principal.role == "owner"):
        return "owner"
    return uid or "owner"


async def mirror_provider_to_legacy_stores(
    state: Any,
    principal: AuthPrincipal,
    provider: str,
    entry: dict[str, Any],
    *,
    raw_secret: str = "",
) -> None:
    """Best-effort mirror into `state.users`, `state.vault`, and Chromium CDP without ever failing."""
    owner_uid = canonical_sync_user_id(principal)
    if provider in ("spotify", "youtube_music") and hasattr(state, "users") and hasattr(state.users, "link_provider_account"):
        try:
            await state.users.link_provider_account(
                owner_uid,
                provider,
                {
                    "id": entry.get("account_id") or entry.get("username") or "",
                    "display_name": entry.get("display_name") or provider,
                    "avatar_url": entry.get("avatar_url") or "",
                },
                cookie_value=raw_secret,
                role=principal.role,
            )
        except Exception as exc:  # noqa: BLE001
            _LOGGER.debug("Legacy user link mirror failed for %s: %s", provider, exc)

    if principal.is_admin and raw_secret and hasattr(state, "vault") and callable(getattr(state.vault, "set_secret", None)):
        vault_key = "youtube_oauth" if provider == "youtube" else provider
        if vault_key in ("spotify", "youtube_music", "youtube_oauth"):
            try:
                state.vault.set_secret(vault_key, raw_secret, note=f"synced by {owner_uid}"[:120])
            except Exception as exc:  # noqa: BLE001
                _LOGGER.debug("Legacy vault mirror failed for %s: %s", vault_key, exc)

    cdp = getattr(state, "cdp", None)
    if provider in ("spotify", "youtube_music") and raw_secret and cdp is not None and getattr(cdp, "connected", False):
        try:
            await import_provider_cookie(cdp, normalize_provider(provider), raw_secret)
        except Exception as exc:  # noqa: BLE001
            _LOGGER.debug("Best-effort CDP cookie injection failed for %s: %s", provider, exc)


def prune_pkce(state: Any) -> dict[str, dict[str, Any]]:
    pending = getattr(state, "_spotify_pkce_pending", None)
    if not isinstance(pending, dict):
        pending = {}
        state._spotify_pkce_pending = pending
    now = time.time()
    for k in [k for k, v in pending.items() if float(v.get("expires_at") or 0) <= now]:
        pending.pop(k, None)
    return pending


def normalize_hub_provider(raw: str) -> str:
    val = raw.strip().lower()
    if val in ("ytm", "ytmusic", "youtube_music"):
        return "youtube_music"
    if val in ("yt", "youtube", "youtube_oauth"):
        return "youtube"
    if val in ("spotify", "github"):
        return val
    raise ValueError(f"Unsupported provider '{raw}'. Expected spotify, youtube_music, youtube, or github.")


def build_hub_status_payload(
    state: Any,
    request: Any,
    principal: AuthPrincipal | None,
    get_store: Any,
) -> dict[str, Any]:
    """Assemble normalized `/api/v1/accounts/hub/status` response for Web, Android, TV, and Desktop."""
    oidc_info = oidc_config_summary(getattr(state, "options", {}))
    oauth_cfg = get_oauth_config_store(state).get()
    base = request_base_url(state, request)
    cdp = getattr(state, "cdp", None)
    cdp_available = bool(cdp is not None and getattr(cdp, "connected", False))
    redirect_uri = f"{base}/api/v1/accounts/sync/spotify/oauth/callback"

    providers: dict[str, dict[str, Any]] = {
        p: {
            "provider": p,
            "connected": False,
            "username": "",
            "display_name": "",
            "avatar_url": "",
            "auth_mode": "",
            "updated_at": 0.0,
        }
        for p in HUB_PROVIDERS
    }
    common = {
        "ok": True,
        "oidc_enabled": bool(oidc_info.get("enabled")),
        "oidc_login_url": "/api/v1/auth/oidc/login?redirect=true",
        "total_providers": len(HUB_PROVIDERS),
        "cdp_available": cdp_available,
        "hub_public_url": base,
        "spotify_redirect_uri": redirect_uri,
        "oauth_configured": {
            "spotify": bool(oauth_cfg["spotify_client_id"]),
            "youtube": bool(oauth_cfg["google_oauth_client_id"]),
        },
    }
    if not principal or principal.role == "guest":
        return {
            **common,
            "authenticated": False,
            "is_guest": bool(principal and principal.role == "guest"),
            "user": None,
            "connected_count": 0,
            "providers": providers,
        }

    snap = get_store(state).get_snapshot(canonical_sync_user_id(principal), include_secrets=False)
    raw_accounts = snap.get("accounts") or {}
    connected_count = 0
    for p in HUB_PROVIDERS:
        entry = raw_accounts.get(p)
        if isinstance(entry, dict) and entry.get("enabled") and not entry.get("deleted") and entry.get("has_credentials"):
            meta = entry.get("metadata") if isinstance(entry.get("metadata"), dict) else {}
            providers[p] = {
                "provider": p,
                "connected": True,
                "username": str(entry.get("username") or ""),
                "display_name": str(entry.get("display_name") or entry.get("username") or p),
                "avatar_url": str(meta.get("avatar_url") or ""),
                "auth_mode": str(meta.get("auth_mode") or "session"),
                "updated_at": float(entry.get("updated_at") or 0.0),
            }
            connected_count += 1

    return {
        **common,
        "authenticated": True,
        "is_guest": False,
        "user": {
            "user_id": principal.user_id,
            "display_name": principal.display_name or principal.account_handle or principal.user_id,
            "role": principal.role,
            "is_admin": principal.is_admin,
        },
        "revision": int(snap.get("revision") or 0),
        "connected_count": connected_count,
        "providers": providers,
    }
