# SPDX-License-Identifier: GPL-3.0-only
"""Pure-HTTP cookie login bridge for legacy `/api/v1/auth/provider-login/cookies` (CDP optional)."""

from __future__ import annotations

import logging
import os
from typing import Any

from fastapi import HTTPException, Request, Response

from .provider_auth_verifier import verify_spotify_session, verify_youtube_session
from .routes_accounts import _get_store
from .routes_accounts_helpers import broadcast_accounts_synced, mirror_provider_to_legacy_stores
from .routes_auth_helpers import import_provider_cookie, normalize_provider

_LOGGER = logging.getLogger("media_hub.routes_auth_cookie_bridge")


async def handle_provider_cookie_login(
    state: Any,
    req: Any,
    request: Request,
    response: Response,
) -> dict[str, Any]:
    """Verify Spotify/YouTube Music cookies via pure HTTP, persist to AccountSyncStore, and optionally inject CDP."""
    norm_prov = normalize_provider(req.provider)
    val = str(req.cookie_value or "").strip()
    if not val:
        raise HTTPException(status_code=400, detail="Cookie value cannot be empty")

    sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
    principal = state.auth.resolve_request(request, supervisor_token=sup_tok)
    if not principal or principal.role == "guest":
        raise HTTPException(status_code=401, detail="Authenticated owner session required to link provider accounts")

    try:
        if norm_prov == "spotify":
            res = await verify_spotify_session(val)
            raw_secret = str(res["sp_dc"])
            entry: dict[str, Any] = {
                "enabled": True,
                "deleted": False,
                "account_id": str(res.get("account_id") or ""),
                "username": str(res.get("username") or ""),
                "display_name": str(res.get("display_name") or "Spotify"),
                "metadata": {
                    "auth_mode": "sp_dc",
                    "verified": bool(res.get("verified")),
                    "avatar_url": str(res.get("avatar_url") or ""),
                },
                "credentials": {"sp_dc": raw_secret},
            }
        else:
            res = await verify_youtube_session(raw_cookie=val, target="youtube_music")
            raw_secret = str(res.get("cookie") or val)
            entry = {
                "enabled": True,
                "deleted": False,
                "account_id": str(res.get("account_id") or ""),
                "username": str(res.get("username") or ""),
                "display_name": str(res.get("display_name") or "YouTube Music"),
                "metadata": {
                    "auth_mode": str(res.get("auth_mode") or "cookie"),
                    "verified": bool(res.get("verified")),
                    "avatar_url": str(res.get("avatar_url") or ""),
                },
                "credentials": {"cookie": raw_secret},
            }
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc

    snap = _get_store(state).upsert_accounts(principal.user_id, {norm_prov: entry}, device_id="cookie_import")
    await mirror_provider_to_legacy_stores(state, principal, norm_prov, entry, raw_secret=raw_secret)
    await broadcast_accounts_synced(state, principal.user_id, int(snap["revision"]))

    cdp = getattr(state, "cdp", None)
    cdp_injected = False
    if cdp is not None and getattr(cdp, "connected", False):
        try:
            await import_provider_cookie(cdp, norm_prov, raw_secret)
            cdp_injected = True
        except Exception as exc:  # noqa: BLE001
            _LOGGER.debug("Optional CDP injection failed for %s: %s", norm_prov, exc)

    response.delete_cookie("mediahub_login_ticket", path="/")
    return {
        "ok": True,
        "authenticated": True,
        "linked": True,
        "verified": bool(res.get("verified")),
        "warning": str(res.get("warning") or ""),
        "cdp_injected": cdp_injected,
        "user_id": principal.user_id,
        "provider": norm_prov,
        "display_name": entry["display_name"],
        "avatar_url": str(entry["metadata"].get("avatar_url") or ""),
        "revision": int(snap["revision"]),
    }
