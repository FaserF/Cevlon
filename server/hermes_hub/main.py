"""Hermes Agent Hub entrypoint: Telegram Mini App + browser dashboard for Hermes & Paseo."""

import asyncio
import logging
import os
from typing import Any
from urllib.parse import urlparse

from aiohttp import web

from . import auth
from . import oidc as auth_oidc
from .agents_unified import get_unified_agents_snapshot  # noqa: F401
from .conductor import conductor_events
from .config import PORT, PUBLIC_URL, get_bot_username
from .exclusive_apps_mesh import register_exclusive_apps_routes
from .finance_engine import init_finance_db
from .finance_market import init_finance_market_db
from .hmas.routes import get_hmas_instances
from .on_demand import handle_action_ondemand, handle_list_ondemand, start_on_demand_watchdog
from .paseo_bridge import start_paseo_bridge, stop_paseo_bridge
from .pg_pool import close_shared_pg_pool
from .pg_state import close_pg_state, init_pg_state
from .route_registry import HERMES_ROUTE_TABLES, HERMES_WS_PATHS
from .route_registry import register_hermes_routes_on_fastapi as _mount_fastapi
from .smart_home import sync_ha_entities_from_mcp
from .telemetry import request_trace_middleware, setup_logging
from .upstream import upstream

setup_logging()
log = logging.getLogger("hub")
STATIC = os.path.join(os.path.dirname(__file__), "static")
BOT = {"username": ""}
_STARTUP_TASKS: set[asyncio.Task[Any]] = set()


async def on_startup(_app: Any) -> None:
    from server.config import get_feature_flags

    await init_pg_state()
    if get_feature_flags()["finance"]:
        await init_finance_db()
        await init_finance_market_db()
    await upstream.start()
    await start_paseo_bridge(_app)
    sync_task = asyncio.create_task(sync_ha_entities_from_mcp(), name="hermes-sync-ha-entities")
    _STARTUP_TASKS.add(sync_task)
    sync_task.add_done_callback(_STARTUP_TASKS.discard)
    start_on_demand_watchdog()
    from .update_engine_api import get_update_engine
    from .update_scheduler import start_update_scheduler

    start_update_scheduler(get_update_engine)
    from .dnd_engine import start_dnd_scheduler

    start_dnd_scheduler()
    from .system_plugins_lifecycle import get_lifecycle_manager

    await get_lifecycle_manager().startup()
    from .workflows.scheduler import get_workflow_scheduler

    get_workflow_scheduler().start()
    from .mqtt_bridge import start_hermes_mqtt_bus

    await start_hermes_mqtt_bus()
    _, hmas_loop = get_hmas_instances()
    hmas_loop.start()
    BOT["username"] = get_bot_username()


async def on_cleanup(_app: Any) -> None:
    from .calls import notify_server_restarting
    from .conductor import broadcast_conductor_event
    from .mobile_link import drain_mobile_connections

    try:
        notify_server_restarting()
        broadcast_conductor_event("server_restarting", {"status": "draining"})
    except Exception as exc:
        log.debug("SSE shutdown notification error: %s", exc)

    try:
        await drain_mobile_connections()
    except Exception as exc:
        log.debug("Mobile link drain error: %s", exc)

    _, hmas_loop = get_hmas_instances()
    hmas_loop.stop()
    from .update_scheduler import stop_update_scheduler

    await stop_update_scheduler()
    from .dnd_engine import stop_dnd_scheduler

    await stop_dnd_scheduler()
    from .system_plugins_lifecycle import get_lifecycle_manager

    await get_lifecycle_manager().shutdown()
    from .workflows.scheduler import get_workflow_scheduler

    await get_workflow_scheduler().stop()
    from .mqtt_bridge import stop_hermes_mqtt_bus

    await stop_hermes_mqtt_bus()
    await stop_paseo_bridge(_app)
    await close_pg_state()
    await close_shared_pg_pool()
    from .ai_solver_client import ai_solver
    from .on_demand import stop_on_demand_watchdog

    await stop_on_demand_watchdog()
    await ai_solver.close()
    await upstream.close()

    current_task = asyncio.current_task()
    pending = [t for t in list(_STARTUP_TASKS) if t is not current_task and not t.done()]
    if pending:
        for t in pending:
            t.cancel()
        try:
            await asyncio.wait_for(asyncio.gather(*pending, return_exceptions=True), timeout=5.0)
        except (TimeoutError, asyncio.CancelledError) as exc:
            log.debug("Background task shutdown drain interrupted: %s", exc)
    _STARTUP_TASKS.clear()


async def index(_request: web.Request) -> web.FileResponse:
    return web.FileResponse(os.path.join(STATIC, "index.html"), headers={"Cache-Control": "no-cache"})


def _resolve_static_root_file(fname: str, norm_name: str) -> str | None:
    base_abs = os.path.normpath(os.path.realpath(STATIC))
    fpath = os.path.normpath(os.path.realpath(os.path.join(base_abs, norm_name)))
    if not fpath.startswith(base_abs + os.sep):
        return None
    if not os.path.isfile(fpath) and fname in ("favicon.ico", "favicon.png"):
        fpath = os.path.normpath(os.path.realpath(os.path.join(base_abs, "logo.png")))
        if not fpath.startswith(base_abs + os.sep):
            return None
    if os.path.isfile(fpath):
        return fpath
    return None


