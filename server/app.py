# SPDX-License-Identifier: GPL-3.0-only
"""Unified single-process FastAPI ASGI server for Cevlon Super-App Hub (:8198)."""

from __future__ import annotations

import asyncio
import logging
import os
import re
from collections.abc import AsyncIterator, Iterator
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Any

import aiohttp
import httpx
from aiohttp import WSMsgType
from fastapi import APIRouter, FastAPI, Request, WebSocket
from fastapi.middleware.gzip import GZipMiddleware
from fastapi.responses import JSONResponse, Response, StreamingResponse
from fastapi.routing import APIRoute, APIWebSocketRoute
from starlette.websockets import WebSocketDisconnect

from server.common.http_pool import close_http_client, get_http_client
from server.config import (
    FEATURE_FLAG_KEYS,
    env_bool,
    get_app_identity,
    get_feature_flags,
    get_stream_gateway_url,
    get_subapp_yaml_config,
    get_upstream_hub_url,
)
from server.gateway_subapps import register_subapp_routes
from server.subapps import load_subapp_config, rewrite_sso_set_cookie

__all__ = [
    "FEATURE_FLAG_KEYS",
    "app",
    "assert_no_duplicate_routes",
    "create_unified_app",
    "env_bool",
    "get_feature_flags",
    "list_flat_routes",
]

log = logging.getLogger("hub.app")

HOP_BY_HOP_HEADERS = frozenset(
    {
        "connection",
        "keep-alive",
        "proxy-authenticate",
        "proxy-authorization",
        "te",
        "trailers",
        "transfer-encoding",
        "upgrade",
        "host",
    }
)
UNTRUSTED_PROXY_HEADERS = frozenset(
    {
        "x-ingress-path",
        "x-forwarded-prefix",
        "x-forwarded-for",
        "x-forwarded-host",
        "x-forwarded-proto",
    }
)
_NORM_PARAM_RE = re.compile(r"\{([a-zA-Z_][a-zA-Z0-9_]*)(?::[^}]+)?\}")
_SENSITIVE_QUERY_RE = re.compile(
    r"([?&](?:api[_-]?key|token|auth|access[_-]?token|password|secret|x-emby-token)=)[^&]+",
    re.IGNORECASE,
)


def _redact_url(url: str) -> str:
    return _SENSITIVE_QUERY_RE.sub(r"\1[REDACTED]", url)


def _normalize_route_path(path: str) -> str:
    return _NORM_PARAM_RE.sub(lambda m: f"{{{m.group(1)}}}", path)


def _iter_flat_routes(routes: Any, prefix: str = "") -> Iterator[tuple[Any, str]]:
    """Recursively flatten FastAPI 0.170+ lazy ``_IncludedRouter`` wrappers."""
    for route in routes:
        orig = getattr(route, "original_router", None)
        if orig is not None:
            ctx_prefix = getattr(getattr(route, "include_context", None), "prefix", "") or ""
            yield from _iter_flat_routes(orig.routes, prefix + ctx_prefix)
        else:
            yield route, prefix + (getattr(route, "path", "") or "")


def list_flat_routes(target_app: FastAPI) -> list[tuple[str, str]]:
    """Return sorted ``(method_or_WS, normalized_path)`` pairs across the full app."""
    found: set[tuple[str, str]] = set()
    for route, full_path in _iter_flat_routes(target_app.routes):
        norm = _normalize_route_path(full_path)
        if isinstance(route, APIWebSocketRoute):
            found.add(("WS", norm))
        elif isinstance(route, APIRoute):
            for method in route.methods or ():
                if method not in ("HEAD", "OPTIONS"):
                    found.add((method, norm))
    return sorted(found)


def assert_no_duplicate_routes(target_app: FastAPI) -> None:
    """Raise RuntimeError if any two API or WebSocket routes collide on (method, normalized_path)."""
    seen: dict[tuple[str, str], str] = {}
    dupes: list[str] = []
    for route, full_path in _iter_flat_routes(target_app.routes):
        norm = _normalize_route_path(full_path)
        ep = getattr(route, "endpoint", None)
        owner = f"{ep.__module__}.{ep.__name__}" if ep else type(route).__name__
        if isinstance(route, APIWebSocketRoute):
            key = ("WS", norm)
            if key in seen:
                dupes.append(f"WS {key[1]}: {seen[key]} vs {owner}")
            else:
                seen[key] = owner
        elif isinstance(route, APIRoute):
            for method in sorted(route.methods or ()):
                if method in ("HEAD", "OPTIONS"):
                    continue
                key = (method, norm)
                if key in seen:
                    dupes.append(f"{method} {norm}: {seen[key]} vs {owner}")
                else:
                    seen[key] = owner
    if dupes:
        raise RuntimeError("Duplicate routes detected in unified FastAPI app:\n  - " + "\n  - ".join(dupes))


