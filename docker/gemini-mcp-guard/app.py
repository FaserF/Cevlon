"""Hardened OAuth 2.0 (HA OIDC) + domain-scoped MCP gateway for public MCPHub ($smart)."""

from __future__ import annotations

import json
import logging
import os
import re
import time
from collections import defaultdict, deque
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

import aiohttp
import jwt
import yaml
from aiohttp import web
from domain_router import (
    GatewayPolicy,
    load_gateway_policy,
    rewrite_call_tool,
    rewrite_initialize_response,
    rewrite_tools_list_response,
)

logging.basicConfig(level=logging.INFO, format="%(message)s")
logger = logging.getLogger("gemini-mcp-guard")

HTTP_SESSION_KEY = web.AppKey("http_session", aiohttp.ClientSession)
ALLOWED_METHODS = frozenset({"GET", "POST", "DELETE", "OPTIONS"})
SECURITY_HEADERS = {
    "X-Content-Type-Options": "nosniff",
    "Cache-Control": "no-store",
    "Referrer-Policy": "no-referrer",
    "X-Frame-Options": "DENY",
    "X-Robots-Tag": "noindex, nofollow",
}
FORWARD_REQ_HEADERS = (
    "accept",
    "content-type",
    "mcp-session-id",
    "mcp-protocol-version",
    "last-event-id",
)
FORWARD_RESP_HEADERS = (
    "content-type",
    "mcp-session-id",
    "mcp-protocol-version",
)


def _split_csv(value: str) -> set[str]:
    return {item.strip().lower() for item in value.split(",") if item.strip()}


def load_denylist(path: Path) -> list[re.Pattern[str]]:
    data = yaml.safe_load(path.read_text(encoding="utf-8")) or {}
    return [
        re.compile(str(p), re.IGNORECASE) for p in data.get("denied_tool_patterns", [])
    ]


def _apply_security_headers(resp: web.StreamResponse) -> web.StreamResponse:
    for key, val in SECURITY_HEADERS.items():
        resp.headers[key] = val
    return resp


class JwksVerifier:
    """Validates RS256 Bearer JWTs against the configured OIDC JWKS endpoint."""

    def __init__(
        self,
        issuer: str,
        jwks_url: str,
        allowed_subs: set[str],
        allowed_emails: set[str],
        ttl_seconds: int = 300,
    ) -> None:
        self.issuer = issuer.rstrip("/")
        self.jwks_url = jwks_url
        self.allowed_subs = allowed_subs
        self.allowed_emails = allowed_emails
        self.ttl_seconds = ttl_seconds
        self._keys: dict[str, Any] = {}
        self._fetched_at: float = 0.0

    async def _refresh_jwks(
        self, session: aiohttp.ClientSession, force: bool = False
    ) -> None:
        now = time.monotonic()
        if not force and self._keys and (now - self._fetched_at) < self.ttl_seconds:
            return
        async with session.get(
            self.jwks_url, timeout=aiohttp.ClientTimeout(total=8)
        ) as resp:
            resp.raise_for_status()
            payload = await resp.json()
        keys: dict[str, Any] = {}
        for jwk in payload.get("keys", []):
            kid = jwk.get("kid")
            if kid:
                keys[str(kid)] = jwt.algorithms.RSAAlgorithm.from_jwk(json.dumps(jwk))
        if not keys:
            raise ValueError("JWKS response contained no RSA signing keys")
        self._keys = keys
        self._fetched_at = now

    async def verify(
        self, session: aiohttp.ClientSession, token: str
    ) -> dict[str, Any]:
        header = jwt.get_unverified_header(token)
        if header.get("alg") != "RS256":
            raise jwt.InvalidTokenError("Unsupported JWT signing algorithm")
        kid = header.get("kid")
        await self._refresh_jwks(session)
        key = self._keys.get(str(kid)) if kid else None
        if key is None:
            await self._refresh_jwks(session, force=True)
            key = self._keys.get(str(kid)) if kid else None
        if key is None and len(self._keys) == 1:
            key = next(iter(self._keys.values()))
        if key is None:
            raise jwt.InvalidTokenError("Unknown JWT signing key id")

        claims = jwt.decode(
            token,
            key=key,
            algorithms=["RS256"],
            issuer=self.issuer,
            options={"verify_aud": False, "require": ["exp", "iss", "sub"]},
            leeway=30,
        )
        return dict(claims)

    def is_authorized(self, claims: dict[str, Any]) -> bool:
        """Fail-closed allowlist check: denies all if neither subs nor emails are configured."""
        if not self.allowed_subs and not self.allowed_emails:
            return False
        sub = str(claims.get("sub", "")).strip().lower()
        email = str(claims.get("email", "")).strip().lower()
        if self.allowed_subs and sub in self.allowed_subs:
            return True
        return bool(self.allowed_emails and email and email in self.allowed_emails)


