"""Modular Update Engine v2 REST + WebSocket API for Hermes Hub & Web UI."""

from __future__ import annotations

import asyncio
import json
import logging
import os
from typing import Any

from aiohttp import ClientError, web

from server.config import get_app_identity

from . import __version__
from .auth import request_user
from .upstream import upstream

log = logging.getLogger("hub.update_engine")
update_engine_routes = web.RouteTableDef()

_ENGINE: Any = None
_ENGINE_LOCK = asyncio.Lock()


def _create_default_engine() -> Any:
    from faserf_update_core import (
        AiohttpTransport,
        GitHubReleaseUpdateProvider,
        HaUpdateProviderConfig,
        HomeAssistantUpdateProvider,
        JellyfinServerConfig,
        JellyfinUpdateProvider,
        JellyfinUpdateProviderConfig,
        OsUpdateProvider,
        PluginsCatalogUpdateProvider,
        UpdateChecker,
        UpdateEngine,
    )

    from .updates import load_local_plugin_manifests

    engine = UpdateEngine()
    ident = get_app_identity()
    repo = os.getenv("GITHUB_REPOSITORY", ident.repo_slug).strip()
    transport = AiohttpTransport(upstream.http)
    checker = UpdateChecker(transport, app_name=ident.slug, app_version=__version__)

    engine.register_provider(OsUpdateProvider())
    engine.register_provider(
        GitHubReleaseUpdateProvider(
            checker,
            owner_repo_provider=lambda: repo,
            installed_version_provider=lambda: __version__,
        )
    )
    try:
        from server.media_hub.plugin_hub_bridge import get_default_plugin_hub

        plugin_hub_service = get_default_plugin_hub()
        engine.register_provider(PluginsCatalogUpdateProvider.from_plugin_hub(plugin_hub_service))
    except (ImportError, AttributeError, OSError, RuntimeError, ValueError) as exc:
        log.debug("Falling back to manifest-loader PluginsCatalogUpdateProvider: %s", exc)
        engine.register_provider(PluginsCatalogUpdateProvider(load_local_plugin_manifests))

    def _ha_cfg() -> HaUpdateProviderConfig:
        url = os.getenv("HA_URL", "").strip()
        token = os.getenv("HA_TOKEN", "").strip()
        backup = os.getenv("HA_UPDATE_BACKUP_DEFAULT", "true").lower() in ("1", "true", "yes")
        use_ws = os.getenv("HA_UPDATE_USE_WS", "true").lower() in ("1", "true", "yes")
        include_ok = os.getenv("HA_UPDATE_INCLUDE_UP_TO_DATE", "false").lower() in ("1", "true", "yes")
        globs_raw = os.getenv("HA_UPDATE_EXCLUDE_GLOBS", "").strip()
        globs = [g.strip() for g in globs_raw.split(",") if g.strip()]
        return HaUpdateProviderConfig(
            ha_url=url,
            ha_token=token,
            backup_before_update=backup,
            use_websocket=use_ws,
            include_up_to_date=include_ok,
            entity_exclude_globs=globs,
        )

    engine.register_provider(
        HomeAssistantUpdateProvider(
            session_factory=lambda: upstream.http,
            config_provider=_ha_cfg,
            on_item_update=engine.upsert_item,
        )
    )

    def _jf_cfg() -> JellyfinUpdateProviderConfig:
        servers: list[JellyfinServerConfig] = []
        try:
            from server.bootstrap_config import load_server_config_state
            from server.media_hub.cinema_watch_party import configured_cinema_servers

            state_obj = type("S", (), {"options": load_server_config_state()})()
            for srv in configured_cinema_servers(state_obj):
                if srv.get("type") == "jellyfin" and srv.get("url") and srv.get("api_key"):
                    servers.append(
                        JellyfinServerConfig(
                            server_id=str(srv.get("id") or "primary"),
                            name=str(srv.get("name") or "Jellyfin"),
                            url=str(srv["url"]),
                            api_key=str(srv["api_key"]),
                        )
                    )
        except (ImportError, OSError, ValueError, RuntimeError) as exc:
            log.debug("Failed loading cinema servers for Jellyfin updates: %s", exc)
        env_url = (os.getenv("JELLYFIN_URL") or os.getenv("JELLYFIN_INTERNAL_URL") or "").strip()
        env_key = os.getenv("JELLYFIN_API_KEY", "").strip()
        if env_url and env_key:
            servers.append(
                JellyfinServerConfig(
                    server_id="jellyfin-env",
                    name=os.getenv("JELLYFIN_NAME", "Jellyfin").strip() or "Jellyfin",
                    url=env_url,
                    api_key=env_key,
                )
            )
        globs_raw = os.getenv("JELLYFIN_UPDATE_EXCLUDE_GLOBS", "").strip()
        globs = [g.strip() for g in globs_raw.split(",") if g.strip()]
        return JellyfinUpdateProviderConfig(
            servers=servers,
            check_server_update=os.getenv("JELLYFIN_UPDATE_CHECK_SERVER", "true").lower() in ("1", "true", "yes"),
            auto_restart_after_update=os.getenv("JELLYFIN_UPDATE_AUTO_RESTART", "false").lower()
            in ("1", "true", "yes"),
            include_up_to_date=os.getenv("JELLYFIN_UPDATE_INCLUDE_UP_TO_DATE", "false").lower() in ("1", "true", "yes"),
            plugin_exclude_globs=globs,
        )

    engine.register_provider(
        JellyfinUpdateProvider(
            session_factory=lambda: upstream.http,
            config_provider=_jf_cfg,
            on_item_update=engine.upsert_item,
        )
    )
    return engine