_STREAMING_PREFIXES: tuple[str, ...] = (
    "/api/v1/stream/",
    "/api/v1/playback/stream",
    "/api/v1/video/proxy",
    "/api/v1/audio/stream",
    "/api/v1/shorts/proxy",
    "/api/media/stream_redirect",
)


def _is_streaming_path(path: str) -> bool:
    return any(path.startswith(prefix) for prefix in _STREAMING_PREFIXES)


def _is_trusted_proxy_ip(client_host: str | None) -> bool:
    if not client_host:
        return False
    import ipaddress

    raw_cidrs = os.environ.get("TRUSTED_PROXY_CIDRS", "127.0.0.1/32,::1/128")
    try:
        peer = ipaddress.ip_address(client_host.strip().split("%")[0])
    except ValueError:
        return False
    for part in raw_cidrs.split(","):
        cidr = part.strip()
        if not cidr:
            continue
        try:
            if peer in ipaddress.ip_network(cidr, strict=False):
                return True
        except ValueError:
            continue
    return False


def _build_proxy_headers(headers: Any, scheme: str, host: str, client_host: str | None, *, drop_ws: bool = False) -> dict[str, str]:
    trusted_proxy = _is_trusted_proxy_ip(client_host)
    preserve_if_trusted = {"x-ingress-path", "x-forwarded-prefix"}
    out = {
        k: v
        for k, v in headers.items()
        if k.lower() not in HOP_BY_HOP_HEADERS
        and (
            k.lower() not in UNTRUSTED_PROXY_HEADERS
            or (trusted_proxy and k.lower() in preserve_if_trusted)
        )
        and (not drop_ws or not k.lower().startswith("sec-websocket-"))
    }
    out["X-Forwarded-Proto"] = scheme
    out["X-Forwarded-Host"] = host
    if client_host:
        out["X-Forwarded-For"] = client_host
    return out


async def _probe_http(url: str) -> dict[str, Any]:
    try:
        client = await get_http_client(timeout=2.0)
        resp = await client.get(url)
        return {"ok": resp.status_code < 500, "status": resp.status_code}
    except (httpx.HTTPError, OSError) as exc:
        return {"ok": False, "error": type(exc).__name__}


def _rewrite_cookies_on_response(response: Response) -> None:
    cfg = load_subapp_config(get_subapp_yaml_config())
    if not cfg.sso_cookie_domain:
        return
    raw_headers = list(response.raw_headers)
    updated: list[tuple[bytes, bytes]] = []
    changed = False
    for k, v in raw_headers:
        if k.lower() == b"set-cookie":
            rewritten = rewrite_sso_set_cookie(v.decode("latin-1"), cfg.sso_cookie_domain).encode("latin-1")
            updated.append((k, rewritten))
            changed = changed or (rewritten != v)
        else:
            updated.append((k, v))
    if changed:
        response.raw_headers = updated