class SlidingWindowLimiter:
    """In-memory per-subject sliding-window rate limiter."""

    def __init__(self, limit_per_minute: int) -> None:
        self.limit = max(1, limit_per_minute)
        self._hits: dict[str, deque[float]] = defaultdict(deque)

    def allow(self, key: str) -> bool:
        now = time.monotonic()
        cutoff = now - 60.0
        bucket = self._hits[key]
        while bucket and bucket[0] < cutoff:
            bucket.popleft()
        if len(bucket) >= self.limit:
            return False
        bucket.append(now)
        return True


def _audit(
    *,
    sub: str,
    client_id: str,
    rpc_method: str,
    tool_name: str,
    action: str,
    status: int,
    latency_ms: int,
) -> None:
    record = {
        "timestamp": datetime.now(UTC).isoformat(),
        "sub": sub,
        "client_id": client_id,
        "rpc_method": rpc_method,
        "tool_name": tool_name,
        "action": action,
        "status": status,
        "latency_ms": latency_ms,
    }
    logger.info(json.dumps(record, separators=(",", ":")))


def _unauthorized_response(public_base_url: str, description: str) -> web.Response:
    metadata_url = f"{public_base_url}/.well-known/oauth-protected-resource/mcp/$smart"
    resp = web.json_response(
        {
            "error": "invalid_token",
            "error_description": description,
            "resource_metadata": metadata_url,
        },
        status=401,
        headers={
            "WWW-Authenticate": (
                f'Bearer error="invalid_token", error_description="{description}", '
                f'resource_metadata="{metadata_url}"'
            )
        },
    )
    return _apply_security_headers(resp)  # type: ignore[return-value]


def _mcp_tool_error(req_id: Any, message: str, status: int = 200) -> web.Response:
    """Return MCP tool result error so clients display actionable text instead of blank errors."""
    resp = web.json_response(
        {
            "jsonrpc": "2.0",
            "id": req_id,
            "result": {"isError": True, "content": [{"type": "text", "text": message}]},
        },
        status=status,
    )
    return _apply_security_headers(resp)  # type: ignore[return-value]


def _process_request_body(
    body: bytes,
    policy: GatewayPolicy,
    denylist_patterns: list[re.Pattern[str]],
) -> tuple[bytes, str, str, tuple[Any, str] | None]:
    """Rewrite domain gateway tools/call items in single or batched JSON-RPC payloads."""
    try:
        parsed = json.loads(body.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError):
        return body, "invalid_json", "", None

    is_batch = isinstance(parsed, list)
    items = parsed if is_batch else ([parsed] if isinstance(parsed, dict) else [])
    new_items: list[Any] = []
    rpc_method = ""
    tool_name = ""
    changed = False
    for item in items:
        if not isinstance(item, dict):
            new_items.append(item)
            continue
        method = str(item.get("method", ""))
        rpc_method = method
        if method == "tools/call":
            rewritten, audit_name, err = rewrite_call_tool(
                item, policy, denylist_patterns
            )
            tool_name = audit_name
            if err is not None:
                return body, method, audit_name, err
            new_items.append(rewritten)
            changed = changed or (rewritten is not item)
        else:
            new_items.append(item)
    if not changed:
        return body, rpc_method, tool_name, None
    out_obj = new_items if is_batch else new_items[0]
    return json.dumps(out_obj).encode("utf-8"), rpc_method, tool_name, None


