# SPDX-License-Identifier: GPL-3.0-only
"""Bridge between Cevlon server state, faserf_hub_core.PluginHubService, and system plugins."""

from __future__ import annotations

import logging
import os
import threading
import time
import weakref
from pathlib import Path
from typing import Any

from faserf_hub_core.plugin_hub import PluginHubService

from .plugin_catalog_service import _resolve_plugins_dir, load_plugin_catalog
from .plugin_hub_db_store import PluginHubDbStorage, PluginHubVaultAdapter
from .plugin_js_runtime import PluginJsRegistry
from .routes_extensions import _enriched_extensions_summary

_LOGGER = logging.getLogger("media_hub.plugin_hub_bridge")
_DEFAULT_HUB: PluginHubService | None = None
_DEFAULT_HUB_KEY: tuple[str, str] | None = None
_DEFAULT_JS_REGISTRY: PluginJsRegistry | None = None
_DEFAULT_JS_KEY: str | None = None


def _default_data_dir() -> Path:
    return Path(os.getenv("DATA_DIR", "/data"))


def get_plugin_js_registry(plugins_dir: Path | None = None) -> PluginJsRegistry:
    """Return the shared server-side JS plugin runtime registry for `plugins/*/plugin.js`."""
    global _DEFAULT_JS_REGISTRY, _DEFAULT_JS_KEY
    resolved = plugins_dir if plugins_dir is not None else _resolve_plugins_dir()
    key = str(resolved or "")
    if _DEFAULT_JS_REGISTRY is None or _DEFAULT_JS_KEY != key:
        _DEFAULT_JS_REGISTRY = PluginJsRegistry(plugins_dir=resolved)
        _DEFAULT_JS_KEY = key
    return _DEFAULT_JS_REGISTRY


def _hub_plugin_enabled(hub: PluginHubService, slug: str) -> bool | None:
    clean = str(slug or "").strip().lower()
    for item in hub.list_plugins():
        if str(item.get("slug") or "").strip().lower() == clean:
            enabled = item.get("enabled")
            return bool(enabled) if isinstance(enabled, bool) else None
    return None


def _options_with_secrets(hub: PluginHubService, slug: str) -> dict[str, Any]:
    settings = hub.get_settings(slug)
    merged = dict(settings.get("options") or {})
    if "enabled" not in merged:
        hub_enabled = _hub_plugin_enabled(hub, slug)
        if hub_enabled is not None:
            merged["enabled"] = hub_enabled
    for secret_key in settings.get("configured_secrets") or []:
        val = hub.get_secret(slug, str(secret_key))
        if val:
            merged[str(secret_key)] = val
    return merged


def _attach_js_plugin_handlers(hub: PluginHubService, plugins_dir: Path | None = None) -> None:
    js_reg = get_plugin_js_registry(plugins_dir)
    for slug in js_reg.slugs():
        if slug in getattr(hub, "_system_handlers", {}):
            continue

        def _make_handler(target_slug: str) -> Any:
            def _handler(action: str, payload: dict[str, Any], _state: dict[str, Any]) -> dict[str, Any]:
                opts = _options_with_secrets(hub, target_slug)
                res = js_reg.invoke_hook(
                    target_slug,
                    "onAction",
                    context={"actionId": action, "params": payload},
                    options=opts,
                )
                if not res.get("ok"):
                    return {"ok": False, "error": res.get("error", "js_hook_failed")}
                inner = res.get("result")
                if (
                    "." in action
                    and isinstance(inner, dict)
                    and str(inner.get("error") or "").startswith("Unsupported action")
                ):
                    short_action = action.rsplit(".", 1)[-1]
                    retry = js_reg.invoke_hook(
                        target_slug,
                        "onAction",
                        context={"actionId": short_action, "params": payload},
                        options=opts,
                    )
                    if retry.get("ok"):
                        inner = retry.get("result")
                return {"ok": True, "slug": target_slug, "action": action, "result": inner}

            return _handler

        hub.register_system_handler(slug, _make_handler(slug))


def _attach_system_handlers(hub: PluginHubService) -> None:
    try:
        from server.hermes_hub.system_plugins_api import register_system_plugin_handlers

        register_system_plugin_handlers(hub)
    except Exception as exc:  # noqa: BLE001
        _LOGGER.debug("System plugin handlers unavailable: %s", exc)


