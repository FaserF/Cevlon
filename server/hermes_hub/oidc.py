"""Multi-provider OpenID Connect (OIDC) PKCE S256 auth for Cevlon Hub (HA + Telegram)."""

from __future__ import annotations

import logging
import secrets
import time
from typing import Any
from urllib.parse import parse_qs, quote, urlencode, urlparse, urlunparse

from aiohttp import web
from faserf_addon_sdk import (
    MultiProviderOidcClient,
    OidcProviderSpec,
    resolve_request_origin,
)

from server.security_utils import validate_safe_redirect

from . import auth, config

logger = logging.getLogger("cevlon.oidc")

_TX_STORE: dict[str, dict[str, Any]] = {}
_TX_TTL = 300
_CACHE_TTL = 3600.0
SUPPORTED_PROVIDERS = ("telegram", "ha")
_STATE_SECRET = secrets.token_urlsafe(32)


def _prune_tx() -> None:
    now = time.time()
    for key in [k for k, v in _TX_STORE.items() if float(v.get("exp", 0)) < now]:
        _TX_STORE.pop(key, None)


def _external_origin(request: web.Request) -> str:
    base = f"{request.scheme or 'https'}://{request.host}".rstrip("/") if request.host else config.PUBLIC_URL.rstrip("/")
    return resolve_request_origin(request.headers, base)


def _build_spec(provider: str) -> OidcProviderSpec:
    norm = provider.strip().lower()
    if norm == "telegram":
        return OidcProviderSpec(
            provider_id="telegram",
            display_name=config.TELEGRAM_OIDC_PROVIDER_NAME,
            issuer_url=config.TELEGRAM_OIDC_ISSUER_URL,
            client_id=config.TELEGRAM_OIDC_CLIENT_ID,
            client_secret=config.TELEGRAM_OIDC_CLIENT_SECRET,
            scopes=config.TELEGRAM_OIDC_SCOPES,
            enabled=bool(config.AUTH_TELEGRAM_OIDC_ENABLED),
        )
    if norm == "ha":
        return OidcProviderSpec(
            provider_id="ha",
            display_name=config.OIDC_PROVIDER_NAME,
            issuer_url=config.OIDC_ISSUER_URL or config.resolve_oidc_issuer_url(),
            client_id=config.OIDC_CLIENT_ID,
            client_secret=config.OIDC_CLIENT_SECRET,
            scopes=config.OIDC_SCOPES,
            enabled=bool(config.OIDC_ENABLED),
        )
    raise web.HTTPNotFound(text=f"Unknown OIDC provider: {provider}")


def _build_client() -> MultiProviderOidcClient:
    providers = {pid: _build_spec(pid) for pid in SUPPORTED_PROVIDERS}
    return MultiProviderOidcClient(_STATE_SECRET, providers, cache_ttl_sec=_CACHE_TTL, state_ttl_sec=_TX_TTL)


_OIDC_CLIENT: MultiProviderOidcClient | None = None
_OIDC_FINGERPRINT: tuple[Any, ...] = ()


def _get_client() -> MultiProviderOidcClient:
    """Return a cached SDK OIDC client, rebuilding if runtime config values change."""
    global _OIDC_CLIENT, _OIDC_FINGERPRINT
    specs = tuple(_build_spec(pid) for pid in SUPPORTED_PROVIDERS)
    if _OIDC_CLIENT is None or specs != _OIDC_FINGERPRINT:
        _OIDC_CLIENT = MultiProviderOidcClient(
            _STATE_SECRET,
            {s.provider_id: s for s in specs},
            cache_ttl_sec=_CACHE_TTL,
            state_ttl_sec=_TX_TTL,
        )
        _OIDC_FINGERPRINT = specs
    return _OIDC_CLIENT


def _configured_providers() -> list[dict[str, str]]:
    return [
        {
            "id": spec.provider_id,
            "name": spec.display_name,
            "issuer_url": spec.canonical_issuer,
            "login_path": f"/api/auth/oidc/{spec.provider_id}/login",
        }
        for spec in _get_client().configured_providers()
    ]


