"""Home Assistant style internal system plugins REST API for Cevlon Hub."""

from __future__ import annotations

import logging
import os
import time
from pathlib import Path
from typing import Any

import yaml
from aiohttp import web

from . import __version__
from .auth import request_user
from .system_plugins_lifecycle import get_lifecycle_manager
from .system_plugins_tier2 import (
    TIER2_SLUGS,
    dispatch_tier2_action,
    load_system_plugin_store,
    read_tier2_state,
    save_system_plugin_store,
)
from .system_plugins_tier3 import TIER3_SLUGS, dispatch_tier3_action, read_tier3_state
from .update_engine_api import _serialize_ha_update_item, get_update_engine

log = logging.getLogger("hub.system_plugins")
system_plugins_routes = web.RouteTableDef()

CORE_SYSTEM_SLUGS: frozenset[str] = (
    frozenset(
        {
            "updates-hub",
            "backup",
            "diagnostics",
            "universal-search",
            "wallpaper-screensaver",
            "themes",
        }
    )
    | TIER2_SLUGS
    | TIER3_SLUGS
)
_START_TIME = time.monotonic()


def _plugins_dir() -> Path:
    override = os.environ.get("CEVLON_PLUGINS_DIR", "").strip()
    if override:
        return Path(override)
    return Path(__file__).resolve().parents[2] / "plugins"


def _data_dir() -> Path:
    return Path(os.environ.get("DATA_DIR", "/data"))


def _load_system_plugins() -> dict[str, dict[str, Any]]:
    pdir = _plugins_dir()
    if not pdir.is_dir():
        return {}
    result: dict[str, dict[str, Any]] = {}
    for cfg_file in sorted(pdir.glob("*/config.yaml")):
        slug = cfg_file.parent.name
        if slug in {"examples", "audio-extensions"}:
            continue
        try:
            cfg = yaml.safe_load(cfg_file.read_text(encoding="utf-8")) or {}
        except (OSError, yaml.YAMLError) as exc:
            log.warning("Failed reading plugin manifest %s: %s", cfg_file, exc)
            continue
        if cfg.get("integration_type") != "core_system" and slug not in CORE_SYSTEM_SLUGS:
            continue
        sc = cfg.get("system_component") if isinstance(cfg.get("system_component"), dict) else {}
        lc_spec = get_lifecycle_manager().get_spec(slug)
        result[slug] = {
            "slug": slug,
            "name": str(cfg.get("name") or slug),
            "version": str(cfg.get("version") or "1.0.0"),
            "schema_version": str(cfg.get("schema_version") or "2.1"),
            "integration_type": str(cfg.get("integration_type") or "core_system"),
            "iot_class": str(cfg.get("iot_class") or "local_push"),
            "quality_scale": str(cfg.get("quality_scale") or "internal"),
            "availability": str(cfg.get("availability") or "default_on"),
            "removable": bool(cfg.get("removable", True)),
            "entities": list(cfg.get("entities") or []),
            "actions": dict(cfg.get("actions") or {}),
            "events": list(cfg.get("events") or []),
            "initialization_order": int(sc.get("initialization_order", lc_spec.initialization_order if lc_spec else 100)),
            "system_dependencies": list(sc.get("system_dependencies", lc_spec.system_dependencies if lc_spec else [])),
            "required_for_startup": bool(sc.get("required_for_startup", lc_spec.required_for_startup if lc_spec else False)),
            "lifecycle_status": lc_spec.status if lc_spec else "pending",
        }
    return result


def _list_backups() -> list[dict[str, Any]]:
    bdir = _data_dir() / "backups"
    if not bdir.is_dir():
        return []
    entries: list[dict[str, Any]] = []
    for f in sorted(bdir.iterdir(), key=lambda p: p.name, reverse=True):
        if f.is_file() and f.suffix in {".zip", ".tar", ".gz", ".json"}:
            st = f.stat()
            entries.append({"id": f.name, "size_bytes": st.st_size, "mtime": int(st.st_mtime)})
    return entries


