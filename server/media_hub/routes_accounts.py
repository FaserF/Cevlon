# SPDX-License-Identifier: GPL-3.0-only
"""Central Account Sync REST routes behind unified HA OIDC SSO."""

from __future__ import annotations

import logging
import os
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends, HTTPException, Query
from pydantic import BaseModel, Field

from .account_sync import AccountSyncStore, normalize_sync_provider
from .auth import AuthPrincipal
from .routes_accounts_helpers import broadcast_accounts_synced, canonical_sync_user_id
from .routes_accounts_providers import build_accounts_providers_router

_LOGGER = logging.getLogger("media_hub.routes_accounts")


class AccountEntryPayload(BaseModel):
    enabled: bool = True
    deleted: bool = False
    server_url: str = ""
    account_id: str = ""
    username: str = ""
    display_name: str = ""
    metadata: dict[str, Any] = Field(default_factory=dict)
    devices: list[dict[str, Any]] = Field(default_factory=list)
    credentials: dict[str, Any] | None = None
    updated_at: float | None = None
    force: bool = False


class AccountSyncBatchRequest(BaseModel):
    device_id: str = Field(default="", max_length=64)
    accounts: dict[str, AccountEntryPayload] = Field(default_factory=dict)


def _get_store(state: Any) -> AccountSyncStore:
    store = getattr(state, "account_sync", None)
    if isinstance(store, AccountSyncStore):
        return store
    data_dir = Path(os.getenv("DATA_DIR", "/data"))
    secret = getattr(getattr(state, "auth", None), "_secret", b"dev-account-sync-secret")
    store = AccountSyncStore(data_dir / "account_sync.enc", secret)
    state.account_sync = store
    return store


def _require_non_guest(principal: AuthPrincipal) -> AuthPrincipal:
    if principal.role == "guest":
        raise HTTPException(
            status_code=403,
            detail="Central account sync requires an authenticated HA OIDC or owner session",
        )
    return principal


