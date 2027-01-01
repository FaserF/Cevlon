# SPDX-License-Identifier: GPL-3.0-only
"""Single-use short-TTL Hub provisioning claim endpoints for zero-secret ADB setup."""

from __future__ import annotations

import os
import secrets
import time
from dataclasses import dataclass, field
from typing import TYPE_CHECKING, Any

from fastapi import APIRouter, HTTPException, Request, Response
from pydantic import BaseModel, Field

from .auth import SESSION_COOKIE_NAME, AuthPrincipal
from .routes_auth_helpers import NO_CACHE_HEADERS

if TYPE_CHECKING:
    from .main import MediaHubState

DEFAULT_TTL_SECONDS = 60
MIN_TTL_SECONDS = 15
MAX_TTL_SECONDS = 120
MAX_PENDING_CLAIMS = 32
_LOOPBACK_HOSTS = frozenset({"127.0.0.1", "::1", "localhost"})


@dataclass
class PendingProvisionClaim:
    code: str
    principal: AuthPrincipal
    device_name: str
    config_patch: dict[str, Any]
    cinema_servers: list[dict[str, Any]]
    expires_at: float
    created_at: float = field(default_factory=time.monotonic)


class ProvisionClaimStore:
    """In-memory single-use store for short-lived ADB device provisioning claims."""

    def __init__(self, *, max_pending: int = MAX_PENDING_CLAIMS) -> None:
        self._claims: dict[str, PendingProvisionClaim] = {}
        self._max_pending = max_pending

    def _prune(self, now: float) -> None:
        expired = [k for k, v in self._claims.items() if v.expires_at <= now]
        for key in expired:
            self._claims.pop(key, None)

    def create(
        self,
        principal: AuthPrincipal,
        *,
        device_name: str = "Android Device",
        config_patch: dict[str, Any] | None = None,
        cinema_servers: list[dict[str, Any]] | None = None,
        ttl_seconds: int = DEFAULT_TTL_SECONDS,
    ) -> PendingProvisionClaim:
        now = time.monotonic()
        self._prune(now)
        while len(self._claims) >= self._max_pending:
            oldest_key = min(self._claims, key=lambda k: self._claims[k].created_at)
            self._claims.pop(oldest_key, None)
        ttl = max(MIN_TTL_SECONDS, min(MAX_TTL_SECONDS, int(ttl_seconds)))
        code = secrets.token_urlsafe(24)
        claim = PendingProvisionClaim(
            code=code,
            principal=principal,
            device_name=(device_name or "Android Device").strip()[:80] or "Android Device",
            config_patch=dict(config_patch or {}),
            cinema_servers=[dict(item) for item in (cinema_servers or []) if isinstance(item, dict)],
            expires_at=now + ttl,
            created_at=now,
        )
        self._claims[code] = claim
        return claim

    def consume(self, code: str) -> PendingProvisionClaim | None:
        cleaned = (code or "").strip()
        if not cleaned:
            return None
        now = time.monotonic()
        claim = self._claims.pop(cleaned, None)
        self._prune(now)
        if claim is None or claim.expires_at <= now:
            return None
        return claim


class ProvisionClaimRequest(BaseModel):
    device_name: str = "Android Device"
    config_patch: dict[str, Any] = Field(default_factory=dict)
    cinema_servers: list[dict[str, Any]] = Field(default_factory=list)
    ttl_seconds: int = DEFAULT_TTL_SECONDS


class ProvisionRedeemRequest(BaseModel):
    code: str
    device_name: str | None = None


def _has_proxy_headers(request: Request) -> bool:
    return any(
        bool(request.headers.get(h, "").strip())
        for h in ("x-forwarded-for", "x-forwarded-host", "cf-connecting-ip", "cf-ray")
    )


def _has_explicit_auth(request: Request) -> bool:
    return any(
        bool(val)
        for val in (
            request.headers.get("authorization", "").strip(),
            request.headers.get("x-auth-token", "").strip(),
            request.cookies.get(SESSION_COOKIE_NAME, "").strip(),
        )
    )


def _is_direct_loopback(request: Request) -> bool:
    if _has_proxy_headers(request):
        return False
    client = request.client
    return bool(client and client.host in _LOOPBACK_HOSTS)


def _authorize_claim_issuer(state: MediaHubState, request: Request) -> AuthPrincipal:
    if _has_proxy_headers(request) and not _has_explicit_auth(request):
        raise HTTPException(status_code=401, detail="Owner authentication or direct loopback required")
    sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
    principal = state.auth.resolve_request(request, supervisor_token=sup_tok)
    if principal is not None:
        if not principal.is_admin:
            raise HTTPException(status_code=403, detail="Owner role required to mint provisioning claims")
        return principal
    if _is_direct_loopback(request):
        return AuthPrincipal(
            user_id="local:admin",
            role="owner",
            provider="local",
            account_handle="admin",
            display_name="Owner",
        )
    raise HTTPException(status_code=401, detail="Owner authentication or direct loopback required")


def build_provision_claim_router(
    state: MediaHubState,
    store: ProvisionClaimStore | None = None,
) -> APIRouter:
    """Mount `/api/v1/auth/provision-claim` and `/api/v1/auth/provision-redeem`."""
    router = APIRouter()
    claim_store = store or ProvisionClaimStore()

    @router.post("/api/v1/auth/provision-claim")
    async def create_provision_claim(
        body: ProvisionClaimRequest,
        request: Request,
        response: Response,
    ) -> dict[str, Any]:
        principal = _authorize_claim_issuer(state, request)
        ttl = max(MIN_TTL_SECONDS, min(MAX_TTL_SECONDS, int(body.ttl_seconds)))
        claim = claim_store.create(
            principal,
            device_name=body.device_name,
            config_patch=body.config_patch,
            cinema_servers=body.cinema_servers,
            ttl_seconds=ttl,
        )
        response.headers.update(NO_CACHE_HEADERS)
        return {"code": claim.code, "expires_in": ttl}

    @router.post("/api/v1/auth/provision-redeem")
    async def redeem_provision_claim(
        body: ProvisionRedeemRequest,
        response: Response,
    ) -> dict[str, Any]:
        claim = claim_store.consume(body.code)
        if claim is None:
            raise HTTPException(status_code=404, detail="Invalid or expired provisioning code")
        dev_name = (body.device_name or claim.device_name or "Android Device").strip()[:80] or "Android Device"
        token = state.auth.issue_device_token(claim.principal, device_name=dev_name)
        patch = dict(claim.config_patch)
        patch["media_hub_token"] = token
        if not str(patch.get("hermes_token") or "").strip():
            patch["hermes_token"] = token
        response.headers.update(NO_CACHE_HEADERS)
        return {
            "token": token,
            "device_name": dev_name,
            "config_patch": patch,
            "cinema_servers": claim.cinema_servers,
        }

    return router