def _attach_proxy_routes(target_app: FastAPI, upstream_url: str, identity: Any) -> None:
    base = upstream_url.rstrip("/")

    @target_app.get("/api/health")
    async def proxy_health() -> JSONResponse:
        flags = get_feature_flags()
        probe = await _probe_http(f"{base}/api/health")
        return JSONResponse(
            {
                "ok": bool(probe.get("ok")),
                "status": "ok" if probe.get("ok") else "degraded",
                "service": identity.service_id,
                "canonical_name": identity.slug,
                "display_name": identity.display_name,
                "mode": "thin-proxy",
                "stream_gateway_configured": bool(get_stream_gateway_url()),
                "features": flags,
                "upstreams": {"hub": probe},
            }
        )

    async def _proxy_http(request: Request) -> Response:
        rel = request.url.path + (f"?{request.url.query}" if request.url.query else "")
        target = f"{base}{rel}"
        client_host = request.client.host if request.client else None
        fwd_headers = _build_proxy_headers(
            request.headers, request.url.scheme, request.headers.get("host", request.url.netloc), client_host
        )
        body = await request.body() if request.method not in ("GET", "HEAD") else None
        is_stream = _is_streaming_path(request.url.path)
        req_timeout = (
            httpx.Timeout(connect=15.0, read=300.0, write=15.0, pool=15.0)
            if is_stream
            else httpx.Timeout(120.0)
        )
        client = await get_http_client(timeout=120.0)
        try:
            req = client.build_request(request.method, target, headers=fwd_headers, content=body, timeout=req_timeout)
            up_resp = await client.send(req, stream=True)
        except httpx.HTTPError as exc:
            log.warning("Upstream hub unavailable (%s): %s", _redact_url(target), exc)
            return JSONResponse({"error": "upstream_unavailable", "service": "hub"}, status_code=502)

        skip = set(HOP_BY_HOP_HEADERS) | {"set-cookie"}
        if "content-encoding" in {k.lower() for k in up_resp.headers}:
            skip |= {"content-encoding", "content-length"}
        resp_headers = {k: v for k, v in up_resp.headers.items() if k.lower() not in skip}
        if is_stream:
            resp_headers.setdefault("Access-Control-Expose-Headers", "Content-Range, Accept-Ranges, Content-Length")

        async def _stream() -> AsyncIterator[bytes]:
            try:
                async for chunk in up_resp.aiter_bytes(64 * 1024):
                    yield chunk
            finally:
                await up_resp.aclose()

        out = StreamingResponse(_stream(), status_code=up_resp.status_code, headers=resp_headers)
        subapp_cfg = load_subapp_config(get_subapp_yaml_config())
        for cookie_val in up_resp.headers.get_list("set-cookie"):
            rewritten = (
                rewrite_sso_set_cookie(cookie_val, subapp_cfg.sso_cookie_domain)
                if subapp_cfg.sso_cookie_domain
                else cookie_val
            )
            out.headers.append("Set-Cookie", rewritten)
        return out

    async def _proxy_ws(websocket: WebSocket) -> None:
        rel = websocket.url.path + (f"?{websocket.url.query}" if websocket.url.query else "")
        ws_base = base.replace("http://", "ws://", 1).replace("https://", "wss://", 1)
        ws_target = f"{ws_base}{rel}"
        client_host = websocket.client.host if websocket.client else None
        headers = _build_proxy_headers(
            websocket.headers,
            websocket.url.scheme,
            websocket.headers.get("host", websocket.url.netloc),
            client_host,
            drop_ws=True,
        )
        async with aiohttp.ClientSession() as session:
            try:
                ws_client = await session.ws_connect(ws_target, headers=headers, heartbeat=25)
            except (aiohttp.ClientError, TimeoutError, OSError) as exc:
                log.warning("Upstream WS unavailable (%s): %s", _redact_url(ws_target), exc)
                await websocket.close(code=1011)
                return
            await websocket.accept()

            async def _pump_to_up() -> None:
                try:
                    while True:
                        frame = await websocket.receive()
                        if frame.get("type") == "websocket.disconnect":
                            break
                        if frame.get("text") is not None:
                            await ws_client.send_str(frame["text"])
                        elif frame.get("bytes") is not None:
                            await ws_client.send_bytes(frame["bytes"])
                except WebSocketDisconnect:
                    return

            async def _pump_from_up() -> None:
                async for msg in ws_client:
                    if msg.type == WSMsgType.TEXT:
                        await websocket.send_text(msg.data)
                    elif msg.type == WSMsgType.BINARY:
                        await websocket.send_bytes(msg.data)
                    elif msg.type in (WSMsgType.CLOSE, WSMsgType.ERROR):
                        break

            async with ws_client:
                tasks = [asyncio.create_task(_pump_to_up()), asyncio.create_task(_pump_from_up())]
                done, pending = await asyncio.wait(tasks, return_when=asyncio.FIRST_COMPLETED)
                for task in pending:
                    task.cancel()
                await asyncio.gather(*done, *pending, return_exceptions=True)

    for prefix in ("/api/{tail:path}", "/a2a/{tail:path}", "/ws/{tail:path}", "/v2/{tail:path}"):
        target_app.add_api_route(
            prefix,
            _proxy_http,
            methods=["GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD"],
            include_in_schema=False,
        )
        target_app.add_api_websocket_route(prefix, _proxy_ws)