def create_app(config: dict[str, Any] | None = None) -> web.Application:
    cfg = config or {}
    upstream_base = str(
        cfg.get("upstream_base", os.getenv("MCPHUB_INTERNAL_URL", "http://mcphub:3000"))
    ).rstrip("/")
    upstream_token = str(cfg.get("upstream_token", os.getenv("MCPHUB_TOKEN", "")))
    if not upstream_token:
        raise RuntimeError("MCPHUB_TOKEN is required (fail-closed startup guard)")

    public_base = str(cfg.get("public_base", os.getenv("PUBLIC_BASE_URL", ""))).rstrip(
        "/"
    )
    oidc_issuer = str(cfg.get("oidc_issuer", os.getenv("OIDC_ISSUER", ""))).rstrip("/")
    oidc_jwks = str(
        cfg.get("oidc_jwks", os.getenv("OIDC_JWKS_URL", f"{oidc_issuer}/jwks"))
    )
    allowed_subs = cfg.get("allowed_subs")
    if allowed_subs is None:
        allowed_subs = _split_csv(os.getenv("OIDC_ALLOWED_SUBS", ""))
    allowed_emails = cfg.get("allowed_emails")
    if allowed_emails is None:
        allowed_emails = _split_csv(os.getenv("OIDC_ALLOWED_EMAILS", ""))
    rate_limit = int(cfg.get("rate_limit", os.getenv("RATE_LIMIT_PER_MIN", "60")))
    denylist_path = Path(
        str(cfg.get("denylist_path", os.getenv("DENYLIST_PATH", "/app/denylist.yaml")))
    )
    domains_path = Path(
        str(cfg.get("domains_path", os.getenv("DOMAINS_PATH", "/app/domains.yaml")))
    )

    patterns = cfg.get("denylist_patterns")
    if patterns is None:
        patterns = load_denylist(denylist_path) if denylist_path.exists() else []
    policy = cfg.get("gateway_policy")
    if policy is None:
        policy = (
            load_gateway_policy(domains_path)
            if domains_path.exists()
            else GatewayPolicy(re.compile(r"$^"), {}, {})
        )

    verifier = cfg.get("verifier") or JwksVerifier(
        issuer=oidc_issuer,
        jwks_url=oidc_jwks,
        allowed_subs=set(allowed_subs),
        allowed_emails=set(allowed_emails),
    )
    limiter = SlidingWindowLimiter(rate_limit)

    app = web.Application(client_max_size=4 * 1024 * 1024)

    async def on_startup(application: web.Application) -> None:
        application[HTTP_SESSION_KEY] = aiohttp.ClientSession(
            timeout=aiohttp.ClientTimeout(total=120, sock_read=120)
        )

    async def on_cleanup(application: web.Application) -> None:
        if HTTP_SESSION_KEY in application:
            await application[HTTP_SESSION_KEY].close()

    app.on_startup.append(on_startup)
    app.on_cleanup.append(on_cleanup)

    async def health(_request: web.Request) -> web.Response:
        return _apply_security_headers(web.json_response({"status": "ok"}))  # type: ignore[return-value]

    async def protected_resource_metadata(_request: web.Request) -> web.Response:
        return _apply_security_headers(  # type: ignore[return-value]
            web.json_response(
                {
                    "resource": f"{public_base}/mcp/$smart",
                    "authorization_servers": [oidc_issuer],
                    "scopes_supported": ["openid", "profile", "email"],
                    "bearer_methods_supported": ["header"],
                }
            )
        )

    async def proxy_smart(request: web.Request) -> web.StreamResponse:
        if request.method not in ALLOWED_METHODS:
            return _apply_security_headers(
                web.json_response({"error": "method_not_allowed"}, status=405)
            )
        if request.method == "OPTIONS":
            return _apply_security_headers(web.Response(status=204))

        started = time.monotonic()
        auth_header = request.headers.get("Authorization", "")
        if not auth_header.startswith("Bearer "):
            return _unauthorized_response(public_base, "No authorization provided")
        token = auth_header[7:].strip()
        if not token or len(token) > 8192:
            return _unauthorized_response(public_base, "Invalid bearer token")

        session = app[HTTP_SESSION_KEY]
        try:
            claims = await verifier.verify(session, token)
        except (jwt.InvalidTokenError, ValueError, aiohttp.ClientError, TimeoutError):
            return _unauthorized_response(
                public_base, "Invalid or expired bearer token"
            )

        sub = str(claims.get("sub", "unknown"))
        client_id = str(claims.get("azp") or claims.get("client_id") or "")
        if not verifier.is_authorized(claims):
            _audit(
                sub=sub,
                client_id=client_id,
                rpc_method="",
                tool_name="",
                action="forbidden_sub",
                status=403,
                latency_ms=int((time.monotonic() - started) * 1000),
            )
            return _apply_security_headers(
                web.json_response({"error": "forbidden"}, status=403)
            )

        if not limiter.allow(sub):
            _audit(
                sub=sub,
                client_id=client_id,
                rpc_method="",
                tool_name="",
                action="rate_limited",
                status=429,
                latency_ms=int((time.monotonic() - started) * 1000),
            )
            return _apply_security_headers(
                web.json_response({"error": "rate_limit_exceeded"}, status=429)
            )

        body = await request.read()
        rpc_method = ""
        tool_name = ""
        if body and request.method == "POST":
            body, rpc_method, tool_name, err = _process_request_body(
                body, policy, patterns
            )
            if err is not None:
                req_id, msg = err
                _audit(
                    sub=sub,
                    client_id=client_id,
                    rpc_method=rpc_method,
                    tool_name=tool_name,
                    action="denied_tool",
                    status=200,
                    latency_ms=int((time.monotonic() - started) * 1000),
                )
                return _mcp_tool_error(req_id, msg)

        upstream_headers = {
            name: request.headers[name]
            for name in FORWARD_REQ_HEADERS
            if name in request.headers
        }
        upstream_headers["Authorization"] = f"Bearer {upstream_token}"
        target_url = f"{upstream_base}/mcp/$smart"
        if request.query_string:
            target_url = f"{target_url}?{request.query_string}"

        async with session.request(
            request.method,
            target_url,
            data=body if body else None,
            headers=upstream_headers,
        ) as upstream_resp:
            resp_headers = {
                name: upstream_resp.headers[name]
                for name in FORWARD_RESP_HEADERS
                if name in upstream_resp.headers
            }
            content_type = upstream_resp.headers.get("Content-Type", "")
            is_rewrite_method = rpc_method in {"tools/list", "initialize"}
            if is_rewrite_method and (
                "application/json" in content_type
                or "text/event-stream" in content_type
            ):
                raw = await upstream_resp.read()
                rewritten = (
                    rewrite_tools_list_response(raw, policy)
                    if rpc_method == "tools/list"
                    else rewrite_initialize_response(raw)
                )
                _audit(
                    sub=sub,
                    client_id=client_id,
                    rpc_method=rpc_method,
                    tool_name="",
                    action="allowed_rewritten",
                    status=upstream_resp.status,
                    latency_ms=int((time.monotonic() - started) * 1000),
                )
                return _apply_security_headers(
                    web.Response(
                        body=rewritten,
                        status=upstream_resp.status,
                        headers=resp_headers,
                    )
                )

            stream_resp = _apply_security_headers(
                web.StreamResponse(status=upstream_resp.status, headers=resp_headers)
            )
            await stream_resp.prepare(request)
            async for chunk in upstream_resp.content.iter_any():
                await stream_resp.write(chunk)
            await stream_resp.write_eof()
            _audit(
                sub=sub,
                client_id=client_id,
                rpc_method=rpc_method,
                tool_name=tool_name,
                action="allowed",
                status=upstream_resp.status,
                latency_ms=int((time.monotonic() - started) * 1000),
            )
            return stream_resp

    app.router.add_get("/health", health)
    app.router.add_get(
        "/.well-known/oauth-protected-resource", protected_resource_metadata
    )
    app.router.add_get(
        "/.well-known/oauth-protected-resource/mcp/$smart", protected_resource_metadata
    )
    app.router.add_route("*", "/mcp/$smart", proxy_smart)
    return app
