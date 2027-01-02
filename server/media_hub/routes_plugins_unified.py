# SPDX-License-Identifier: GPL-3.0-only
"""Unified Plugins, Sync, Settings, Repos, and System-Plugin Actions API (`/api/v1/plugins/*`)."""

from __future__ import annotations

import asyncio
import logging
import time
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends, HTTPException, Query
from fastapi.responses import FileResponse
from pydantic import BaseModel

from .auth import AuthPrincipal
from .plugin_hub_bridge import (
    build_unified_catalog_payload,
    build_unified_plugins_payload_cached,
    get_plugin_hub,
    invalidate_unified_plugins_cache,
)
from .routes_extensions import _read_ext_manifest_meta, download_extension_zip_bytes
from .routes_plugin_sync import (
    PluginSyncLedgerPayload,
    bridge_media_hub_extensions,
    load_ledger,
    merge_ledgers,
    save_ledger,
)
from .routes_plugins_js import register_js_plugin_routes

_LOGGER = logging.getLogger("media_hub.routes_plugins_unified")


class PluginInstallRequest(BaseModel):
    slug: str | None = None
    id: str | None = None
    url: str | None = None
    source_url: str | None = None
    approve_escalations: bool = True


class PluginSettingsUpdateRequest(BaseModel):
    options: dict[str, Any] | None = None
    settings: dict[str, Any] | None = None
    secrets: dict[str, str] | None = None


class PluginRepoRequest(BaseModel):
    url: str


async def _broadcast_plugins_updated(state: Any, payload: dict[str, Any]) -> None:
    invalidate_unified_plugins_cache(state)
    ws_bus = getattr(state, "ws_bus", None)
    if ws_bus is not None and hasattr(ws_bus, "broadcast"):
        await ws_bus.broadcast("extensions_updated", payload)


def _sync_response(hub_snap: dict[str, Any], ledger: dict[str, Any]) -> dict[str, Any]:
    return {
        **ledger,
        "updated_at": hub_snap.get("updated_at", 0),
        "installed": hub_snap.get("installed", {}),
        "enabled": hub_snap.get("enabled", {}),
        "soft_uninstalled": hub_snap.get("soft_uninstalled", []),
        "options": hub_snap.get("options", {}),
        "repos": hub_snap.get("repos", []),
    }


def _sync_payload_to_hub(payload: dict[str, Any]) -> dict[str, Any]:
    enabled_map: dict[str, bool] = {}
    installed_map: dict[str, dict[str, Any]] = {}
    options_map: dict[str, dict[str, Any]] = {}
    for raw_slug, entry in (payload.get("entries") or {}).items():
        if not isinstance(entry, dict):
            continue
        slug = str(entry.get("slug") or raw_slug).strip().lower()
        if not slug:
            continue
        enabled_map[slug] = bool(entry.get("enabled", True))
        if entry.get("installed", True):
            installed_map[slug] = {"version": str(entry.get("version") or "0.0.0")}
        if isinstance(entry.get("options"), dict) and entry["options"]:
            options_map[slug] = dict(entry["options"])
    for slug, val in (payload.get("enabled") or {}).items():
        enabled_map[str(slug).strip().lower()] = bool(val)
    for slug, meta in (payload.get("installed") or {}).items():
        if isinstance(meta, dict):
            installed_map[str(slug).strip().lower()] = dict(meta)
    for slug, opts in (payload.get("options") or {}).items():
        if isinstance(opts, dict):
            options_map[str(slug).strip().lower()] = dict(opts)
    repos = list(payload.get("repos") or []) + list(payload.get("custom_repos") or [])
    ts = int(payload.get("updated_at") or payload.get("updated_at_ms") or 0)
    return {
        "updated_at": ts,
        "enabled": enabled_map,
        "installed": installed_map,
        "options": options_map,
        "repos": repos,
    }