def build_accounts_router(state: Any, get_user: Any) -> APIRouter:
    """Create `/api/v1/accounts/sync` routes for cross-device launcher account sync."""
    router = APIRouter()
    user_dep = Depends(get_user)

    # Register static provider auth routes before dynamic `{provider}` paths.
    router.include_router(build_accounts_providers_router(state, get_user, _get_store, _require_non_guest))

    @router.get("/api/v1/accounts/sync")
    async def pull_synced_accounts(
        since_rev: int = Query(default=0, ge=0),
        include_secrets: bool = Query(default=False),
        principal: AuthPrincipal = user_dep,
    ) -> dict[str, Any]:
        _require_non_guest(principal)
        store = _get_store(state)
        return store.get_snapshot(
            canonical_sync_user_id(principal),
            since_rev=since_rev,
            include_secrets=include_secrets,
        )

    @router.put("/api/v1/accounts/sync")
    @router.post("/api/v1/accounts/sync")
    async def push_synced_accounts(
        req: AccountSyncBatchRequest,
        include_secrets: bool = Query(default=False),
        principal: AuthPrincipal = user_dep,
    ) -> dict[str, Any]:
        _require_non_guest(principal)
        store = _get_store(state)
        updates = {prov: entry.model_dump(exclude_none=True) for prov, entry in req.accounts.items()}
        try:
            sync_uid = canonical_sync_user_id(principal)
            snapshot = store.upsert_accounts(
                sync_uid,
                updates,
                device_id=req.device_id,
                include_secrets=include_secrets,
            )
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        if hasattr(state, "ws_bus") and state.ws_bus is not None:
            try:
                await state.ws_bus.broadcast(
                    "accounts_synced",
                    {"user_id": sync_uid, "revision": snapshot["revision"]},
                )
            except Exception as exc:  # noqa: BLE001
                _LOGGER.debug("ws_bus accounts_synced broadcast failed: %s", exc)
        return snapshot

    @router.get("/api/v1/accounts/sync/{provider}")
    async def get_synced_account(
        provider: str,
        include_secrets: bool = Query(default=False),
        principal: AuthPrincipal = user_dep,
    ) -> dict[str, Any]:
        _require_non_guest(principal)
        try:
            norm = normalize_sync_provider(provider)
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        entry = _get_store(state).get_account(canonical_sync_user_id(principal), norm, include_secrets=include_secrets)
        if entry is None:
            raise HTTPException(status_code=404, detail=f"No synced account for provider '{norm}'")
        return entry

    @router.put("/api/v1/accounts/sync/{provider}")
    async def upsert_synced_account(
        provider: str,
        req: AccountEntryPayload,
        device_id: str = Query(default="", max_length=64),
        include_secrets: bool = Query(default=False),
        principal: AuthPrincipal = user_dep,
    ) -> dict[str, Any]:
        _require_non_guest(principal)
        try:
            norm = normalize_sync_provider(provider)
            snapshot = _get_store(state).upsert_accounts(
                canonical_sync_user_id(principal),
                {norm: req.model_dump(exclude_none=True)},
                device_id=device_id,
                include_secrets=include_secrets,
            )
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        return {
            "ok": True,
            "revision": snapshot["revision"],
            "account": snapshot["accounts"].get(norm),
        }

    @router.delete("/api/v1/accounts/sync/{provider}")
    async def delete_synced_account(
        provider: str,
        device_id: str = Query(default="", max_length=64),
        principal: AuthPrincipal = user_dep,
    ) -> dict[str, Any]:
        _require_non_guest(principal)
        try:
            norm = normalize_sync_provider(provider)
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        sync_uid = canonical_sync_user_id(principal)
        res = _get_store(state).delete_account(sync_uid, norm, device_id=device_id)
        if hasattr(state, "users") and hasattr(state.users, "get_state") and norm in ("spotify", "youtube_music"):
            try:
                user_st = await state.users.get_state(sync_uid, role=principal.role)
                if isinstance(getattr(user_st, "linked_providers", None), dict) and norm in user_st.linked_providers:
                    user_st.linked_providers.pop(norm, None)
                    await state.users.persist_state(user_st)
            except Exception as exc:  # noqa: BLE001
                _LOGGER.debug("Failed clearing legacy linked_providers for %s: %s", norm, exc)
        await broadcast_accounts_synced(state, sync_uid, int(res.get("revision") or 0))
        return res

    @router.post("/api/v1/accounts/sync/github/device/start")
    async def github_device_start(principal: AuthPrincipal = user_dep) -> dict[str, Any]:
        _require_non_guest(principal)
        import asyncio

        from faserf_addon_sdk import AddonIssueReporter, IssueReporterSettings

        reporter = getattr(state, "issue_reporter", None) or AddonIssueReporter(
            IssueReporterSettings(app_name="Cevlon")
        )
        return await asyncio.to_thread(reporter.start_device_flow)

    @router.post("/api/v1/accounts/sync/github/device/poll")
    async def github_device_poll(body: dict[str, Any], principal: AuthPrincipal = user_dep) -> dict[str, Any]:
        _require_non_guest(principal)
        import asyncio

        from faserf_addon_sdk import AddonIssueReporter, IssueReporterSettings

        reporter = getattr(state, "issue_reporter", None) or AddonIssueReporter(
            IssueReporterSettings(app_name="Cevlon")
        )
        res = await asyncio.to_thread(reporter.poll_device_flow, str(body.get("device_code") or ""))
        if res.get("ok") and res.get("access_token"):
            user = dict(res.get("user") or {})
            login = str(user.get("login") or "")
            sync_uid = canonical_sync_user_id(principal)
            snap = _get_store(state).upsert_accounts(
                sync_uid,
                {
                    "github": {
                        "enabled": True,
                        "username": login,
                        "display_name": str(user.get("name") or login or "GitHub"),
                        "metadata": {"auth_mode": "device_flow", "avatar_url": str(user.get("avatar_url") or "")},
                        "credentials": {"access_token": str(res["access_token"])},
                    }
                },
                device_id=str(body.get("device_id") or "hub"),
            )
            await broadcast_accounts_synced(state, sync_uid, int(snap["revision"]))
            res.pop("access_token", None)
        return res

    return router