def create_plugin_hub(
    data_dir: Path,
    plugins_dir: Path | None = None,
    *,
    state: Any = None,
    vault: Any = None,
    secret: bytes | None = None,
    db_path: Path | None = None,
) -> PluginHubService:
    """Create a PluginHubService backed by SQLite ``plugin_hub_state`` and a Fernet vault."""
    resolved_plugins = plugins_dir if plugins_dir is not None else _resolve_plugins_dir()
    resolved_db = (
        Path(db_path)
        if db_path is not None
        else Path(getattr(getattr(state, "db", None), "sqlite_path", None) or (data_dir / "media_hub.db"))
    )
    resolved_vault = vault if vault is not None else (getattr(state, "vault", None) if state is not None else None)
    resolved_secret = (
        secret
        if secret is not None
        else (getattr(getattr(state, "auth", None), "_secret", None) if state is not None else None)
    )
    db_obj = getattr(state, "db", None) if state is not None else None
    conn_provider = (lambda: getattr(db_obj, "_sqlite_conn", None)) if db_obj is not None else None
    storage = PluginHubDbStorage(
        db_path=resolved_db,
        db_conn_provider=conn_provider,
        legacy_state_file=data_dir / "plugin_hub_state.json",
    )
    secret_vault = PluginHubVaultAdapter(vault=resolved_vault, data_dir=data_dir, secret=resolved_secret)
    hub = PluginHubService(
        plugins_dir=resolved_plugins,
        storage_backend=storage,
        secret_vault=secret_vault,
    )
    _attach_system_handlers(hub)
    _attach_js_plugin_handlers(hub, resolved_plugins)
    return hub


def get_plugin_hub(state: Any = None, data_dir: Path | None = None) -> PluginHubService:
    """Return the PluginHubService attached to ``state`` (or the process-wide default)."""
    if state is not None:
        existing = getattr(state, "plugin_hub", None)
        if isinstance(existing, PluginHubService):
            return existing
        resolved_dir = data_dir or getattr(state, "data_dir", None) or _default_data_dir()
        hub = create_plugin_hub(Path(resolved_dir), state=state)
        try:
            state.plugin_hub = hub
        except AttributeError as exc:
            _LOGGER.debug("State object is immutable; returning unattached PluginHubService: %s", exc)
        return hub
    return get_default_plugin_hub(data_dir=data_dir)


def get_default_plugin_hub(data_dir: Path | None = None) -> PluginHubService:
    """Return the shared process-wide PluginHubService for unified server + update engine."""
    global _DEFAULT_HUB, _DEFAULT_HUB_KEY
    resolved_dir = Path(data_dir) if data_dir is not None else _default_data_dir()
    resolved_plugins = _resolve_plugins_dir()
    key = (str(resolved_dir), str(resolved_plugins or ""))
    if _DEFAULT_HUB is None or _DEFAULT_HUB_KEY != key:
        _DEFAULT_HUB = create_plugin_hub(resolved_dir, plugins_dir=resolved_plugins)
        _DEFAULT_HUB_KEY = key
    return _DEFAULT_HUB


def _system_meta_map() -> dict[str, dict[str, Any]]:
    try:
        from server.hermes_hub.system_plugins_api import load_system_plugins

        return load_system_plugins()
    except Exception as exc:  # noqa: BLE001
        _LOGGER.debug("System plugin metadata unavailable: %s", exc)
        return {}


def build_unified_catalog_payload(
    hub: PluginHubService,
    *,
    channel: str | None = None,
    category: str | None = None,
    platform: str | None = None,
) -> dict[str, Any]:
    """Merge PluginHubService catalog entries with rich catalog/changelog metadata."""
    rich = load_plugin_catalog()
    rich_by_slug = {
        str(p.get("slug") or "").strip().lower(): p
        for p in rich.get("plugins") or []
        if isinstance(p, dict) and p.get("slug")
    }
    plat_filter = platform.strip().lower().replace("-", "") if platform else ""
    merged: list[dict[str, Any]] = []
    for item in hub.get_catalog(channel=channel, category=category):
        slug = str(item.get("slug") or "").strip().lower()
        extra = rich_by_slug.get(slug) or {}
        if plat_filter and plat_filter != "all":
            item_plats = {
                str(p).strip().lower().replace("-", "") for p in (item.get("platforms") or extra.get("platforms") or [])
            }
            if item_plats and "universal" not in item_plats and plat_filter not in item_plats:
                continue
        merged.append(
            {
                **extra,
                **item,
                "slug": slug,
                "settings_placement": item.get("settings_placement") or extra.get("settings_placement"),
                "schema": dict(item.get("schema") or extra.get("schema") or {}),
                "changelog": extra.get("changelog")
                if isinstance(extra.get("changelog"), list)
                else (item.get("changelog") if isinstance(item.get("changelog"), list) else []),
            }
        )
    return {
        "schema_version": str(rich.get("schema_version") or "2.0"),
        "site_url": str(rich.get("site_url") or ""),
        "repo_url": str(rich.get("repo_url") or ""),
        "plugins": merged,
        "audio_extensions": list(rich.get("audio_extensions") or []),
        "repos": hub.list_repos(),
    }