def build_unified_plugins_router(state: Any, get_user: Any, get_admin: Any, data_dir: Path) -> APIRouter:
    """Create the unified `/api/v1/plugins/*` router backed by faserf_hub_core.PluginHubService."""
    router = APIRouter(tags=["plugins"])
    user_auth = [Depends(get_user)]
    admin_auth = [Depends(get_admin)]

    def _hub() -> Any:
        return get_plugin_hub(state, data_dir=data_dir)

    def _effective_js_options(slug: str, override: dict[str, Any] | None = None) -> dict[str, Any] | None:
        hub = _hub()
        settings = hub.get_settings(slug) or {}
        base = dict(settings.get("options") or {}) if isinstance(settings.get("options"), dict) else {}
        if override is not None:
            base.update(override)
        if "enabled" not in base:
            for item in hub.list_plugins():
                if str(item.get("slug") or "").strip().lower() == slug:
                    if isinstance(item.get("enabled"), bool):
                        base["enabled"] = item["enabled"]
                    break
        return base or None

    @router.get("/api/v1/plugins", dependencies=user_auth)
    async def list_plugins() -> dict[str, Any]:
        return await asyncio.to_thread(build_unified_plugins_payload_cached, _hub(), state)

    @router.get("/api/v1/plugins/catalog", dependencies=user_auth)
    async def get_plugins_catalog(
        channel: str | None = Query(None),
        category: str | None = Query(None),
        platform: str | None = Query(None),
    ) -> dict[str, Any]:
        return build_unified_catalog_payload(_hub(), channel=channel, category=category, platform=platform)

    @router.get("/api/v1/plugins/sync", dependencies=user_auth)
    async def get_plugins_sync(principal: AuthPrincipal = Depends(get_user)) -> dict[str, Any]:
        ledger = load_ledger(data_dir, principal.user_id)
        ledger = bridge_media_hub_extensions(ledger, getattr(state, "extensions", None))
        save_ledger(data_dir, principal.user_id, ledger)
        return _sync_response(_hub().sync_snapshot(), ledger)

    @router.post("/api/v1/plugins/sync", dependencies=user_auth)
    async def post_plugins_sync(
        payload: PluginSyncLedgerPayload,
        principal: AuthPrincipal = Depends(get_user),
    ) -> dict[str, Any]:
        raw = payload.model_dump()
        server_ledger = load_ledger(data_dir, principal.user_id)
        merged = merge_ledgers(server_ledger, raw)
        merged = bridge_media_hub_extensions(merged, getattr(state, "extensions", None))
        save_ledger(data_dir, principal.user_id, merged)
        hub_snap = (
            _hub().sync_snapshot(_sync_payload_to_hub(raw))
            if principal.is_admin
            else _hub().sync_snapshot()
        )
        await _broadcast_plugins_updated(state, {"reason": "plugin_sync", "user_id": principal.user_id})
        return _sync_response(hub_snap, merged)

    @router.post("/api/v1/plugins/install", dependencies=admin_auth)
    async def install_plugin(req: PluginInstallRequest) -> dict[str, Any]:
        slug = str(req.slug or req.id or "").strip()
        src_url = str(req.source_url or req.url or "").strip() or None
        ext_mgr = getattr(state, "extensions", None)
        if slug and ext_mgr is not None and hasattr(ext_mgr, "install_from_repos") and hasattr(ext_mgr, "repos"):
            in_repos = any(
                str(it.get("id") or "").strip() == slug
                for repo in ext_mgr.repos.values()
                for it in (repo.get("extensions") or [])
            )
            if in_repos:
                installed = await ext_mgr.install_from_repos(
                    slug,
                    github_token=getattr(state, "github_token", ""),
                    approve_escalations=req.approve_escalations,
                )
                if installed is not None:
                    res = _hub().install_plugin(installed.manifest.id, source_url=src_url)
                    await _broadcast_plugins_updated(state, {"reason": "plugin_install", "slug": installed.manifest.id})
                    return {**res, "installed": installed.manifest.id, "version": installed.manifest.version}
        if src_url and not slug and ext_mgr is not None and hasattr(ext_mgr, "install_zip_bytes"):
            zip_bytes = await download_extension_zip_bytes(src_url)
            installed = ext_mgr.install_zip_bytes(zip_bytes, approve_escalations=req.approve_escalations)
            res = _hub().install_plugin(installed.manifest.id, source_url=src_url)
            await _broadcast_plugins_updated(state, {"reason": "plugin_install", "slug": installed.manifest.id})
            return {**res, "installed": installed.manifest.id, "version": installed.manifest.version}
        if not slug:
            raise HTTPException(status_code=400, detail="Provide plugin slug/id or source_url")
        result = _hub().install_plugin(slug, source_url=src_url)
        if not result.get("ok"):
            raise HTTPException(status_code=400, detail=result.get("error", "install failed"))
        await _broadcast_plugins_updated(state, {"reason": "plugin_install", "slug": result["slug"]})
        return result

    @router.post("/api/v1/plugins/repos", dependencies=admin_auth)
    async def add_plugin_repo(req: PluginRepoRequest) -> dict[str, Any]:
        clean = req.url.strip()
        result = _hub().add_repo(clean)
        if not result.get("ok"):
            raise HTTPException(status_code=400, detail=result.get("error", "invalid repository url"))
        ext_mgr = getattr(state, "extensions", None)
        if ext_mgr is not None and hasattr(ext_mgr, "refresh_repo"):
            try:
                result["repo"] = await ext_mgr.refresh_repo(clean, github_token=getattr(state, "github_token", ""))
            except Exception as exc:  # noqa: BLE001
                _LOGGER.debug("Extension repo refresh failed for %s: %s", clean, exc)
        return result

    @router.delete("/api/v1/plugins/repos", dependencies=admin_auth)
    async def remove_plugin_repo(url: str = Query(..., min_length=1)) -> dict[str, Any]:
        clean = url.strip()
        result = _hub().remove_repo(clean)
        ext_mgr = getattr(state, "extensions", None)
        if ext_mgr is not None and hasattr(ext_mgr, "remove_repo"):
            result["ext_removed"] = bool(ext_mgr.remove_repo(clean))
        return result

    @router.post("/api/v1/plugins/tap", dependencies=user_auth)
    async def tap_plugin_item(payload: dict[str, Any]) -> dict[str, Any]:
        ext_mgr = getattr(state, "extensions", None)
        if ext_mgr is None or not hasattr(ext_mgr, "call_ordered"):
            return {"handled": False, "result": None}
        ans = await asyncio.to_thread(ext_mgr.call_ordered, "tap", payload)
        return {"handled": ans is not None, "result": ans}

    @router.get("/api/v1/plugins/{slug}/icon")
    async def get_plugin_icon(slug: str) -> FileResponse:
        ext_mgr = getattr(state, "extensions", None)
        ext = ext_mgr.extensions.get(slug) if ext_mgr is not None and hasattr(ext_mgr, "extensions") else None
        if ext is None:
            raise HTTPException(status_code=404, detail="Plugin icon not found")
        meta = _read_ext_manifest_meta(ext)
        if not meta["icon_path"]:
            raise HTTPException(status_code=404, detail="Plugin icon not found")
        return FileResponse(meta["icon_path"], media_type="image/png")

    @router.get("/api/v1/plugins/{slug}/settings", dependencies=user_auth)
    async def get_plugin_settings(slug: str) -> dict[str, Any]:
        data = _hub().get_settings(slug)
        ext_mgr = getattr(state, "extensions", None)
        ext = ext_mgr.extensions.get(slug) if ext_mgr is not None and hasattr(ext_mgr, "extensions") else None
        if ext is not None:
            meta = _read_ext_manifest_meta(ext)
            data["options"] = {**dict(getattr(ext, "settings", {}) or {}), **dict(data.get("options") or {})}
            data["schema"] = data.get("schema") or meta["settings_schema"]
            data["settings"] = data["options"]
            data["has_icon"] = meta["has_icon"]
            data["permissions"] = meta["permissions"]
        return {"ok": True, **data}

    @router.put("/api/v1/plugins/{slug}/settings", dependencies=admin_auth)
    async def update_plugin_settings(slug: str, req: PluginSettingsUpdateRequest) -> dict[str, Any]:
        opts = dict(req.options or {})
        if req.settings:
            opts.update(req.settings)
        res = _hub().update_settings(slug, opts, secrets=req.secrets)
        if not res.get("ok"):
            raise HTTPException(status_code=400, detail=res.get("error", "settings update failed"))
        ext_mgr = getattr(state, "extensions", None)
        if ext_mgr is not None and hasattr(ext_mgr, "update_settings") and hasattr(ext_mgr, "extensions"):
            if slug in ext_mgr.extensions:
                ext_mgr.update_settings(slug, opts)
        return res

    @router.get("/api/v1/plugins/{slug}/state", dependencies=user_auth)
    async def get_plugin_state(slug: str) -> dict[str, Any]:
        clean = slug.strip().lower()
        try:
            from server.hermes_hub.system_plugins_api import read_system_plugin_state

            sys_state = await read_system_plugin_state(clean)
            if sys_state is not None:
                return {"ok": True, "state": sys_state}
        except Exception as exc:  # noqa: BLE001
            _LOGGER.debug("System plugin state read failed for %s: %s", clean, exc)
        persisted = _hub().get_system_state(clean)
        if persisted:
            return {"ok": True, "state": {"slug": clean, **persisted}}
        raise HTTPException(status_code=404, detail=f"Unknown plugin state: {clean}")

    @router.post("/api/v1/plugins/{slug}/actions/{action}", dependencies=admin_auth)
    async def invoke_plugin_action(
        slug: str,
        action: str,
        body: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        clean = slug.strip().lower()
        payload = dict(body or {})
        ext_mgr = getattr(state, "extensions", None)
        gh_token = str(getattr(state, "github_token", "") or "")
        if clean == "all" and action == "update-all":
            results: list[dict[str, Any]] = []
            if ext_mgr is not None and hasattr(ext_mgr, "check_and_apply_updates"):
                results = list(await ext_mgr.check_and_apply_updates(github_token=gh_token) or [])
            updated = [r for r in results if isinstance(r, dict) and r.get("status") == "updated"]
            if updated:
                await _broadcast_plugins_updated(state, {"reason": "plugin_update_all", "count": len(updated)})
            return {"ok": True, "updated": updated, "results": results, "count": len(updated)}
        if action == "upgrade":
            if ext_mgr is not None and hasattr(ext_mgr, "extensions") and clean in ext_mgr.extensions:
                ext = ext_mgr.extensions[clean]
                if hasattr(ext_mgr, "install_from_repos"):
                    has_pending = bool(getattr(ext, "pending_update", None))
                    if not has_pending and hasattr(ext_mgr, "refresh_pending_updates"):
                        ext_mgr.refresh_pending_updates()
                        has_pending = bool(getattr(ext, "pending_update", None))
                    if not has_pending:
                        return {
                            "ok": True,
                            "id": clean,
                            "slug": clean,
                            "version": ext.manifest.version,
                            "status": "up_to_date",
                        }
                    try:
                        upgraded = await ext_mgr.install_from_repos(
                            clean,
                            github_token=gh_token,
                            approve_escalations=bool(payload.get("approve_escalations", False)),
                        )
                    except PermissionError as exc:
                        raise HTTPException(status_code=400, detail=str(exc)) from exc
                    except Exception as exc:  # noqa: BLE001
                        raise HTTPException(status_code=502, detail=f"upgrade failed: {exc}") from exc
                    if upgraded is not None:
                        await _broadcast_plugins_updated(
                            state, {"reason": "plugin_upgrade", "slug": upgraded.manifest.id}
                        )
                        return {
                            "ok": True,
                            "id": upgraded.manifest.id,
                            "slug": upgraded.manifest.id,
                            "version": upgraded.manifest.version,
                            "status": "updated",
                        }
                return {
                    "ok": True,
                    "id": clean,
                    "slug": clean,
                    "version": ext.manifest.version,
                    "status": "up_to_date",
                }
            for item in _hub().list_plugins():
                if str(item.get("slug") or "").strip().lower() == clean:
                    return {
                        "ok": True,
                        "id": clean,
                        "slug": clean,
                        "version": str(item.get("version") or "1.0.0"),
                        "status": "up_to_date",
                    }
            raise HTTPException(status_code=404, detail=f"plugin_not_found: {clean}")
        try:
            from server.hermes_hub.system_plugins_api import CORE_SYSTEM_SLUGS, dispatch_system_plugin_action

            if clean in CORE_SYSTEM_SLUGS:
                status, data = await dispatch_system_plugin_action(clean, action, payload)
                if status >= 400:
                    raise HTTPException(status_code=status, detail=data.get("error", "action failed"))
                return data
        except HTTPException:
            raise
        except Exception as exc:  # noqa: BLE001
            _LOGGER.debug("System plugin action dispatch error for %s/%s: %s", clean, action, exc)
        res = _hub().execute_action(clean, action, payload)
        if not res.get("ok"):
            err = str(res.get("error") or "action failed")
            if err in {"no_handler", "unknown_action"}:
                from server.hermes_hub.js_plugin_runtime import execute_js_plugin_hook, is_js_plugin

                if is_js_plugin(clean):
                    opts = _effective_js_options(clean)
                    js_res = await execute_js_plugin_hook(
                        clean,
                        "onAction",
                        {"actionId": action, "params": payload},
                        options=opts,
                    )
                    if (
                        js_res.get("ok")
                        and "." in action
                        and isinstance(js_res.get("result"), dict)
                        and str(js_res["result"].get("error") or "").startswith("Unsupported action")
                    ):
                        js_res = await execute_js_plugin_hook(
                            clean,
                            "onAction",
                            {"actionId": action.rsplit(".", 1)[-1], "params": payload},
                            options=opts,
                        )
                    if js_res.get("ok"):
                        return js_res
                    if js_res.get("error") not in {"hook_not_found", "plugin_js_not_found"}:
                        raise HTTPException(status_code=400, detail=str(js_res.get("error") or "js_action_failed"))
            code = 404 if err in {"no_handler", "unknown_action"} else 400
            raise HTTPException(status_code=code, detail=err)
        return res

    @router.get("/api/v1/plugins/{slug}/cards", dependencies=user_auth)
    async def get_plugin_cards(slug: str) -> dict[str, Any]:
        from server.hermes_hub.js_plugin_runtime import execute_js_plugin_hook, is_js_plugin

        clean = slug.strip().lower()
        if not is_js_plugin(clean):
            raise HTTPException(status_code=404, detail=f"Unknown JS plugin: {clean}")
        opts = _effective_js_options(clean)
        res = await execute_js_plugin_hook(clean, "onConnectorCards", {}, options=opts)
        if not res.get("ok"):
            status_code = 404 if res.get("error") in {"hook_not_found", "plugin_js_not_found"} else 400
            raise HTTPException(status_code=status_code, detail=str(res.get("error") or "cards_failed"))
        cards = res.get("result")
        return {"ok": True, "slug": clean, "cards": cards if isinstance(cards, list) else []}

    @router.post("/api/v1/plugins/{slug}/hooks/{hook}", dependencies=admin_auth)
    async def invoke_plugin_hook(
        slug: str,
        hook: str,
        body: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        from server.hermes_hub.js_plugin_runtime import execute_js_plugin_hook, is_js_plugin

        clean = slug.strip().lower()
        if not is_js_plugin(clean):
            raise HTTPException(status_code=404, detail=f"Unknown JS plugin: {clean}")
        payload = dict(body or {})
        override_opts = payload.get("options") if isinstance(payload.get("options"), dict) else None
        opts = _effective_js_options(clean, override_opts)
        res = await execute_js_plugin_hook(clean, hook, payload, options=opts)
        if not res.get("ok"):
            err = str(res.get("error") or "hook_failed")
            code = 404 if err in {"hook_not_found", "plugin_js_not_found", "unsupported_hook"} else 400
            raise HTTPException(status_code=code, detail=err)
        return res

    @router.post("/api/v1/plugins/{slug}/toggle", dependencies=admin_auth)
    async def toggle_plugin(
        slug: str,
        body: dict[str, Any],
        principal: AuthPrincipal = Depends(get_admin),
    ) -> dict[str, Any]:
        clean_slug = slug.strip().lower()
        enabled = bool(body.get("enabled", True))
        res = _hub().toggle_plugin(clean_slug, enabled)
        if not res.get("ok"):
            status_code = 403 if res.get("error") == "core_protected" else 400
            raise HTTPException(status_code=status_code, detail=res.get("error", "toggle failed"))
        ext_mgr = getattr(state, "extensions", None)
        if ext_mgr is not None and hasattr(ext_mgr, "set_enabled") and hasattr(ext_mgr, "extensions"):
            if clean_slug in ext_mgr.extensions:
                ext_mgr.set_enabled(clean_slug, enabled)
        ledger = load_ledger(data_dir, principal.user_id)
        plugins_map = ledger.setdefault("plugins", {})
        entry = plugins_map.get(clean_slug) if isinstance(plugins_map.get(clean_slug), dict) else {}
        now_ms = int(time.time() * 1000)
        plugins_map[clean_slug] = {**entry, "slug": clean_slug, "enabled": enabled, "updatedAtMs": now_ms}
        save_ledger(data_dir, principal.user_id, ledger)
        if hasattr(state, "options") and isinstance(state.options, dict):
            state.options[f"{clean_slug}_enabled"] = enabled
        if hasattr(state, "ui_prefs") and isinstance(state.ui_prefs, dict):
            state.ui_prefs[f"{clean_slug}_enabled"] = enabled
        await _broadcast_plugins_updated(
            state,
            {"reason": "plugin_toggle", "slug": clean_slug, "enabled": enabled, "user_id": principal.user_id},
        )
        return {"ok": True, "slug": clean_slug, "enabled": enabled, "updatedAtMs": now_ms}

    register_js_plugin_routes(router, user_auth, _hub)

    @router.delete("/api/v1/plugins/{slug}", dependencies=admin_auth)
    async def uninstall_plugin(slug: str, soft: bool = Query(True)) -> dict[str, Any]:
        clean = slug.strip().lower()
        res = _hub().uninstall_plugin(clean, soft=soft)
        if not res.get("ok"):
            status_code = 403 if res.get("error") == "core_protected" else 400
            raise HTTPException(status_code=status_code, detail=res.get("error", "uninstall failed"))
        ext_mgr = getattr(state, "extensions", None)
        if not soft and ext_mgr is not None and hasattr(ext_mgr, "uninstall_extension"):
            if hasattr(ext_mgr, "extensions") and clean in ext_mgr.extensions:
                ext_mgr.uninstall_extension(clean)
        await _broadcast_plugins_updated(state, {"reason": "plugin_uninstall", "slug": clean})
        return {"uninstalled": clean, **res}

    return router