def _safe_backup_id(raw: str) -> str | None:
    name = raw.strip()
    if not name or "/" in name or "\\" in name or ".." in name:
        return None
    return name


async def _read_state(slug: str) -> dict[str, Any] | None:
    if slug == "updates-hub":
        try:
            engine = await get_update_engine()
            items = [_serialize_ha_update_item(i) for i in engine.all_items()]
            errors = engine.provider_errors()
        except ImportError as exc:
            return {"slug": slug, "available": False, "error": str(exc), "items": []}
        return {
            "slug": slug,
            "available": True,
            "total": len(items),
            "pending": sum(1 for i in items if i.get("has_update")),
            "items": items,
            "errors": errors,
        }
    if slug == "backup":
        backups = _list_backups()
        return {
            "slug": slug,
            "entities": {
                "sensor.cevlon_last_backup": backups[0]["id"] if backups else None,
                "binary_sensor.cevlon_backup_ready": (_data_dir() / "backups").is_dir() or _data_dir().is_dir(),
            },
            "count": len(backups),
            "backups": backups,
        }
    if slug == "diagnostics":
        pdir_ok = _plugins_dir().is_dir()
        ignored = sorted(set(load_system_plugin_store().get("repairs_ignored") or []))
        return {
            "slug": slug,
            "entities": {
                "binary_sensor.cevlon_system_health": pdir_ok,
                "sensor.cevlon_repairs_count": 0 if pdir_ok else 1,
            },
            "version": __version__,
            "uptime_seconds": int(time.monotonic() - _START_TIME),
            "plugins_dir_available": pdir_ok,
            "ignored_repairs": ignored,
            "lifecycle": get_lifecycle_manager().get_lifecycle_status(),
        }
    if slug == "universal-search":
        return {
            "slug": slug,
            "entities": {"sensor.cevlon_search_providers": ["apps", "plugins", "media", "settings", "smart_home"]},
        }
    if slug == "wallpaper-screensaver":
        return {
            "slug": slug,
            "entities": {
                "sensor.cevlon_active_wallpaper": "builtin:midnight",
                "binary_sensor.cevlon_screensaver_active": False,
            },
        }
    if slug == "themes":
        active_theme = str(load_system_plugin_store().get("active_theme") or "midnight")
        return {
            "slug": slug,
            "entities": {"sensor.cevlon_active_theme": active_theme},
            "available_themes": ["midnight", "graphite", "warm"],
        }
    if slug in TIER2_SLUGS:
        return read_tier2_state(slug)
    if slug in TIER3_SLUGS:
        return read_tier3_state(slug)
    return None


