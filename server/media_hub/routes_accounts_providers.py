# SPDX-License-Identifier: GPL-3.0-only
"""Interactive provider auth routes (pure-HTTP session verify, Spotify PKCE, Google Device Flow, GitHub)."""

from __future__ import annotations

import base64
import hashlib
import html
import os
import secrets
import time
from typing import Any
from urllib.parse import urlencode

import httpx
from fastapi import APIRouter, Depends, HTTPException, Request
from fastapi.responses import HTMLResponse
from pydantic import BaseModel, Field

from .auth import AuthPrincipal
from .provider_auth_verifier import (
    poll_google_device_flow,
    start_google_device_flow,
    verify_github_token,
    verify_spotify_session,
    verify_youtube_session,
)
from .routes_accounts_helpers import (
    SPOTIFY_SCOPES,
    broadcast_accounts_synced,
    build_hub_status_payload,
    canonical_sync_user_id,
    get_oauth_config_store,
    mirror_provider_to_legacy_stores,
    normalize_hub_provider,
    prune_pkce,
)
from .routes_auth_helpers import request_base_url

_SPOTIFY_TOKEN_URL = "https://accounts.spotify.com/api/token"
_SPOTIFY_ME_URL = "https://api.spotify.com/v1/me"


class ProviderSessionConnectRequest(BaseModel):
    provider: str
    cookie: str = ""
    token_json: str = ""
    access_token: str = ""
    display_name: str = ""
    link_both_youtube: bool = True
    device_id: str = Field(default="web_pwa", max_length=64)


class OAuthConfigUpdateRequest(BaseModel):
    spotify_client_id: str | None = None
    spotify_client_secret: str | None = None
    google_oauth_client_id: str | None = None
    google_oauth_client_secret: str | None = None


class GitHubTokenRequest(BaseModel):
    token: str
    device_id: str = Field(default="web_pwa", max_length=64)


class YouTubeDevicePollRequest(BaseModel):
    device_code: str
    link_both_youtube: bool = True
    device_id: str = Field(default="web_pwa", max_length=64)