async def static_root(request: web.Request) -> web.StreamResponse:
    fname = request.path.lstrip("/")
    norm_name = fname.replace("\\", "/")
    if not norm_name or "\x00" in norm_name or os.path.isabs(norm_name) or ".." in norm_name.split("/"):
        raise web.HTTPNotFound()
    fpath = await asyncio.to_thread(_resolve_static_root_file, fname, norm_name)
    if fpath is not None:
        no_cache = ("sw.js", "flutter_service_worker.js", "flutter_bootstrap.js", "version.json")
        headers = {"Cache-Control": "no-cache"} if fname in no_cache else {}
        return web.FileResponse(fpath, headers=headers)
    raise web.HTTPNotFound()


async def bot_info(_request: web.Request) -> web.Response:
    return web.json_response({"bot_username": get_bot_username(), "public_url": PUBLIC_URL})


async def me(request: web.Request) -> web.Response:
    from .users import get_user_profile

    uid = auth.request_user(request)
    return web.json_response({"authenticated": bool(uid), "user_id": uid, "user": get_user_profile(uid) if uid else None})


def _is_trusted_cors_origin(origin: str) -> bool:
    if not origin:
        return False
    if origin == "app://.":
        return True
    try:
        parsed = urlparse(origin)
    except ValueError:
        return False
    scheme = (parsed.scheme or "").lower()
    host = (parsed.hostname or "").lower()
    if scheme not in ("http", "https") or not host or parsed.username or parsed.password:
        return False
    if parsed.path not in ("", "/") or parsed.params or parsed.query or parsed.fragment:
        return False
    if host in ("localhost", "127.0.0.1"):
        return True
    allowed = {o.strip().lower() for o in os.getenv("CORS_ALLOWED_ORIGINS", "").split(",") if o.strip()}
    if origin.lower() in allowed or host in allowed:
        return True
    pub_host = (urlparse(PUBLIC_URL).hostname or "").lower() if PUBLIC_URL else ""
    return bool(pub_host and scheme == "https" and (host == pub_host or host.endswith(f".{pub_host}")))


_CORS_ORIGIN_KEY = web.RequestKey("cors_origin", str)


def _apply_cors_headers(request: web.Request, response: web.StreamResponse) -> None:
    cors_orig = request.get(_CORS_ORIGIN_KEY, "")
    if cors_orig:
        response.headers.setdefault("Access-Control-Allow-Origin", cors_orig)
        response.headers.setdefault("Vary", "Origin")
        response.headers.setdefault("Access-Control-Allow-Methods", "GET, POST, PUT, PATCH, DELETE, OPTIONS")
        response.headers.setdefault(
            "Access-Control-Allow-Headers",
            "Content-Type, Authorization, X-Device-Id, X-Mobile-Token, X-Telegram-User-Id, X-Telegram-Init-Data",
        )
        response.headers.setdefault("Access-Control-Allow-Credentials", "true")


@web.middleware
async def security_headers(request: web.Request, handler: Any) -> Any:
    origin = request.headers.get("Origin", "")
    is_trusted_origin = _is_trusted_cors_origin(origin)
    request[_CORS_ORIGIN_KEY] = origin if is_trusted_origin else ""

    def _apply_headers(_req: web.Request, r: web.StreamResponse) -> None:
        _apply_cors_headers(_req, r)
        r.headers.setdefault("X-Content-Type-Options", "nosniff")
        r.headers.setdefault("Referrer-Policy", "strict-origin")
        r.headers.setdefault("Permissions-Policy", "microphone=*, autoplay=*")
        r.headers.setdefault(
            "Content-Security-Policy",
            "frame-ancestors 'self' https://web.telegram.org https://*.telegram.org https://telegram.org https://teams.microsoft.com https://*.teams.microsoft.com https://*.skype.com https://*.office.com https://*.sharepoint.com https://*.cloud.microsoft;",
        )

    if request.method == "OPTIONS" and is_trusted_origin:
        resp = web.Response(status=204)
    else:
        try:
            resp = await handler(request)
        except web.HTTPException as exc:
            resp = exc
    if not resp.prepared:
        _apply_headers(request, resp)
    return resp


async def _on_response_prepare(request: web.Request, response: web.StreamResponse) -> None:
    _apply_cors_headers(request, response)


async def _assetlinks_json(_request: web.Request) -> web.Response:
    """Serve Android App Links Digital Asset Links for de.fabiseitz.launcher."""
    raw = os.getenv("ANDROID_APP_SHA256_FINGERPRINTS", "").strip()
    fps = [fp.strip() for fp in raw.split(",") if fp.strip()]
    payload = (
        [
            {
                "relation": ["delegate_permission/common.handle_all_urls"],
                "target": {
                    "namespace": "android_app",
                    "package_name": "de.fabiseitz.launcher",
                    "sha256_cert_fingerprints": fps,
                },
            }
        ]
        if fps
        else []
    )
    return web.json_response(payload)