async def oidc_config(_request: web.Request) -> web.Response:
    """Return public OIDC configuration for the PWA/app login gate."""
    client = _get_client()
    ha = client.get_provider("ha")
    tg = client.get_provider("telegram")
    return web.json_response(
        {
            "enabled": ha.is_configured,
            "force_sso": bool(ha.is_configured and config.OIDC_FORCE_SSO),
            "seamless_sso": bool(ha.is_configured and config.OIDC_SEAMLESS_SSO),
            "issuer_url": ha.canonical_issuer if ha.is_configured else "",
            "provider_name": ha.display_name,
            "telegram_oidc_enabled": tg.is_configured,
            "telegram_auto_sso": bool(tg.is_configured and config.AUTH_TELEGRAM_AUTO_SSO),
            "telegram_legacy_widget_enabled": config.AUTH_TELEGRAM_LEGACY_WIDGET_ENABLED,
            "oidc_providers": _configured_providers(),
        }
    )


def _is_safe_native_redirect(uri: str) -> bool:
    """Allow RFC 8252 loopback URIs, Hermes/Cevlon app custom schemes, and trusted hosts."""
    u = uri.strip().lower()
    if u.startswith(("hermes://", "hermeslink://", "cevlon://", "http://127.0.0.1", "http://[::1]")):
        return True
    return auth._is_safe_redirect(uri)


async def _start_login(
    request: web.Request,
    provider: str,
    *,
    legacy_alias: bool = False,
) -> web.Response:
    client = _get_client()
    spec = client.get_provider(provider) if provider in SUPPORTED_PROVIDERS else _build_spec(provider)
    if not spec.is_configured:
        raise web.HTTPNotFound(text=f"OIDC provider '{provider}' is not enabled")

    _prune_tx()
    origin = _external_origin(request)
    callback_uri = (
        f"{origin}/api/auth/oidc/callback"
        if (legacy_alias and provider == "ha")
        else f"{origin}/api/auth/oidc/{provider}/callback"
    )
    try:
        auth_url = await client.build_authorize_url(provider, callback_uri)
    except ValueError as exc:
        logger.warning("OIDC (%s) authorize URL validation failed: %s", provider, exc)
        raise web.HTTPBadGateway(text="Invalid OIDC configuration") from exc
    except Exception as exc:
        logger.exception("OIDC (%s) discovery failed", provider)
        raise web.HTTPBadGateway(text="OIDC discovery failed") from exc

    parsed = urlparse(auth_url)
    qs = parse_qs(parsed.query)
    state = (qs.get("state") or [""])[0]
    prompt = request.query.get("prompt", "").strip()
    if prompt:
        qs["prompt"] = [prompt]
        auth_url = urlunparse(parsed._replace(query=urlencode(qs, doseq=True)))

    _TX_STORE[state] = {
        "provider": provider,
        "native": request.query.get("native", "").strip() in ("1", "true", "yes"),
        "native_redirect": request.query.get("redirect_uri", "").strip(),
        "exp": time.time() + _TX_TTL,
    }
    raise web.HTTPFound(auth_url)