def create_unified_app(
    static_dir: Path | None = None,
    upstream_url: str | None = None,
) -> FastAPI:
    """Create the single unified FastAPI app serving Media Hub, Hermes Hub, MCP, and SPA."""
    identity = get_app_identity()
    resolved_upstream = (upstream_url if upstream_url is not None else get_upstream_hub_url()).rstrip("/")
    resolved_static = static_dir or Path(
        os.environ.get("HUB_STATIC_DIR", str(Path(__file__).resolve().parent.parent / "web" / "dist"))
    )
    hermes_app_state: dict[str, Any] = {}

    @asynccontextmanager
    async def _lifespan(target_app: FastAPI) -> AsyncIterator[None]:
        if resolved_upstream:
            yield
            await close_http_client()
            return
        flags = get_feature_flags()
        hermes_started = False
        try:
            if flags["hermes"]:
                from server.hermes_hub.main import on_startup as hermes_startup

                await hermes_startup(hermes_app_state)
                hermes_started = True
            if flags["media"]:
                from server.media_hub.main import media_hub_lifespan
                from server.media_hub.main import state as media_state

                target_app.state.ws_bus = media_state.ws_bus
                async with media_hub_lifespan(target_app):
                    yield
            else:
                yield
        finally:
            if hermes_started:
                from server.hermes_hub.main import on_cleanup as hermes_cleanup

                await hermes_cleanup(hermes_app_state)
            await close_http_client()

    target_app = FastAPI(title=identity.display_name, version=os.getenv("APP_VERSION", "3.0.0"), lifespan=_lifespan)
    target_app.add_middleware(GZipMiddleware, minimum_size=1024)
    media_route_regexes: list[re.Pattern[str]] = []

    @target_app.middleware("http")
    async def _unified_headers(request: Request, call_next: Any) -> Response:
        if (
            not resolved_upstream
            and media_route_regexes
            and not get_feature_flags()["media"]
            and any(rx.match(request.url.path) for rx in media_route_regexes)
        ):
            return JSONResponse({"error": "media_hub disabled"}, status_code=503)
        response: Response = await call_next(request)
        if _is_streaming_path(request.url.path):
            response.headers.setdefault("Access-Control-Expose-Headers", "Content-Range, Accept-Ranges, Content-Length")
        _rewrite_cookies_on_response(response)
        return response

    if resolved_upstream:
        _attach_proxy_routes(target_app, resolved_upstream, identity)
        register_subapp_routes(target_app, resolved_static, identity, get_subapp_yaml_config)
        return target_app

    @target_app.get("/api/health")
    @target_app.get("/health")
    async def unified_health() -> JSONResponse:
        flags = get_feature_flags()
        upstreams: dict[str, Any] = {}
        if flags["media"]:
            upstreams["media_hub"] = {"ok": True}
        if flags["hermes"]:
            upstreams["hermes_hub"] = {"ok": True}
        return JSONResponse(
            {
                "ok": True,
                "status": "ok",
                "service": identity.service_id,
                "canonical_name": identity.slug,
                "display_name": identity.display_name,
                "mode": "full",
                "stream_gateway_configured": bool(get_stream_gateway_url()),
                "features": flags,
                "upstreams": upstreams,
            }
        )

    from server.hermes_hub.main import register_hermes_routes_on_fastapi
    from server.media_hub.main import mount_media_hub_routers
    from server.media_hub.main import state as media_state

    target_app.state.ws_bus = media_state.ws_bus
    pre_media_count = len(target_app.routes)
    mount_media_hub_routers(target_app, media_state, include_observability=True, include_pwa_shell=False)
    for route, _full_path in _iter_flat_routes(target_app.routes[pre_media_count:]):
        if isinstance(route, APIRoute) and getattr(route, "path_regex", None) is not None:
            media_route_regexes.append(route.path_regex)

    def _hermes_guard() -> dict[str, Any] | None:
        if not get_feature_flags()["hermes"]:
            return {
                "ok": True,
                "enabled": False,
                "service": "hermes_hub",
                "items": [],
                "threads": [],
                "agents": [],
                "sessions": [],
            }
        return None

    hermes_router = APIRouter()
    register_hermes_routes_on_fastapi(hermes_router, app_state=hermes_app_state, feature_guard=_hermes_guard)
    target_app.include_router(hermes_router)

    register_subapp_routes(target_app, resolved_static, identity, get_subapp_yaml_config)
    assert_no_duplicate_routes(target_app)
    return target_app


app = create_unified_app()