async def get_update_engine() -> Any:
    global _ENGINE
    async with _ENGINE_LOCK:
        if _ENGINE is None:
            _ENGINE = _create_default_engine()
        return _ENGINE


def _serialize_ha_update_item(item: Any) -> dict[str, Any]:
    """Serialize an update item preserving all keys plus HA-compatible entity_state."""
    data = item.to_dict()
    if hasattr(item, "to_ha_entity_state"):
        data["entity_state"] = item.to_ha_entity_state()
        return data
    features = 1 | 4  # INSTALL | PROGRESS
    if data.get("supports_specific_version"):
        features |= 2
    if data.get("supports_backup"):
        features |= 8
    if data.get("supports_release_notes"):
        features |= 16
    progress_pct = data.get("progress_pct")
    phase = str(data.get("phase") or "").upper()
    in_progress: bool | int = (
        int(progress_pct) if progress_pct is not None else phase in {"DOWNLOADING", "VERIFYING", "INSTALLING"}
    )
    installed = data.get("installed_version") or None
    latest = data.get("latest_version") or installed
    data["entity_state"] = {
        "installed_version": installed,
        "latest_version": latest,
        "skipped_version": data.get("skipped_version") or None,
        "in_progress": in_progress,
        "release_summary": (data.get("changelog_markdown") or "")[:255] or None,
        "release_url": data.get("release_url") or None,
        "backup_before_update": bool(data.get("supports_backup")),
        "auto_update": bool(data.get("auto_update")),
        "can_backup": bool(data.get("supports_backup")),
        "supported_features": features,
    }
    return data


def set_update_engine(engine: Any) -> None:
    """Allow tests to inject a custom UpdateEngine instance."""
    global _ENGINE
    _ENGINE = engine