async def _finish_callback(request: web.Request, provider: str) -> web.Response:
    client = _get_client()
    spec = client.get_provider(provider) if provider in SUPPORTED_PROVIDERS else _build_spec(provider)
    if not spec.is_configured:
        raise web.HTTPNotFound(text=f"OIDC provider '{provider}' is not enabled")
    error = request.query.get("error")
    if error:
        safe_err_url = validate_safe_redirect(
            f"/?choose=1&oidc_error={quote(error, safe='')}",
            fallback="/?choose=1&oidc_error=auth_failed",
        )
        raise web.HTTPFound(safe_err_url)
    code = request.query.get("code", "")
    state = request.query.get("state", "")
    tx = _TX_STORE.pop(state, None)
    if not code or not tx or tx.get("provider") != provider or float(tx.get("exp", 0)) < time.time():
        raise web.HTTPFound("/?choose=1&oidc_error=invalid_state")

    try:
        _pid, claims = await client.exchange_code(code, state, expected_provider=provider)
    except ValueError as exc:
        logger.warning("OIDC (%s) validation failed: %s", provider, exc)
        raise web.HTTPFound("/?choose=1&oidc_error=invalid_id_token") from exc
    except Exception as exc:
        logger.warning("OIDC (%s) token exchange failed: %s", provider, exc)
        raise web.HTTPFound("/?choose=1&oidc_error=token_exchange_failed") from exc

    allowed_ids = [u.strip() for u in config.ALLOWED_USER_ID.split(",") if u.strip()]
    if provider == "telegram":
        tg_id = str(claims.get("id") or "").strip()
        if not tg_id or not auth.is_allowed(tg_id):
            logger.warning("Telegram OIDC rejected for unauthorized id: %s", tg_id)
            raise web.HTTPFound("/?choose=1&oidc_error=unauthorized_user")
        user_id = tg_id
    else:
        sub = str(claims.get("sub") or "").strip()
        if config.OIDC_ALLOWED_SUBS and sub not in config.OIDC_ALLOWED_SUBS:
            raise web.HTTPFound("/?choose=1&oidc_error=unauthorized_user")
        raw_emails: list[str] = []
        if claims.get("email"):
            raw_emails.append(str(claims["email"]).strip().lower())
        if isinstance(claims.get("emails"), list):
            raw_emails.extend(str(e).strip().lower() for e in claims["emails"] if e)
        if config.OIDC_ALLOWED_EMAILS and not any(e in config.OIDC_ALLOWED_EMAILS for e in raw_emails):
            raise web.HTTPFound("/?choose=1&oidc_error=unauthorized_email")
        raw_groups: list[str] = []
        g_claim = claims.get("groups")
        if isinstance(g_claim, list):
            raw_groups.extend(str(g).strip().lower() for g in g_claim if g)
        elif isinstance(g_claim, str):
            raw_groups.extend(g.strip().lower() for g in g_claim.split(",") if g.strip())
        if config.OIDC_ALLOWED_GROUPS and not any(g in config.OIDC_ALLOWED_GROUPS for g in raw_groups):
            raise web.HTTPFound("/?choose=1&oidc_error=unauthorized_group")
        if not allowed_ids:
            raise web.HTTPServiceUnavailable(text="TELEGRAM_ALLOWED_USER_ID not configured")
        user_id = allowed_ids[0]

    native_redirect = str(tx.get("native_redirect") or "").strip()
    if tx.get("native") and native_redirect and _is_safe_native_redirect(native_redirect):
        token = quote(auth.make_session(user_id), safe="")
        sep = "&" if "?" in native_redirect else "?"
        parsed_native = urlparse(native_redirect)
        if parsed_native.scheme.lower() in ("http", "https"):
            origin = f"{parsed_native.scheme.lower()}://{parsed_native.netloc.lower()}"
            safe_native = validate_safe_redirect(native_redirect, allowed_origins=(origin,), fallback="")
            if not safe_native:
                raise web.HTTPFound("/?choose=1&oidc_error=invalid_redirect")
            raise web.HTTPFound(f"{safe_native}{sep}token={token}")
        raise web.HTTPFound(f"{native_redirect}{sep}token={token}")

    resp = web.HTTPFound("/")
    auth.set_session_cookie(resp, user_id, request)
    return resp


async def oidc_login(request: web.Request) -> web.Response:
    """Backwards-compatible alias for HA OIDC login."""
    return await _start_login(request, "ha", legacy_alias=True)


async def oidc_callback(request: web.Request) -> web.Response:
    """Backwards-compatible alias for HA OIDC callback."""
    return await _finish_callback(request, "ha")


async def oidc_provider_login(request: web.Request) -> web.Response:
    """Start PKCE OIDC login for ``telegram`` or ``ha``."""
    return await _start_login(request, request.match_info["provider"])


async def oidc_provider_callback(request: web.Request) -> web.Response:
    """Complete PKCE OIDC callback for ``telegram`` or ``ha``."""
    return await _finish_callback(request, request.match_info["provider"])
