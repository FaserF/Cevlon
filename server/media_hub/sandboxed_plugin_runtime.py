# SPDX-License-Identifier: GPL-3.0-only
"""Server-side sandboxed JS plugin runtime binding all 9 SandboxedLauncherPlugin facets.

Executes bundled `plugins/*/plugin.js` hooks inside an isolated Node.js `vm.createContext`
sandbox with strict source validation, timeouts, and zero access to host modules/process.
"""

from __future__ import annotations

import json
import logging
import re
import shutil
import subprocess
from dataclasses import dataclass
from pathlib import Path
from typing import Any

import yaml

from .plugin_catalog_service import _resolve_plugins_dir

_LOGGER = logging.getLogger("media_hub.sandboxed_plugin_runtime")

# The 9 core SandboxedLauncherPlugin facets + 2 notification facets.
CORE_FACET_HOOKS: dict[str, tuple[str, ...]] = {
    "virtual_app": ("onVirtualAppPage",),
    "media_catalog": ("onMediaBrowse", "onMediaResolveStream"),
    "audio_source": ("onAudioSearch", "onAudioResolveStream"),
    "smart_home": ("onSmartHomeEntities", "onSmartHomeCall"),
    "connector_interface": ("onConnectorCards",),
    "automation": ("onAction",),
    "settings_panel": ("onSettingsChanged", "onAction"),
    "inline_preview": ("resolvePreview",),
    "update_source": (
        "onUpdateCheck",
        "onUpdateInstall",
        "onUpdateSkip",
        "onUpdateClearSkip",
        "onUpdateCancel",
        "onUpdateReleaseNotes",
    ),
    "notification_assistant": ("onNotificationTriage", "onAssistantJob", "onReflexFeedback"),
    "notification_source": (
        "onNotificationSourcePoll",
        "onNotificationSourceAct",
        "onNotificationSourceDismiss",
    ),
}

# Canonical PluginFacetNames / PluginCapability aliases mapped to CORE_FACET_HOOKS keys.
_FACET_ALIASES: dict[str, str] = {
    "connector": "connector_interface",
    "settings": "settings_panel",
    "cinema_source": "media_catalog",
    "smart_home_interface": "smart_home",
    "automation_actions": "automation",
}

# Primary hook name -> (aliases, arg_mode) matching SandboxedPluginRuntime.kt.
HOOK_SPECS: dict[str, tuple[tuple[str, ...], str]] = {
    "onHomeShelves": (("homeShelves",), "ctx"),
    "onSearch": (("search",), "query_ctx"),
    "onAction": (("executeAction",), "action_params_ctx"),
    "onSettingsChanged": (("healthCheck",), "ctx"),
    "onVirtualAppPage": (("virtualAppPage",), "route_params_ctx"),
    "onMediaBrowse": (("mediaBrowse",), "library_page_ctx"),
    "onMediaResolveStream": (("resolveStream",), "item_ctx"),
    "onAudioSearch": (("searchTracks",), "query_ctx"),
    "onAudioResolveStream": (("resolveAudioStream",), "track_ctx"),
    "onSmartHomeEntities": (("listEntities",), "domain_ctx"),
    "onSmartHomeCall": (("callService",), "smarthome_call"),
    "onConnectorCards": (("summaryCards",), "ctx"),
    "onNotificationTriage": (("triageNotification",), "ctx"),
    "onAssistantJob": (("runAssistantJob",), "ctx_ctx"),
    "onReflexFeedback": (("reflexFeedback",), "ctx_ctx"),
    "onNotificationSourcePoll": (("pollNotifications",), "ctx"),
    "onNotificationSourceAct": (("executeRemoteAction",), "ctx_ctx"),
    "onNotificationSourceDismiss": (("dismissRemote",), "ctx_ctx"),
    "onUpdateCheck": (("checkUpdates",), "ctx"),
    "onUpdateInstall": (("installUpdate",), "ctx"),
    "onUpdateSkip": (("skipUpdate",), "ctx"),
    "onUpdateClearSkip": (("clearSkip",), "ctx"),
    "onUpdateCancel": (("cancelUpdate",), "ctx"),
    "onUpdateReleaseNotes": (("fetchReleaseNotes",), "ctx"),
    "resolvePreview": (("onInlinePreviewResolve",), "ctx"),
}

