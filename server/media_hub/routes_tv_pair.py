"""Launcher-compatible TV QR pairing routes (/api/v1/auth/tv/pair/*) with zero-touch mode & AccountSync handoff."""

from __future__ import annotations

import os
from typing import Any

from fastapi import APIRouter, HTTPException, Request, Response

from .auth import SESSION_COOKIE_NAME
from .routes_auth_helpers import TvPairApproveRequest, request_base_url
from .tv_pairing import TvPairingStore


def _list_synced_providers(state: Any, user_id: str) -> list[str]:
    """Return non-secret list of enabled AccountSync providers for `user_id`."""
    store = getattr(state, "account_sync", None)
    if store is None or not user_id:
        return []
    try:
        snap = store.get_snapshot(user_id, include_secrets=False)
        accounts = snap.get("accounts") or {}
        return sorted(
            prov
            for prov, entry in accounts.items()
            if isinstance(entry, dict) and entry.get("enabled", True) and not entry.get("deleted", False)
        )
    except (OSError, ValueError, KeyError, AttributeError):
        return []


def build_tv_pair_router(state: Any, tv_pairing: TvPairingStore) -> APIRouter:
    """Mount `/api/v1/auth/tv/pair/{start,info,poll,approve}` sharing the main TvPairingStore."""
    router = APIRouter()

    def _finish_poll(token: str, response: Response | None, base_url: str = "") -> dict[str, Any]:
        status, principal, meta = tv_pairing.poll_with_metadata(token)
        if status != "approved" or principal is None:
            return {"status": status}
        cookie = state.auth.issue_session_cookie(principal)
        dev_name = str(meta.get("device_name") or "TV/Launcher").strip() or "TV/Launcher"
        device_token = state.auth.issue_device_token(principal, device_name=dev_name)
        if response is not None:
            response.set_cookie(
                SESSION_COOKIE_NAME, cookie, httponly=True, samesite="lax", path="/", max_age=30 * 86400
            )
        synced = _list_synced_providers(state, principal.user_id) if meta.get("sync_accounts", True) else []
        ha_url = str(getattr(state, "ha_url", "") or os.getenv("HA_URL", "")).strip()
        return {
            "status": "approved",
            "user_id": principal.user_id,
            "display_name": principal.display_name,
            "role": principal.role,
            "access_token": device_token,
            "device_token": device_token,
            "operating_mode": str(meta.get("operating_mode") or "cast_only"),
            "default_mode": str(meta.get("default_mode") or "cast_only"),
            "had_local_remote": bool(meta.get("had_local_remote", False)),
            "device_name": dev_name,
            "sync_accounts": bool(meta.get("sync_accounts", True)),
            "synced_providers": synced,
            "hub_url": base_url,
            "ha_url": ha_url,
        }

    @router.post("/api/v1/auth/tv/pair/start")
    async def tv_pair_start(request: Request) -> dict[str, Any]:
        """Start a fresh Tailnet/public-URL-safe TV QR pairing session."""
        base_url = request_base_url(state, request)
        had_local_remote = False
        device_name = ""
        raw_body = await request.body()
        if raw_body:
            try:
                payload = await request.json()
                if isinstance(payload, dict):
                    had_local_remote = bool(payload.get("had_local_remote", False))
                    device_name = str(payload.get("device_name") or "").strip()
            except (ValueError, TypeError) as exc:
                raise HTTPException(status_code=400, detail=f"Invalid pairing start body: {exc}") from exc
        return tv_pairing.create(base_url, had_local_remote=had_local_remote, device_name=device_name)

    @router.get("/api/v1/auth/tv/pair/info")
    async def tv_pair_info(request: Request, token: str = "", user_code: str = "") -> dict[str, Any]:
        """Fetch pairing metadata and user's synced provider list for the phone approval UI."""
        sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
        principal = state.auth.resolve_request(request, supervisor_token=sup_tok)
        if not principal:
            raise HTTPException(status_code=401, detail="Authentication required")
        info = tv_pairing.get_session_info(token=token, user_code=user_code)
        if info is None:
            raise HTTPException(status_code=404, detail="TV pairing session is invalid or expired")
        info["synced_providers"] = _list_synced_providers(state, principal.user_id)
        return info

    @router.post("/api/v1/auth/tv/pair/poll")
    async def tv_pair_poll_post(request: Request, response: Response, token: str = "") -> dict[str, Any]:
        """Poll a pending TV pairing session (token via JSON body or query param)."""
        resolved = token.strip()
        if not resolved:
            raw_body = await request.body()
            if raw_body:
                try:
                    payload = await request.json()
                    if isinstance(payload, dict):
                        resolved = str(payload.get("token") or "").strip()
                except (ValueError, TypeError) as exc:
                    raise HTTPException(status_code=400, detail=f"Invalid pairing poll body: {exc}") from exc
        if not resolved:
            raise HTTPException(status_code=400, detail="Pairing token is required")
        return _finish_poll(resolved, response, base_url=request_base_url(state, request))

    @router.get("/api/v1/auth/tv/pair/poll")
    async def tv_pair_poll_get(request: Request, token: str = "", response: Response = None) -> dict[str, Any]:
        if not token.strip():
            return {"status": "expired"}
        return _finish_poll(token, response, base_url=request_base_url(state, request))

    @router.post("/api/v1/auth/tv/pair/approve")
    async def tv_pair_approve(req: TvPairApproveRequest, request: Request) -> dict[str, Any]:
        """Approve a pending TV pairing session from an authenticated owner/admin session."""
        sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
        principal = state.auth.resolve_request(request, supervisor_token=sup_tok)
        if not principal:
            raise HTTPException(status_code=401, detail="Authentication required to approve TV pairing")
        if not principal.is_admin:
            raise HTTPException(status_code=403, detail="Only owner or admin accounts can approve TV pairing")
        sess = tv_pairing.approve(
            principal,
            token=req.token,
            user_code=req.user_code,
            operating_mode=req.operating_mode or None,
            device_name=req.device_name,
            sync_accounts=req.sync_accounts,
        )
        if not sess:
            raise HTTPException(status_code=404, detail="TV pairing code is invalid or expired")
        return {
            "ok": True,
            "approved_as": principal.display_name,
            "operating_mode": sess.operating_mode,
            "sync_accounts": sess.sync_accounts,
            "synced_providers": _list_synced_providers(state, principal.user_id) if sess.sync_accounts else [],
        }

    return router