@system_plugins_routes.get("/api/v1/system-plugins")
async def api_list_system_plugins(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    plugins = list(_load_system_plugins().values())
    return web.json_response({"ok": True, "plugins": plugins})


@system_plugins_routes.get("/api/v1/system-plugins/{slug}/state")
async def api_get_system_plugin_state(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    slug = request.match_info["slug"]
    state = await _read_state(slug)
    if state is None:
        return web.json_response({"ok": False, "error": f"unknown system plugin: {slug}"}, status=404)
    return web.json_response({"ok": True, "state": state})


async def _dispatch_update_action(action: str, body: dict[str, Any]) -> web.Response:
    engine = await get_update_engine()
    if action == "update.check":
        items = await engine.check_all({"force": bool(body.get("force", True))})
        return web.json_response({"ok": True, "items": [_serialize_ha_update_item(i) for i in items]})
    item_id = str(body.get("item_id") or "").strip()
    if not item_id:
        return web.json_response({"ok": False, "error": "missing item_id"}, status=400)
    if action == "update.install":
        backup = body.get("backup")
        version = str(body.get("version") or "").strip() or None
        res = await engine.install(item_id, backup=bool(backup) if backup is not None else None, version=version)
    elif action == "update.skip":
        res = await engine.skip(item_id)
    elif action == "update.clear_skipped":
        res = await engine.clear_skip(item_id)
    else:
        return web.json_response({"ok": False, "error": f"unknown action: {action}"}, status=404)
    return web.json_response(res.to_dict(), status=200 if res.ok else 400)


@system_plugins_routes.post("/api/v1/system-plugins/{slug}/actions/{action}")
async def api_invoke_system_plugin_action(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    slug = request.match_info["slug"]
    action = request.match_info["action"]
    body: dict[str, Any] = {}
    if request.can_read_body:
        try:
            body = await request.json()
        except ValueError, TypeError:
            return web.json_response({"ok": False, "error": "invalid json body"}, status=400)
    if slug not in CORE_SYSTEM_SLUGS:
        return web.json_response({"ok": False, "error": f"unknown system plugin: {slug}"}, status=404)
    if slug == "updates-hub":
        return await _dispatch_update_action(action, body)
    if slug in TIER2_SLUGS:
        return dispatch_tier2_action(slug, action, body)
    if slug in TIER3_SLUGS:
        return dispatch_tier3_action(slug, action, body)
    if slug == "backup":
        if action == "backup.list":
            return web.json_response({"ok": True, "backups": _list_backups()})
        if action == "backup.verify":
            bid = _safe_backup_id(str(body.get("backup_id") or ""))
            if not bid:
                return web.json_response({"ok": False, "error": "invalid backup_id"}, status=400)
            exists = (_data_dir() / "backups" / bid).is_file()
            return web.json_response({"ok": exists, "backup_id": bid}, status=200 if exists else 404)
        if action == "backup.create":
            label = _safe_backup_id(str(body.get("label") or "snapshot")) or "snapshot"
            return web.json_response({"ok": True, "status": "queued", "label": label})
    if slug == "diagnostics":
        if action in {"diagnostics.check_health", "diagnostics.collect"}:
            return web.json_response({"ok": True, "state": await _read_state("diagnostics")})
        if action == "repairs.list":
            ignored = sorted(set(load_system_plugin_store().get("repairs_ignored") or []))
            return web.json_response({"ok": True, "repairs": [], "ignored": ignored})
        if action == "repairs.ignore":
            rid = str(body.get("repair_id") or "").strip()
            if not rid:
                return web.json_response({"ok": False, "error": "missing repair_id"}, status=400)
            store = load_system_plugin_store()
            ignored_set = set(store.get("repairs_ignored") or [])
            if body.get("ignore", True):
                ignored_set.add(rid)
            else:
                ignored_set.discard(rid)
            store["repairs_ignored"] = sorted(ignored_set)
            save_system_plugin_store(store)
            return web.json_response({"ok": True, "ignored": store["repairs_ignored"]})
    if slug == "universal-search" and action in {"search.query", "search.reindex"}:
        return web.json_response({"ok": True, "action": action, "query": str(body.get("query") or ""), "results": []})
    if slug == "wallpaper-screensaver" and action in {
        "wallpaper.next",
        "wallpaper.set",
        "screensaver.start",
        "screensaver.stop",
    }:
        return web.json_response({"ok": True, "action": action})
    if slug == "themes":
        if action == "theme.set":
            tid = str(body.get("theme_id") or "").strip().lower()
            if tid not in {"midnight", "graphite", "warm"}:
                return web.json_response({"ok": False, "error": "invalid theme_id"}, status=400)
            store = load_system_plugin_store()
            store["active_theme"] = tid
            save_system_plugin_store(store)
            return web.json_response({"ok": True, "active_theme": tid})
        if action in {"theme.reload", "theme.export", "theme.import"}:
            active_theme = str(load_system_plugin_store().get("active_theme") or "midnight")
            return web.json_response({"ok": True, "action": action, "active_theme": active_theme})
    return web.json_response({"ok": False, "error": f"unknown action '{action}' for '{slug}'"}, status=404)