_FORBIDDEN_PATTERNS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"\beval\s*\("), "eval() is forbidden in sandboxed plugins"),
    (re.compile(r"\bnew\s+Function\b"), "new Function() is forbidden in sandboxed plugins"),
    (re.compile(r"\bFunction\s*\("), "Function() constructor is forbidden in sandboxed plugins"),
    (re.compile(r"\bRuntime\.getRuntime\b"), "Process execution is forbidden"),
    (re.compile(r"\bProcessBuilder\b"), "ProcessBuilder is forbidden"),
    (re.compile(r"\bjava\.lang\.reflect\b"), "Reflection is forbidden"),
    (re.compile(r"\bClass\.forName\b"), "Class.forName reflection is forbidden"),
    (re.compile(r"\bchild_process\b"), "child_process is forbidden"),
    (re.compile(r"\brequire\s*\("), "require() module loading is forbidden"),
    (re.compile(r"\b__proto__\b"), "Prototype mutation (__proto__) is forbidden"),
    (re.compile(r"constructor\s*\.\s*constructor"), "constructor.constructor escape is forbidden"),
    (re.compile(r"\bimportScripts\s*\("), "importScripts() is forbidden"),
    (re.compile(r"\bprocess\.env\b"), "process.env access is forbidden"),
)

_VM_RUNNER_JS = r"""
const vm = require('vm');
let raw = '';
process.stdin.setEncoding('utf8');
process.stdin.on('data', (chunk) => { raw += chunk; });
process.stdin.on('end', () => {
  try {
    const req = JSON.parse(raw);
    const store = Object.create(null);
    const sandbox = {
      console: { log() {}, debug() {}, info() {}, warn() {}, error() {} },
      storage: {
        get: (k) => (k in store ? store[k] : null),
        set: (k, v) => { store[k] = String(v ?? ''); },
        remove: (k) => { delete store[k]; },
      },
      Date, Math, JSON, Object, Array, String, Number, Boolean, RegExp, Error,
    };
    const ctx = vm.createContext(sandbox, { codeGeneration: { strings: false, wasm: false } });
    vm.runInContext(req.source, ctx, { timeout: req.timeoutMs || 1500 });
    const names = [req.hook, ...(req.aliases || [])];
    const fnName = names.find((n) => typeof sandbox[n] === 'function');
    if (!fnName) {
      process.stdout.write(JSON.stringify({ ok: false, error: 'hook_not_found', hook: req.hook }));
      return;
    }
    const out = sandbox[fnName].apply(null, req.args || []);
    const wrapped = Array.isArray(out) ? { items: out } : (out && typeof out === 'object' ? out : { value: out });
    process.stdout.write(JSON.stringify({ ok: true, hook: fnName, result: wrapped }));
  } catch (err) {
    process.stdout.write(JSON.stringify({ ok: false, error: String(err && err.message || err) }));
  }
});
"""


_INT_RANGE_RE = re.compile(r"^int\(\s*(-?\d+)\s*,\s*(-?\d+)\s*\)$")
_LIST_ENUM_RE = re.compile(r"^list\((.+)\)$")