_COMPRESSIBLE_PREFIXES = ("application/json", "text/", "application/javascript", "image/svg+xml")


@web.middleware
async def gzip_compression_middleware(request: web.Request, handler: Any) -> Any:
    resp = await handler(request)
    if (
        isinstance(resp, web.Response)
        and not isinstance(resp, web.FileResponse)
        and not resp.prepared
        and "gzip" in request.headers.get("Accept-Encoding", "").lower()
        and resp.content_type
        and resp.content_type.startswith(_COMPRESSIBLE_PREFIXES)
        and resp.content_length is not None
        and resp.content_length >= 1024
        and "Content-Encoding" not in resp.headers
    ):
        resp.enable_compression(web.ContentCoding.gzip)
    return resp


HERMES_EXPLICIT_ROUTES: tuple[tuple[str, str, Any], ...] = (
    ("GET", "/api/auth/bot", bot_info),
    ("GET", "/api/auth/me", me),
    ("GET", "/api/auth/oidc/config", auth_oidc.oidc_config),
    ("GET", "/api/auth/oidc/login", auth_oidc.oidc_login),
    ("GET", "/api/auth/oidc/callback", auth_oidc.oidc_callback),
    ("GET", "/api/auth/oidc/{provider}/login", auth_oidc.oidc_provider_login),
    ("GET", "/api/auth/oidc/{provider}/callback", auth_oidc.oidc_provider_callback),
    ("GET", "/api/auth/telegram", auth.login_widget),
    ("POST", "/api/auth/telegram", auth.login_widget),
    ("GET", "/api/auth/telegram/native", auth.login_telegram_native_page),
    ("POST", "/api/auth/webapp", auth.login_init_data),
    ("GET", "/api/auth/agent", auth.login_agent),
    ("POST", "/api/auth/agent", auth.login_agent),
    ("GET", "/api/auth/tv/code", auth.tv_create_code),
    ("POST", "/api/auth/tv/code", auth.tv_create_code),
    ("POST", "/api/auth/tv/approve", auth.tv_approve_code),
    ("GET", "/api/auth/tv/poll", auth.tv_poll_code),
    ("POST", "/api/auth/logout", auth.logout),
    ("POST", "/api/auth/token", auth.exchange_token),
    ("GET", "/api/auth/token", auth.exchange_token),
    ("GET", "/api/ondemand", handle_list_ondemand),
    ("POST", "/api/ondemand", handle_action_ondemand),
    ("GET", "/v1/events", conductor_events),
    ("GET", "/.well-known/assetlinks.json", _assetlinks_json),
)


def register_hermes_routes_on_fastapi(router: Any, *, app_state: dict[str, Any], feature_guard: Any = None) -> None:
    _mount_fastapi(
        router,
        explicit_routes=HERMES_EXPLICIT_ROUTES,
        middlewares=(security_headers, request_trace_middleware, auth.auth_middleware),
        app_state=app_state,
        feature_guard=feature_guard,
    )


def create_app() -> web.Application:
    app = web.Application(
        middlewares=[gzip_compression_middleware, security_headers, request_trace_middleware, auth.auth_middleware],
        client_max_size=12 * 1024**2,
    )
    app.router.add_get("/", index)
    for pwa_file in (
        "/manifest.webmanifest",
        "/manifest.json",
        "/sw.js",
        "/flutter_bootstrap.js",
        "/flutter.js",
        "/flutter.js.map",
        "/flutter_service_worker.js",
        "/main.dart.js",
        "/version.json",
        "/icon.svg",
        "/apple-touch-icon.svg",
        "/logo.png",
        "/avatar.png",
        "/favicon.ico",
        "/favicon.png",
    ):
        app.router.add_get(pwa_file, static_root)
    for method, path, handler in HERMES_EXPLICIT_ROUTES:
        app.router.add_route(method, path, handler)
    for table in HERMES_ROUTE_TABLES:
        app.router.add_routes(table)
    register_exclusive_apps_routes(app)
    for prefix, sub in (("/assets/", "assets"), ("/icons/", "icons"), ("/static/", "")):
        path = os.path.join(STATIC, sub) if sub else STATIC
        if os.path.isdir(path):
            app.router.add_static(prefix, path)
    app.router.add_get("/app/{tail:.*}", index)
    app.router.add_get(r"/{fname:[^/]+\.(?:js|mjs|wasm|json|png|svg|ico|webmanifest|map|css)}", static_root)
    app.on_response_prepare.append(_on_response_prepare)
    app.on_startup.append(on_startup)
    app.on_cleanup.append(on_cleanup)
    return app


__all__ = [
    "HERMES_EXPLICIT_ROUTES",
    "HERMES_ROUTE_TABLES",
    "HERMES_WS_PATHS",
    "create_app",
    "on_cleanup",
    "on_startup",
    "register_hermes_routes_on_fastapi",
]

if __name__ == "__main__":
    web.run_app(create_app(), host="0.0.0.0", port=PORT, access_log=None)