_PLUGINS_CACHE_TTL_S = 10.0
_plugins_cache_lock = threading.Lock()
_plugins_payload_cache: weakref.WeakKeyDictionary[
    Any, tuple[float, int, weakref.ReferenceType[Any], dict[str, Any]]
] = weakref.WeakKeyDictionary()
_plugins_cache_gen: weakref.WeakKeyDictionary[Any, int] = weakref.WeakKeyDictionary()


def invalidate_unified_plugins_cache(state: Any) -> None:
    """Drop the short-lived `/api/v1/plugins` payload cache for `state`."""
    if state is None:
        return
    with _plugins_cache_lock:
        try:
            _plugins_cache_gen[state] = _plugins_cache_gen.get(state, 0) + 1
            _plugins_payload_cache.pop(state, None)
        except TypeError:
            return


def build_unified_plugins_payload_cached(hub: PluginHubService, state: Any) -> dict[str, Any]:
    """Return cached unified plugins payload (10s TTL) to avoid rebuilding on every request."""
    if state is None:
        return build_unified_plugins_payload(hub, state)
    now = time.monotonic()
    try:
        hub_ref = weakref.ref(hub)
        with _plugins_cache_lock:
            gen = _plugins_cache_gen.get(state, 0)
            cached = _plugins_payload_cache.get(state)
            if (
                cached is not None
                and cached[1] == gen
                and cached[2]() is hub
                and (now - cached[0]) < _PLUGINS_CACHE_TTL_S
            ):
                return cached[3]
    except TypeError:
        return build_unified_plugins_payload(hub, state)
    payload = build_unified_plugins_payload(hub, state)
    with _plugins_cache_lock:
        if _plugins_cache_gen.get(state, 0) == gen:
            _plugins_payload_cache[state] = (time.monotonic(), gen, hub_ref, payload)
    return payload


def build_unified_plugins_payload(hub: PluginHubService, state: Any) -> dict[str, Any]:
    """Return merged catalog + installed + health + settings_placement + schema + extensions."""
    rich = load_plugin_catalog()
    rich_by_slug = {
        str(p.get("slug") or "").strip().lower(): p
        for p in rich.get("plugins") or []
        if isinstance(p, dict) and p.get("slug")
    }
    sys_meta = _system_meta_map()
    plugins_out: list[dict[str, Any]] = []
    seen: set[str] = set()

    for item in hub.list_plugins():
        slug = str(item.get("slug") or "").strip().lower()
        if not slug or slug in seen:
            continue
        seen.add(slug)
        extra = rich_by_slug.get(slug) or {}
        smeta = sys_meta.get(slug) or {}
        plugins_out.append(
            {
                **extra,
                **smeta,
                **item,
                "slug": slug,
                "settings_placement": item.get("settings_placement") or extra.get("settings_placement"),
                "schema": dict(item.get("schema") or extra.get("schema") or {}),
                "system_plugin": bool(smeta),
            }
        )

    for slug, smeta in sorted(sys_meta.items()):
        if slug not in seen:
            seen.add(slug)
            plugins_out.append(
                {
                    **smeta,
                    "slug": slug,
                    "installed": True,
                    "enabled": True,
                    "core_protected": not bool(smeta.get("removable", True)),
                    "health": "ok",
                    "settings_placement": None,
                    "schema": {},
                    "options": {},
                    "system_plugin": True,
                }
            )

    ext_summary: list[dict[str, Any]] = []
    if getattr(state, "extensions", None) is not None and hasattr(state.extensions, "extensions"):
        ext_summary = _enriched_extensions_summary(state)

    return {
        "ok": True,
        "plugins": plugins_out,
        "extensions": ext_summary,
        "repos": hub.list_repos(),
        "audio_extensions": list(rich.get("audio_extensions") or []),
    }


__all__ = [
    "build_unified_catalog_payload",
    "build_unified_plugins_payload",
    "create_plugin_hub",
    "get_default_plugin_hub",
    "get_plugin_hub",
    "get_plugin_js_registry",
]