@update_engine_routes.get("/api/v1/updates/items")
async def api_list_update_items(request: web.Request) -> web.Response:
    """List modular update items, providers, and dynamic categories.

    Pass `?exclude_ha=true` (or `?export_for_ha=true`) for loop-safe export to Home Assistant.
    """
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    exclude_ha = request.query.get("exclude_ha", "").lower() in ("1", "true", "yes") or (
        request.query.get("export_for_ha", "").lower() in ("1", "true", "yes")
    )
    try:
        engine = await get_update_engine()
    except ImportError as exc:
        log.warning("Update engine unavailable (optional dependency missing): %s", exc)
        return web.json_response(
            {"ok": True, "items": [], "categories": [], "providers": [], "errors": {"update_core": str(exc)}}
        )
    items = engine.all_items(exclude_ha=exclude_ha)
    return web.json_response(
        {
            "ok": True,
            "items": [_serialize_ha_update_item(i) for i in items],
            "categories": [c.to_dict() for c in engine.categories()],
            "providers": engine.provider_descriptors(),
            "errors": engine.provider_errors(),
        }
    )


@update_engine_routes.post("/api/v1/updates/check")
async def api_check_all_updates(request: web.Request) -> web.Response:
    """Trigger concurrent check across all enabled update-source providers."""
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    body: dict[str, Any] = {}
    if request.can_read_body:
        try:
            body = await request.json()
        except (ValueError, TypeError) as _exc:
            body = {}
    cfg = {}
    try:
        from .update_scheduler import get_update_settings

        cfg = get_update_settings()
    except (ImportError, OSError, ValueError, RuntimeError) as exc:
        log.debug("Failed loading update settings: %s", exc)
    try:
        engine = await get_update_engine()
    except ImportError as exc:
        log.warning("Update engine unavailable (optional dependency missing): %s", exc)
        return web.json_response(
            {"ok": True, "items": [], "categories": [], "providers": [], "errors": {"update_core": str(exc)}}
        )
    items = await engine.check_all(
        {
            "device_id": str(body.get("device_id") or "hub_server"),
            "device_name": str(body.get("device_name") or "SmartHome Hub"),
            "channel": str(body.get("channel") or cfg.get("channel") or "stable"),
            "force": bool(body.get("force", True)),
        }
    )
    return web.json_response(
        {
            "ok": True,
            "items": [_serialize_ha_update_item(i) for i in items],
            "categories": [c.to_dict() for c in engine.categories()],
            "errors": engine.provider_errors(),
        }
    )