def build_accounts_providers_router(state: Any, get_user: Any, get_store: Any, require_non_guest: Any) -> APIRouter:
    """Register unified Account Hub status and interactive auth routes (static paths before `{provider}`)."""
    router = APIRouter()
    user_dep = Depends(get_user)

    @router.get("/api/v1/accounts/hub/status")
    async def accounts_hub_status(request: Request) -> dict[str, Any]:
        sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
        principal = state.auth.resolve_request(request, supervisor_token=sup_tok) if hasattr(state, "auth") else None
        return build_hub_status_payload(state, request, principal, get_store)

    @router.post("/api/v1/accounts/sync/oauth-config")
    async def save_oauth_config(req: OAuthConfigUpdateRequest, principal: AuthPrincipal = user_dep) -> dict[str, Any]:
        require_non_guest(principal)
        if not principal.is_admin:
            raise HTTPException(status_code=403, detail="Admin or owner session required to update OAuth Client IDs.")
        patch = {k: v for k, v in req.model_dump().items() if v is not None}
        cfg = get_oauth_config_store(state).update(patch)
        return {
            "ok": True,
            "oauth_configured": {
                "spotify": bool(cfg["spotify_client_id"]),
                "youtube": bool(cfg["google_oauth_client_id"]),
            },
        }

    @router.post("/api/v1/accounts/sync/provider-session")
    async def connect_provider_session(req: ProviderSessionConnectRequest, principal: AuthPrincipal = user_dep) -> dict[str, Any]:
        require_non_guest(principal)
        try:
            prov = normalize_hub_provider(req.provider)
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc

        updates: dict[str, dict[str, Any]] = {}
        raw_secret, warning, verified = "", "", False
        linked_providers: list[str] = []

        try:
            if prov == "spotify":
                tok_in = req.access_token.strip()
                res = await verify_spotify_session(
                    req.cookie or req.token_json or tok_in,
                    access_token=tok_in,
                    allow_totp_unverified=(req.device_id in ("android_phone", "android_tv", "desktop") or bool(tok_in)),
                )
                verified, warning, raw_secret = bool(res.get("verified")), str(res.get("warning") or ""), str(res["sp_dc"])
                sp_creds: dict[str, str] = {"sp_dc": raw_secret}
                if res.get("access_token") or tok_in:
                    sp_creds["access_token"] = str(res.get("access_token") or tok_in)
                updates["spotify"] = {
                    "enabled": True,
                    "deleted": False,
                    "account_id": str(res.get("account_id") or ""),
                    "username": str(res.get("username") or ""),
                    "display_name": req.display_name.strip() or str(res.get("display_name") or "Spotify"),
                    "metadata": {"auth_mode": "sp_dc", "verified": verified, "avatar_url": str(res.get("avatar_url") or ""), "product": str(res.get("product") or "")},
                    "credentials": sp_creds,
                }
                linked_providers = ["spotify"]
            elif prov in ("youtube_music", "youtube"):
                res = await verify_youtube_session(req.cookie, req.token_json or req.access_token, target=prov)
                verified, warning = bool(res.get("verified")), str(res.get("warning") or "")
                creds = {k: str(res[k]) for k in ("cookie", "oauth_json", "access_token", "refresh_token") if res.get(k)}
                raw_secret = str(res.get("cookie") or res.get("oauth_json") or res.get("access_token") or "")
                targets = ["youtube", "youtube_music"] if req.link_both_youtube else [prov]
                for target_p in targets:
                    fallback = "YouTube Music" if target_p == "youtube_music" else "YouTube"
                    updates[target_p] = {
                        "enabled": True,
                        "deleted": False,
                        "account_id": str(res.get("account_id") or ""),
                        "username": str(res.get("username") or ""),
                        "display_name": req.display_name.strip() or str(res.get("display_name") or fallback),
                        "metadata": {"auth_mode": str(res.get("auth_mode") or "cookie"), "verified": verified, "avatar_url": str(res.get("avatar_url") or ""), "shared_google_link": bool(req.link_both_youtube)},
                        "credentials": dict(creds),
                    }
                linked_providers = targets
            else:
                res = await verify_github_token((req.access_token or req.token_json or req.cookie).strip())
                verified, raw_secret = True, str(res["access_token"])
                updates["github"] = {
                    "enabled": True,
                    "deleted": False,
                    "account_id": str(res.get("account_id") or ""),
                    "username": str(res.get("username") or ""),
                    "display_name": str(res.get("display_name") or res.get("username") or "GitHub"),
                    "metadata": {"auth_mode": "token", "verified": True, "avatar_url": str(res.get("avatar_url") or "")},
                    "credentials": {"access_token": raw_secret},
                }
                linked_providers = ["github"]
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc

        sync_uid = canonical_sync_user_id(principal)
        snap = get_store(state).upsert_accounts(sync_uid, updates, device_id=req.device_id)
        for p in linked_providers:
            await mirror_provider_to_legacy_stores(state, principal, p, updates[p], raw_secret=raw_secret)
        await broadcast_accounts_synced(state, sync_uid, int(snap["revision"]))
        return {
            "ok": True,
            "verified": verified,
            "warning": warning,
            "linked_providers": linked_providers,
            "revision": snap["revision"],
            "display_name": updates[linked_providers[0]]["display_name"],
        }

    @router.post("/api/v1/accounts/sync/github/token")
    async def github_token_connect(req: GitHubTokenRequest, principal: AuthPrincipal = user_dep) -> dict[str, Any]:
        require_non_guest(principal)
        try:
            res = await verify_github_token(req.token)
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        entry = {
            "enabled": True,
            "deleted": False,
            "account_id": str(res.get("account_id") or ""),
            "username": str(res.get("username") or ""),
            "display_name": str(res.get("display_name") or res.get("username") or "GitHub"),
            "metadata": {"auth_mode": "token", "verified": True, "avatar_url": str(res.get("avatar_url") or "")},
            "credentials": {"access_token": str(res["access_token"])},
        }
        sync_uid = canonical_sync_user_id(principal)
        snap = get_store(state).upsert_accounts(sync_uid, {"github": entry}, device_id=req.device_id)
        await broadcast_accounts_synced(state, sync_uid, int(snap["revision"]))
        return {"ok": True, "verified": True, "username": entry["username"], "display_name": entry["display_name"], "revision": snap["revision"]}

    @router.post("/api/v1/accounts/sync/spotify/oauth/start")
    async def spotify_oauth_start(request: Request, principal: AuthPrincipal = user_dep) -> dict[str, Any]:
        require_non_guest(principal)
        cfg = get_oauth_config_store(state).get()
        cid = cfg["spotify_client_id"]
        if not cid:
            raise HTTPException(status_code=400, detail={"code": "oauth_not_configured", "message": "Spotify Client ID is not configured on the Hub."})
        verifier = base64.urlsafe_b64encode(secrets.token_bytes(48)).decode("ascii").rstrip("=")
        challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode("ascii")).digest()).decode("ascii").rstrip("=")
        pkce_state = secrets.token_urlsafe(24)
        cb = f"{request_base_url(state, request)}/api/v1/accounts/sync/spotify/oauth/callback"
        prune_pkce(state)[pkce_state] = {
            "user_id": canonical_sync_user_id(principal),
            "code_verifier": verifier,
            "client_id": cid,
            "client_secret": cfg["spotify_client_secret"],
            "redirect_uri": cb,
            "expires_at": time.time() + 600,
        }
        params = urlencode({"response_type": "code", "client_id": cid, "scope": SPOTIFY_SCOPES, "redirect_uri": cb, "state": pkce_state, "code_challenge_method": "S256", "code_challenge": challenge})
        return {"ok": True, "auth_url": f"https://accounts.spotify.com/authorize?{params}", "redirect_uri": cb}

    @router.get("/api/v1/accounts/sync/spotify/oauth/callback")
    async def spotify_oauth_callback(code: str = "", state_param: str = "", error: str = "", request: Request = None) -> HTMLResponse:
        if error:
            return HTMLResponse(f"Spotify OAuth cancelled: {html.escape(error)}", status_code=400)
        tok_state = state_param or (request.query_params.get("state", "") if request else "")
        pending = prune_pkce(state).pop(tok_state, None)
        if not pending or not code:
            return HTMLResponse("Invalid or expired Spotify OAuth state.", status_code=400)
        form = {"grant_type": "authorization_code", "code": code, "redirect_uri": pending["redirect_uri"], "client_id": pending["client_id"], "code_verifier": pending["code_verifier"]}
        if pending.get("client_secret"):
            form["client_secret"] = pending["client_secret"]
        async with httpx.AsyncClient(timeout=12.0) as http:
            resp = await http.post(_SPOTIFY_TOKEN_URL, data=form)
            if resp.status_code >= 400:
                return HTMLResponse(f"Spotify token exchange failed: {html.escape(resp.text[:200])}", status_code=400)
            tok = resp.json()
            display_name, uid, avatar_url = "Spotify User", "", ""
            if tok.get("access_token"):
                me_r = await http.get(_SPOTIFY_ME_URL, headers={"Authorization": f"Bearer {tok['access_token']}"})
                if me_r.status_code == 200:
                    me = me_r.json()
                    uid = str(me.get("id") or "")
                    display_name = str(me.get("display_name") or uid or display_name)
                    imgs = me.get("images") or []
                    if imgs and isinstance(imgs[0], dict):
                        avatar_url = str(imgs[0].get("url") or "")
        snap = get_store(state).upsert_accounts(
            pending["user_id"],
            {"spotify": {"enabled": True, "deleted": False, "account_id": uid, "username": uid, "display_name": display_name, "metadata": {"auth_mode": "oauth_pkce", "verified": True, "avatar_url": avatar_url}, "credentials": {"access_token": str(tok.get("access_token") or ""), "refresh_token": str(tok.get("refresh_token") or "")}}},
            device_id="oauth_pkce",
        )
        await broadcast_accounts_synced(state, pending["user_id"], int(snap["revision"]))
        safe_name = html.escape(display_name)
        return HTMLResponse(
            "<!doctype html><html><body style='font-family:sans-serif;background:#0f172a;color:#f8fafc;padding:2rem'>"
            f"<h2>Spotify connected ({safe_name})</h2><p>Synced to all your devices. You may close this tab.</p>"
            "<script>try{if(window.opener){window.opener.postMessage({type:'cevlon-account-linked',provider:'spotify'},'*');}"
            "setTimeout(()=>window.close(),1200);}catch(e){}</script></body></html>"
        )

    @router.post("/api/v1/accounts/sync/youtube/device/start")
    async def youtube_device_start(principal: AuthPrincipal = user_dep) -> dict[str, Any]:
        require_non_guest(principal)
        cfg = get_oauth_config_store(state).get()
        if not cfg["google_oauth_client_id"]:
            raise HTTPException(status_code=400, detail={"code": "oauth_not_configured", "message": "Google OAuth Client ID is not configured on the Hub."})
        try:
            return await start_google_device_flow(cfg["google_oauth_client_id"])
        except ValueError as exc:
            raise HTTPException(status_code=502, detail=str(exc)) from exc

    @router.post("/api/v1/accounts/sync/youtube/device/poll")
    async def youtube_device_poll(req: YouTubeDevicePollRequest, principal: AuthPrincipal = user_dep) -> dict[str, Any]:
        require_non_guest(principal)
        cfg = get_oauth_config_store(state).get()
        if not cfg["google_oauth_client_id"]:
            raise HTTPException(status_code=400, detail={"code": "oauth_not_configured", "message": "Google OAuth Client ID is not configured on the Hub."})
        try:
            res = await poll_google_device_flow(cfg["google_oauth_client_id"], cfg["google_oauth_client_secret"], req.device_code)
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        if res.get("ok") and res.get("status") == "authorized":
            targets = ["youtube", "youtube_music"] if req.link_both_youtube else ["youtube"]
            creds = {k: str(res[k]) for k in ("access_token", "refresh_token") if res.get(k)}
            updates = {
                p: {"enabled": True, "deleted": False, "account_id": str(res.get("account_id") or ""), "username": str(res.get("username") or ""), "display_name": str(res.get("display_name") or p), "metadata": {"auth_mode": "oauth_device", "verified": True, "avatar_url": str(res.get("avatar_url") or "")}, "credentials": dict(creds)}
                for p in targets
            }
            sync_uid = canonical_sync_user_id(principal)
            snap = get_store(state).upsert_accounts(sync_uid, updates, device_id=req.device_id)
            await broadcast_accounts_synced(state, sync_uid, int(snap["revision"]))
            return {"ok": True, "status": "authorized", "linked_providers": targets, "display_name": str(res.get("display_name") or "YouTube Account"), "username": str(res.get("username") or ""), "revision": snap["revision"]}
        return res

    return router