def coerce_typed_options(
    schema: dict[str, Any] | None,
    defaults: dict[str, Any] | None,
    overrides: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Coerce runtime plugin options against a config.yaml schema + defaults.

    Supports all 37 declared schema expressions across the 89 official plugins:
    bool, int, int(min,max), str, url, list, and list(a|b|c).
    """
    sch = schema if isinstance(schema, dict) else {}
    defs = defaults if isinstance(defaults, dict) else {}
    ov = overrides if isinstance(overrides, dict) else {}
    resolved: dict[str, Any] = {}
    keys = list(dict.fromkeys([*defs.keys(), *sch.keys(), *ov.keys()]))
    for key in keys:
        raw = ov[key] if key in ov and ov[key] is not None else defs.get(key)
        spec = str(sch.get(key) or "").strip()
        if not spec:
            resolved[key] = raw
            continue
        if spec == "bool":
            if isinstance(raw, bool):
                resolved[key] = raw
            elif isinstance(raw, (int, float)):
                resolved[key] = bool(raw)
            elif isinstance(raw, str):
                low = raw.strip().lower()
                if low in ("true", "1", "yes", "on"):
                    resolved[key] = True
                elif low in ("false", "0", "no", "off"):
                    resolved[key] = False
                else:
                    resolved[key] = bool(defs.get(key, False))
            else:
                resolved[key] = bool(defs.get(key, False))
            continue
        if spec == "int" or _INT_RANGE_RE.match(spec):
            m = _INT_RANGE_RE.match(spec)
            fallback = defs.get(key, 0)
            try:
                num = int(raw) if raw is not None and str(raw).strip() != "" else int(fallback or 0)
            except (TypeError, ValueError):
                try:
                    num = int(fallback or 0)
                except (TypeError, ValueError):
                    num = 0
            if m:
                lo, hi = int(m.group(1)), int(m.group(2))
                num = max(lo, min(hi, num))
            resolved[key] = num
            continue
        if spec == "url":
            text = str(raw if raw is not None else defs.get(key, "") or "").strip().rstrip("/")
            resolved[key] = text
            continue
        if spec == "list":
            if isinstance(raw, list):
                resolved[key] = [str(item).strip() for item in raw if str(item).strip()]
            elif isinstance(raw, str):
                resolved[key] = [item.strip() for item in raw.split(",") if item.strip()]
            else:
                fb = defs.get(key)
                resolved[key] = list(fb) if isinstance(fb, list) else []
            continue
        lm = _LIST_ENUM_RE.match(spec)
        if lm:
            choices = [c.strip() for c in lm.group(1).split("|") if c.strip()]
            cand = str(raw if raw is not None else "").strip()
            match = next((c for c in choices if c.lower() == cand.lower()), None)
            if match is None:
                fb = str(defs.get(key) or "").strip()
                match = next((c for c in choices if c.lower() == fb.lower()), choices[0] if choices else cand)
            resolved[key] = match
            continue
        resolved[key] = str(raw if raw is not None else defs.get(key, "") or "").strip()
    return resolved


@dataclass(frozen=True)
class SandboxedJsPlugin:
    slug: str
    name: str
    version: str
    engine: str
    facets: tuple[str, ...]
    capabilities: tuple[str, ...]
    options: dict[str, Any]
    schema: dict[str, str]
    plugin_js: str
    path: Path


def validate_js_source(source: str) -> None:
    """Reject unsafe JS constructs matching SandboxedPluginRuntime.kt."""
    for pattern, reason in _FORBIDDEN_PATTERNS:
        if pattern.search(source):
            raise ValueError(reason)


def _build_args(mode: str, ctx: dict[str, Any]) -> list[Any]:
    if mode == "query_ctx":
        return [str(ctx.get("query") or ""), ctx]
    if mode == "action_params_ctx":
        params = ctx.get("params") if isinstance(ctx.get("params"), dict) else {}
        return [str(ctx.get("actionId") or ctx.get("action_id") or ""), params, ctx]
    if mode == "route_params_ctx":
        params = ctx.get("params") if isinstance(ctx.get("params"), dict) else {}
        return [str(ctx.get("route") or ""), params, ctx]
    if mode == "library_page_ctx":
        return [str(ctx.get("libraryId") or ""), int(ctx.get("page") or 0), ctx]
    if mode == "item_ctx":
        return [str(ctx.get("itemId") or ""), ctx]
    if mode == "track_ctx":
        return [str(ctx.get("trackId") or ""), ctx]
    if mode == "domain_ctx":
        return [str(ctx.get("domainFilter") or ""), ctx]
    if mode == "smarthome_call":
        data = ctx.get("data") if isinstance(ctx.get("data"), dict) else {}
        return [str(ctx.get("domain") or ""), str(ctx.get("service") or ""), str(ctx.get("entityId") or ""), data, ctx]
    if mode == "ctx_ctx":
        return [ctx, ctx]
    return [ctx]


class ServerSandboxedPluginHost:
    """Registry and isolated Node.js VM executor for bundled `plugins/*/plugin.js` modules."""

    def __init__(self, plugins_dir: Path | None = None, timeout_ms: int = 2000) -> None:
        self._plugins_dir = plugins_dir if plugins_dir is not None else _resolve_plugins_dir()
        self._timeout_ms = max(250, int(timeout_ms))
        self._node_bin = shutil.which("node")
        self._plugins: dict[str, SandboxedJsPlugin] = {}
        self.reload()

    def reload(self) -> int:
        self._plugins.clear()
        pdir = self._plugins_dir
        if pdir is None or not pdir.is_dir():
            return 0
        for js_path in sorted(pdir.glob("*/plugin.js")):
            slug = js_path.parent.name
            cfg_path = js_path.parent / "config.yaml"
            cfg: dict[str, Any] = {}
            if cfg_path.is_file():
                try:
                    loaded = yaml.safe_load(cfg_path.read_text(encoding="utf-8"))
                    cfg = loaded if isinstance(loaded, dict) else {}
                except (OSError, yaml.YAMLError) as exc:
                    _LOGGER.warning("Skipping invalid config.yaml for %s: %s", slug, exc)
                    continue
            facets = tuple(str(f).strip() for f in (cfg.get("facets") or []) if str(f).strip())
            caps = tuple(str(c).strip() for c in (cfg.get("capabilities") or []) if str(c).strip())
            try:
                source = js_path.read_text(encoding="utf-8")
                validate_js_source(source)
            except (OSError, ValueError) as exc:
                _LOGGER.warning("Rejected plugin.js for %s: %s", slug, exc)
                continue
            raw_opts = cfg.get("options") if isinstance(cfg.get("options"), dict) else {}
            raw_schema = {
                str(k): str(v)
                for k, v in (cfg.get("schema") if isinstance(cfg.get("schema"), dict) else {}).items()
            }
            self._plugins[slug] = SandboxedJsPlugin(
                slug=slug,
                name=str(cfg.get("name") or slug),
                version=str(cfg.get("version") or "1.0.0"),
                engine=str(cfg.get("engine") or f"js:{slug}"),
                facets=facets,
                capabilities=caps,
                options=dict(raw_opts),
                schema=raw_schema,
                plugin_js=source,
                path=js_path,
            )
        return len(self._plugins)

    def list_plugins(self) -> list[dict[str, Any]]:
        return [
            {
                "slug": p.slug,
                "name": p.name,
                "version": p.version,
                "engine": p.engine,
                "facets": list(p.facets),
                "capabilities": list(p.capabilities),
                "options": dict(p.options),
                "schema": dict(p.schema),
            }
            for p in self._plugins.values()
        ]

    def get_facets(self, slug: str) -> dict[str, Any] | None:
        plugin = self._plugins.get(slug.strip().lower())
        if plugin is None:
            return None
        declared = {
            _FACET_ALIASES.get(f.lower(), f.lower())
            for f in (*plugin.facets, *plugin.capabilities)
        }
        bound: dict[str, list[str]] = {}
        for facet, hooks in CORE_FACET_HOOKS.items():
            if facet in declared:
                bound[facet] = list(hooks)
        return {
            "slug": plugin.slug,
            "engine": plugin.engine,
            "facets": bound,
            "all_supported_facets": list(CORE_FACET_HOOKS.keys()),
        }

    def execute_hook(self, slug: str, hook: str, context: dict[str, Any] | None = None) -> dict[str, Any]:
        plugin = self._plugins.get(slug.strip().lower())
        if plugin is None:
            return {"ok": False, "error": "plugin_not_found", "slug": slug}
        spec = HOOK_SPECS.get(hook)
        if spec is None:
            return {"ok": False, "error": "unsupported_hook", "hook": hook}
        if not self._node_bin:
            return {"ok": False, "error": "node_runtime_unavailable"}
        aliases, mode = spec
        ctx = dict(context or {})
        ctx.setdefault("slug", plugin.slug)
        ctx.setdefault("version", plugin.version)
        opts = dict(ctx.get("options")) if isinstance(ctx.get("options"), dict) else {}
        if isinstance(ctx.get("enabled"), bool) and "enabled" not in opts:
            opts["enabled"] = ctx["enabled"]
        ctx["options"] = opts
        raw_ctx_opts = ctx.get("options") if isinstance(ctx.get("options"), dict) else {}
        ctx["options"] = coerce_typed_options(plugin.schema, plugin.options, raw_ctx_opts)
        payload = json.dumps(
            {
                "source": plugin.plugin_js,
                "hook": hook,
                "aliases": list(aliases),
                "args": _build_args(mode, ctx),
                "timeoutMs": self._timeout_ms,
            }
        )
        try:
            proc = subprocess.run(
                [self._node_bin, "-e", _VM_RUNNER_JS],
                input=payload,
                text=True,
                capture_output=True,
                timeout=max(2.0, (self._timeout_ms / 1000.0) + 1.0),
                check=False,
            )
        except (OSError, subprocess.TimeoutExpired) as exc:
            return {"ok": False, "error": str(exc), "slug": plugin.slug, "hook": hook}
        if proc.returncode != 0 and not proc.stdout.strip():
            return {"ok": False, "error": proc.stderr.strip() or f"exit_{proc.returncode}"}
        try:
            parsed = json.loads(proc.stdout.strip())
            return parsed if isinstance(parsed, dict) else {"ok": False, "error": "invalid_runner_output"}
        except json.JSONDecodeError:
            return {"ok": False, "error": "invalid_json_output"}


_DEFAULT_HOST: ServerSandboxedPluginHost | None = None


def get_sandboxed_plugin_host(plugins_dir: Path | None = None) -> ServerSandboxedPluginHost:
    global _DEFAULT_HOST
    if plugins_dir is not None:
        return ServerSandboxedPluginHost(plugins_dir=plugins_dir)
    if _DEFAULT_HOST is None:
        _DEFAULT_HOST = ServerSandboxedPluginHost()
    return _DEFAULT_HOST


def register_sandboxed_js_handlers(plugin_hub: Any, plugins_dir: Path | None = None) -> int:
    """Bind all bundled JS plugins as system handlers on a PluginHubService instance."""
    if not hasattr(plugin_hub, "register_system_handler"):
        return 0
    host = get_sandboxed_plugin_host(plugins_dir)
    count = 0
    for item in host.list_plugins():
        slug = item["slug"]

        def _make_handler(target_slug: str) -> Any:
            def _handler(action: str, payload: dict[str, Any], cur_state: dict[str, Any]) -> dict[str, Any]:
                state_opts = dict(cur_state or {})
                params = dict(payload or {})
                merged_opts = {**state_opts, **(params.get("options") if isinstance(params.get("options"), dict) else {})}
                ctx = {"actionId": action, "params": params, "options": merged_opts}
                if isinstance(merged_opts.get("enabled"), bool):
                    ctx["enabled"] = merged_opts["enabled"]
                res = host.execute_hook(target_slug, "onAction", ctx)
                return res.get("result", res) if res.get("ok") else res

            return _handler

        plugin_hub.register_system_handler(slug, _make_handler(slug))
        count += 1
    return count