@update_engine_routes.post("/api/v1/updates/items/{item_id:.+}/install")
async def api_install_update_item(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    item_id = request.match_info["item_id"]
    body: dict[str, Any] = {}
    if request.can_read_body:
        try:
            body = await request.json()
        except (ValueError, TypeError) as _exc:
            body = {}
    backup = body.get("backup")
    if backup is not None:
        backup = bool(backup)
    version = str(body.get("version") or "").strip() or None
    engine = await get_update_engine()
    res = await engine.install(item_id, backup=backup, version=version)
    return web.json_response(res.to_dict(), status=200 if res.ok else 400)


@update_engine_routes.post("/api/v1/updates/items/{item_id:.+}/skip")
async def api_skip_update_item(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    engine = await get_update_engine()
    res = await engine.skip(request.match_info["item_id"])
    return web.json_response(res.to_dict(), status=200 if res.ok else 400)


@update_engine_routes.post("/api/v1/updates/items/{item_id:.+}/clear-skip")
async def api_clear_skip_update_item(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    engine = await get_update_engine()
    res = await engine.clear_skip(request.match_info["item_id"])
    return web.json_response(res.to_dict(), status=200 if res.ok else 400)


@update_engine_routes.post("/api/v1/updates/items/{item_id:.+}/refresh")
async def api_refresh_update_item(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    engine = await get_update_engine()
    updated = await engine.refresh_item(request.match_info["item_id"])
    if updated is None:
        return web.json_response({"ok": False, "error": "item_not_found_or_unsupported"}, status=404)
    return web.json_response({"ok": True, "item": updated.to_dict()})


@update_engine_routes.get("/api/v1/updates/items/{item_id:.+}/release-notes")
async def api_release_notes_update_item(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    engine = await get_update_engine()
    notes = await engine.fetch_release_notes(request.match_info["item_id"])
    return web.json_response({"ok": True, "item_id": request.match_info["item_id"], "release_notes": notes or ""})


@update_engine_routes.post("/api/v1/updates/providers/{provider_id}/action")
async def api_provider_action(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    provider_id = request.match_info["provider_id"]
    body: dict[str, Any] = {}
    if request.can_read_body:
        try:
            body = await request.json()
        except (ValueError, TypeError) as _exc:
            body = {}
    action_id = str(body.get("action") or "").strip()
    if not action_id:
        return web.json_response({"ok": False, "error": "missing_action"}, status=400)
    params = body.get("params") if isinstance(body.get("params"), dict) else {}
    engine = await get_update_engine()
    if hasattr(engine, "execute_provider_action"):
        res = await engine.execute_provider_action(provider_id, action_id, params)
    else:
        return web.json_response({"ok": False, "error": "unsupported"}, status=400)
    return web.json_response(res.to_dict(), status=200 if res.ok else 400)


@update_engine_routes.get("/api/v1/updates/settings")
async def api_get_update_settings(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    from .update_scheduler import get_update_settings

    return web.json_response({"ok": True, "settings": get_update_settings()})


@update_engine_routes.put("/api/v1/updates/settings")
async def api_put_update_settings(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError) as _exc:
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"ok": False, "error": "invalid_body"}, status=400)
    from .update_scheduler import update_settings

    saved = update_settings(body)
    return web.json_response({"ok": True, "settings": saved})


@update_engine_routes.get("/api/v1/updates/changelog")
async def api_get_aggregated_changelog(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    from .update_scheduler import fetch_aggregated_changelog, get_update_settings

    cfg = get_update_settings()
    repo = str(
        request.query.get("repo") or cfg.get("custom_repo") or os.getenv("GITHUB_REPOSITORY", "FaserF/Cevlon")
    ).strip()
    from_ver = str(request.query.get("from_version") or __version__).strip()
    to_ver = str(request.query.get("to_version") or "").strip()
    channel = str(request.query.get("channel") or cfg.get("channel") or "stable").strip()
    try:
        data = await fetch_aggregated_changelog(repo, from_version=from_ver, to_version=to_ver, channel=channel)
        return web.json_response({"ok": True, "repo": repo, "channel": channel, **data})
    except (ClientError, OSError, ValueError, RuntimeError, TimeoutError) as exc:
        log.warning("Failed fetching aggregated changelog for %s: %s", repo, exc)
        return web.json_response({"ok": False, "error": str(exc)}, status=502)


@update_engine_routes.post("/api/v1/updates/resolve")
async def api_resolve_store_update(request: web.Request) -> web.Response:
    """Optional cached store metadata resolver fallback for Android Launchers."""
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    from .updates_store_resolver import resolve_store_update

    result = await resolve_store_update(
        upstream.http,
        package_name=str(body.get("package_name") or ""),
        source_hint=str(body.get("source_hint") or "apkmirror"),
        slug=str(body.get("slug") or ""),
        arch=str(body.get("arch") or "arm64-v8a"),
    )
    return web.json_response(result)


@update_engine_routes.get("/api/ws/updates")
async def api_updates_ws(request: web.Request) -> web.WebSocketResponse:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    from server.common.aiohttp_bridge import create_ws_response

    ws = create_ws_response(request, heartbeat=30)
    await ws.prepare(request)
    engine = await get_update_engine()
    queue: asyncio.Queue[dict[str, Any]] = asyncio.Queue(maxsize=64)

    def _on_event(payload: dict[str, Any]) -> None:
        if not queue.full():
            queue.put_nowait(payload)

    unsub = engine.subscribe_events(_on_event)
    try:
        await ws.send_str(json.dumps({"type": "snapshot", "items": [i.to_dict() for i in engine.all_items()]}))
        while not ws.closed:
            try:
                payload = await asyncio.wait_for(queue.get(), timeout=25.0)
                await ws.send_str(json.dumps(payload))
            except TimeoutError:
                await ws.ping()
    finally:
        unsub()
    return ws
