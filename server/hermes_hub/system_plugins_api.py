"""Home Assistant style internal system plugins REST API for Cevlon Hub."""

from __future__ import annotations

import asyncio
import logging
import os
import time
from pathlib import Path
from typing import Any

import yaml
from aiohttp import web

from . import __version__
from .system_plugins_lifecycle import get_lifecycle_manager
from .system_plugins_search import (
    query_universal_search,
    refresh_weather_live,
    reindex_universal_search,
)
from .system_plugins_services import (
    collect_live_repairs,
    create_backup_archive,
    dispatch_companion_ws_frame,
    get_live_companion_ws_ids,
    verify_backup_archive,
)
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

CORE_SYSTEM_SLUGS: frozenset[str] = (
    frozenset(
        {
            "updates-hub",
            "backup",
            "diagnostics",
            "universal-search",
            "search-source-google",
            "search-source-instant-answers",
            "search-source-local-files",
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
        provider_errors: dict[str, str] = {}
        try:
            engine = await get_update_engine()
            provider_errors = engine.provider_errors()
        except Exception as exc:  # noqa: BLE001
            log.debug("Diagnostics skipped update engine provider_errors: %s", exc)
        repairs, ignored = collect_live_repairs(
            load_system_plugin_store(),
            plugins_dir=_plugins_dir(),
            backups_dir=_data_dir() / "backups",
            provider_errors=provider_errors,
        )
        has_errors = any(r.get("severity") == "error" for r in repairs)
        return {
            "slug": slug,
            "entities": {
                "binary_sensor.cevlon_system_health": pdir_ok and not has_errors,
                "sensor.cevlon_repairs_count": len(repairs),
            },
            "version": __version__,
            "uptime_seconds": int(time.monotonic() - _START_TIME),
            "plugins_dir_available": pdir_ok,
            "repairs": repairs,
            "ignored_repairs": ignored,
            "lifecycle": get_lifecycle_manager().get_lifecycle_status(),
        }
    if slug == "universal-search":
        from .system_plugins_search import read_universal_search_plugin_state
        return read_universal_search_plugin_state(load_system_plugin_store(), _plugins_dir())
    if slug == "wallpaper-screensaver":
        store = load_system_plugin_store()
        return {
            "slug": slug,
            "entities": {
                "sensor.cevlon_active_wallpaper": str(store.get("active_wallpaper") or "builtin:midnight"),
                "binary_sensor.cevlon_screensaver_active": bool(store.get("screensaver_active", False)),
            },
            "connected_peers": get_live_companion_ws_ids(),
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


load_system_plugins = _load_system_plugins


def _json_resp_to_tuple(resp: web.Response) -> tuple[int, dict[str, Any]]:
    import json

    raw = resp.body.decode("utf-8") if isinstance(resp.body, (bytes, bytearray)) else (resp.text or "{}")
    data = json.loads(raw) if raw else {}
    return int(resp.status), data if isinstance(data, dict) else {"ok": resp.status < 400, "data": data}


async def read_system_plugin_state(slug: str) -> dict[str, Any] | None:
    """Public async reader for system plugin state used by unified `/api/v1/plugins/{slug}/state`."""
    return await _read_state(slug)


async def _dispatch_update_action_dict(action: str, body: dict[str, Any]) -> tuple[int, dict[str, Any]]:
    engine = await get_update_engine()
    if action == "update.check":
        items = await engine.check_all({"force": bool(body.get("force", True))})
        return 200, {"ok": True, "items": [_serialize_ha_update_item(i) for i in items]}
    item_id = str(body.get("item_id") or "").strip()
    if not item_id:
        return 400, {"ok": False, "error": "missing item_id"}
    if action == "update.install":
        backup = body.get("backup")
        version = str(body.get("version") or "").strip() or None
        res = await engine.install(item_id, backup=bool(backup) if backup is not None else None, version=version)
    elif action == "update.skip":
        res = await engine.skip(item_id)
    elif action == "update.clear_skipped":
        res = await engine.clear_skip(item_id)
    else:
        return 404, {"ok": False, "error": f"unknown action: {action}"}
    return (200 if res.ok else 400), res.to_dict()


async def dispatch_system_plugin_action(slug: str, action: str, body: dict[str, Any]) -> tuple[int, dict[str, Any]]:
    """Public async dispatcher for system plugin actions returning ``(status_code, payload)``."""
    if slug not in CORE_SYSTEM_SLUGS:
        return 404, {"ok": False, "error": f"unknown system plugin: {slug}"}
    if slug == "updates-hub":
        return await _dispatch_update_action_dict(action, body)
    if slug == "weather" and action == "weather.refresh":
        store = load_system_plugin_store()
        cur_weather = dict(store.get("weather") or {})
        ok, status, updated = await refresh_weather_live(cur_weather, body)
        if ok:
            store["weather"] = updated
            save_system_plugin_store(store)
        return 200, {"ok": ok, "status": status, "weather": updated}
    if slug == "phone-link" and action in {"phone_link.ring", "phone_link.clipboard_set"}:
        store = load_system_plugin_store()
        paired = [d for d in (store.get("phone_link_paired") or []) if isinstance(d, dict)]
        frame = {"type": "system_plugin_command", "plugin": slug, "action": action, "payload": body, "ts": time.time()}
        target = str(body.get("device_id") or "").strip() or None
        sent, sent_to = await dispatch_companion_ws_frame(frame, target_device_id=target)
        return 200, {
            "ok": sent > 0,
            "action": action,
            "status": "dispatched" if sent > 0 else "offline",
            "dispatched": sent,
            "targets": sent_to,
            "paired_count": len(paired),
            "connected_count": len(get_live_companion_ws_ids()),
        }
    if slug in TIER2_SLUGS:
        return _json_resp_to_tuple(dispatch_tier2_action(slug, action, body))
    if slug in TIER3_SLUGS:
        status, data = _json_resp_to_tuple(dispatch_tier3_action(slug, action, body))
        if slug == "companion-adb" and action in {"adb.pair_device", "adb.send_key"} and status < 400:
            frame = {"type": "system_plugin_command", "plugin": slug, "action": action, "payload": body, "ts": time.time()}
            target = str(body.get("device_id") or "").strip() or None
            sent, sent_to = await dispatch_companion_ws_frame(frame, target_device_id=target)
            if action == "adb.send_key":
                return status, {
                    **data,
                    "ok": sent > 0,
                    "queued": sent > 0,
                    "dispatched": sent,
                    "targets": sent_to,
                    "status": "dispatched" if sent > 0 else "offline",
                }
            return status, {**data, "dispatched": sent, "targets": sent_to}
        return status, data
    if slug == "backup":
        if action == "backup.list":
            return 200, {"ok": True, "backups": _list_backups()}
        if action == "backup.verify":
            bid = _safe_backup_id(str(body.get("backup_id") or ""))
            if not bid:
                return 400, {"ok": False, "error": "invalid backup_id"}
            res = await asyncio.to_thread(verify_backup_archive, _data_dir() / "backups" / bid)
            code = 404 if not res.get("exists") else (200 if res.get("ok") else 400)
            return code, {**res, "backup_id": bid}
        if action == "backup.create":
            label = _safe_backup_id(str(body.get("label") or "snapshot")) or "snapshot"
            res = await asyncio.to_thread(
                create_backup_archive, label, load_system_plugin_store(), version=__version__
            )
            return 200, res
    if slug == "diagnostics":
        if action in {"diagnostics.check_health", "diagnostics.collect"}:
            return 200, {"ok": True, "state": await _read_state("diagnostics")}
        if action == "repairs.list":
            provider_errors: dict[str, str] = {}
            try:
                engine = await get_update_engine()
                provider_errors = engine.provider_errors()
            except Exception as exc:  # noqa: BLE001
                log.debug("repairs.list skipped update engine errors: %s", exc)
            repairs, ignored = collect_live_repairs(
                load_system_plugin_store(),
                plugins_dir=_plugins_dir(),
                backups_dir=_data_dir() / "backups",
                provider_errors=provider_errors,
            )
            return 200, {"ok": True, "repairs": repairs, "ignored": ignored}
        if action == "repairs.ignore":
            rid = str(body.get("repair_id") or "").strip()
            if not rid:
                return 400, {"ok": False, "error": "missing repair_id"}
            store = load_system_plugin_store()
            ignored_set = set(store.get("repairs_ignored") or [])
            if body.get("ignore", True):
                ignored_set.add(rid)
            else:
                ignored_set.discard(rid)
            store["repairs_ignored"] = sorted(ignored_set)
            save_system_plugin_store(store)
            return 200, {"ok": True, "ignored": store["repairs_ignored"]}
    if slug == "universal-search":
        if action == "search.reindex":
            indexed = await asyncio.to_thread(reindex_universal_search, load_system_plugin_store())
            return 200, {"ok": True, "action": action, "indexed_count": len(indexed)}
        if action == "search.query":
            q = str(body.get("query") or "")
            try:
                limit = max(1, min(int(body.get("limit") or 25), 200))
            except (TypeError, ValueError):
                return 400, {"ok": False, "error": "invalid_limit"}
            results = await asyncio.to_thread(query_universal_search, load_system_plugin_store(), q, limit=limit)
            return 200, {"ok": True, "action": action, "query": q, "count": len(results), "results": results}
        if action == "search.register_provider":
            pslug = str(body.get("plugin_slug") or "").strip().lower()
            if not pslug:
                return 400, {"ok": False, "error": "plugin_slug_required"}
            store = load_system_plugin_store()
            dyn = [d for d in (store.get("search_dynamic_providers") or []) if isinstance(d, dict) and d.get("plugin_slug") != pslug]
            dyn.append({
                "plugin_slug": pslug,
                "display_name": str(body.get("display_name") or pslug),
                "priority": int(body.get("priority") or 50),
                "scopes": list(body.get("scopes") or []),
                "synonyms": body.get("synonyms") if isinstance(body.get("synonyms"), dict) else {},
            })
            store["search_dynamic_providers"] = dyn
            save_system_plugin_store(store)
            return 200, {"ok": True, "action": action, "plugin_slug": pslug, "state": await _read_state("universal-search")}
        if action == "search.toggle_provider":
            pslug = str(body.get("plugin_slug") or "").strip().lower()
            if not pslug:
                return 400, {"ok": False, "error": "plugin_slug_required"}
            enabled = bool(body.get("enabled", True))
            store = load_system_plugin_store()
            disabled = {str(s).strip().lower() for s in (store.get("search_disabled_providers") or [])}
            if enabled:
                disabled.discard(pslug)
            else:
                disabled.add(pslug)
            store["search_disabled_providers"] = sorted(disabled)
            save_system_plugin_store(store)
            return 200, {"ok": True, "action": action, "plugin_slug": pslug, "enabled": enabled, "disabled_providers": sorted(disabled)}
        if action == "search.clear_history":
            from faserf_search_core import clear_user_recents  # type: ignore[import-not-found]

            from .pg_pool import get_pooled_pg
            from .search_vector_store import fallback_path
            uid = str(body.get("user_id") or "default").strip().lower()
            clear_user_recents(get_pooled_pg("hermes_memory"), fallback_path(), uid)
            return 200, {"ok": True, "action": action, "user_id": uid}
    if slug == "wallpaper-screensaver" and action in {
        "wallpaper.next",
        "wallpaper.set",
        "screensaver.start",
        "screensaver.stop",
    }:
        store = load_system_plugin_store()
        if action == "wallpaper.set" and body.get("wallpaper_id"):
            store["active_wallpaper"] = str(body["wallpaper_id"]).strip()
            save_system_plugin_store(store)
        elif action == "screensaver.start":
            store["screensaver_active"] = True
            save_system_plugin_store(store)
        elif action == "screensaver.stop":
            store["screensaver_active"] = False
            save_system_plugin_store(store)
        frame = {"type": "system_plugin_command", "plugin": slug, "action": action, "payload": body, "ts": time.time()}
        sent, sent_to = await dispatch_companion_ws_frame(frame)
        return 200, {
            "ok": True,
            "action": action,
            "status": "dispatched" if sent > 0 else "offline",
            "online": sent > 0,
            "dispatched": sent,
            "targets": sent_to,
        }
    if slug == "themes":
        if action == "theme.set":
            tid = str(body.get("theme_id") or "").strip().lower()
            if tid not in {"midnight", "graphite", "warm"}:
                return 400, {"ok": False, "error": "invalid theme_id"}
            store = load_system_plugin_store()
            store["active_theme"] = tid
            save_system_plugin_store(store)
            return 200, {"ok": True, "active_theme": tid}
        if action in {"theme.reload", "theme.export", "theme.import"}:
            active_theme = str(load_system_plugin_store().get("active_theme") or "midnight")
            return 200, {"ok": True, "action": action, "active_theme": active_theme}
    return 404, {"ok": False, "error": f"unknown action '{action}' for '{slug}'"}


def _make_sync_handler(slug: str) -> Any:
    def _handler(action: str, payload: dict[str, Any], cur_state: dict[str, Any]) -> dict[str, Any]:
        del cur_state
        if slug in TIER2_SLUGS:
            status, data = _json_resp_to_tuple(dispatch_tier2_action(slug, action, payload))
            return {**data, "ok": status < 400}
        if slug in TIER3_SLUGS:
            status, data = _json_resp_to_tuple(dispatch_tier3_action(slug, action, payload))
            return {**data, "ok": status < 400}
        if slug == "themes":
            if action == "theme.set":
                tid = str(payload.get("theme_id") or "").strip().lower()
                if tid not in {"midnight", "graphite", "warm"}:
                    return {"ok": False, "error": "invalid theme_id"}
                store = load_system_plugin_store()
                store["active_theme"] = tid
                save_system_plugin_store(store)
                return {"ok": True, "active_theme": tid, "state": {"active_theme": tid}}
            active_theme = str(load_system_plugin_store().get("active_theme") or "midnight")
            return {"ok": True, "action": action, "active_theme": active_theme}
        if slug == "backup":
            if action == "backup.list":
                return {"ok": True, "backups": _list_backups()}
            if action == "backup.create":
                label = _safe_backup_id(str(payload.get("label") or "snapshot")) or "snapshot"
                return create_backup_archive(label, load_system_plugin_store(), version=__version__)
        if slug == "diagnostics" and action in {"diagnostics.check_health", "diagnostics.collect"}:
            pdir_ok = _plugins_dir().is_dir()
            return {"ok": True, "plugins_dir_available": pdir_ok, "version": __version__}
        return {"ok": False, "error": "unknown_action"}

    return _handler


def register_system_plugin_handlers(plugin_hub: Any) -> None:
    """Register sync handlers for core system plugins onto a PluginHubService instance."""
    for slug in CORE_SYSTEM_SLUGS:
        if slug == "updates-hub":
            continue
        plugin_hub.register_system_handler(slug, _make_sync_handler(slug))
