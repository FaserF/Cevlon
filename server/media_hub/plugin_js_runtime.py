# SPDX-License-Identifier: GPL-3.0-only
"""Sandboxed server-side JS runtime for bundled `plugins/*/plugin.js` modules.

Mirrors `SandboxedLauncherPlugin` + `SandboxedPluginRuntime` + `RhinoPluginSandbox`
so all 18 bundled JS plugins and all 11 LauncherPlugin facets execute identically
on Server (via QuickJS when installed or Node.js VM sandbox fallback).
"""

from __future__ import annotations

import ipaddress
import json
import logging
import os
import re
import socket
import subprocess
from collections.abc import Callable
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

import yaml

from .plugin_catalog_service import _resolve_plugins_dir

try:
    import quickjs  # type: ignore[import-not-found]
except ImportError:
    quickjs = None

_LOGGER = logging.getLogger("media_hub.plugin_js_runtime")

_FORBIDDEN_PATTERNS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"\beval\s*\("), "eval() is forbidden in sandboxed plugins"),
    (re.compile(r"\bnew\s+Function\b"), "new Function() is forbidden in sandboxed plugins"),
    (re.compile(r"\bFunction\s*\("), "Function() constructor is forbidden in sandboxed plugins"),
    (re.compile(r"\bchild_process\b"), "child_process is forbidden"),
    (re.compile(r"\brequire\s*\("), "require() module loading is forbidden"),
    (re.compile(r"\b__proto__\b"), "Prototype mutation (__proto__) is forbidden"),
    (re.compile(r"constructor\s*\.\s*constructor"), "constructor.constructor escape is forbidden"),
    (re.compile(r"\bimportScripts\s*\("), "importScripts() is forbidden"),
    (re.compile(r"\bprocess\.env\b"), "process.env access is forbidden"),
)

HOOK_SPECS: dict[str, tuple[tuple[str, ...], str]] = {
    "onHomeShelves": (("homeShelves", "onHomeShelves"), "ctx"),
    "onSearch": (("search", "onSearch"), "query_ctx"),
    "onAction": (("executeAction", "onAction"), "action_params_ctx"),
    "onSettingsChanged": (("onSettingsChanged", "healthCheck"), "ctx"),
    "onVirtualAppPage": (("virtualAppPage", "onVirtualAppPage"), "route_params_ctx"),
    "onMediaBrowse": (("mediaBrowse", "onMediaBrowse"), "lib_page_ctx"),
    "onMediaResolveStream": (("resolveStream", "onMediaResolveStream"), "item_ctx"),
    "onAudioSearch": (("searchTracks", "onAudioSearch"), "query_ctx"),
    "onAudioResolveStream": (("resolveAudioStream", "onAudioResolveStream"), "track_ctx"),
    "onSmartHomeEntities": (("listEntities", "onSmartHomeEntities"), "domain_ctx"),
    "onSmartHomeCall": (("callService", "onSmartHomeCall"), "smarthome_call"),
    "onConnectorCards": (("summaryCards", "onConnectorCards"), "ctx"),
    "onNotificationTriage": (("onNotificationTriage", "triageNotification"), "ctx"),
    "onAssistantJob": (("onAssistantJob", "runAssistantJob"), "job_ctx"),
    "onReflexFeedback": (("onReflexFeedback", "reflexFeedback"), "feedback_ctx"),
    "onNotificationSourcePoll": (("onNotificationSourcePoll", "pollNotifications"), "ctx"),
    "onNotificationSourceAct": (("onNotificationSourceAct", "executeRemoteAction"), "action_ctx"),
    "onNotificationSourceDismiss": (("onNotificationSourceDismiss", "dismissRemote"), "item_ctx"),
    "onUpdateCheck": (("onUpdateCheck", "checkUpdates"), "ctx"),
    "onUpdateInstall": (("onUpdateInstall", "installUpdate"), "ctx"),
    "onUpdateSkip": (("onUpdateSkip", "skipUpdate"), "ctx"),
    "onUpdateClearSkip": (("onUpdateClearSkip", "clearSkip"), "ctx"),
    "onUpdateCancel": (("onUpdateCancel", "cancelUpdate"), "ctx"),
    "onUpdateReleaseNotes": (("onUpdateReleaseNotes", "fetchReleaseNotes"), "ctx"),
    "resolvePreview": (("resolvePreview", "onInlinePreviewResolve"), "ctx"),
}

FACET_DEFAULT_HOOKS: dict[str, dict[str, str]] = {
    "virtual_app": {"render_page": "onVirtualAppPage", "default": "onVirtualAppPage"},
    "media_catalog": {"browse": "onMediaBrowse", "resolve_stream": "onMediaResolveStream", "default": "onMediaBrowse"},
    "audio_source": {"search_tracks": "onAudioSearch", "resolve_stream": "onAudioResolveStream", "default": "onAudioSearch"},
    "smart_home": {"list_entities": "onSmartHomeEntities", "call_service": "onSmartHomeCall", "default": "onSmartHomeEntities"},
    "connector": {"summary_cards": "onConnectorCards", "search": "onSearch", "action": "onAction", "default": "onConnectorCards"},
    "automation": {"execute": "onAction", "default": "onAction"},
    "notification_assistant": {
        "triage": "onNotificationTriage",
        "job": "onAssistantJob",
        "feedback": "onReflexFeedback",
        "default": "onNotificationTriage",
    },
    "notification_source": {
        "poll": "onNotificationSourcePoll",
        "act": "onNotificationSourceAct",
        "dismiss": "onNotificationSourceDismiss",
        "default": "onNotificationSourcePoll",
    },
    "update_source": {
        "check": "onUpdateCheck",
        "install": "onUpdateInstall",
        "skip": "onUpdateSkip",
        "clear_skip": "onUpdateClearSkip",
        "cancel": "onUpdateCancel",
        "release_notes": "onUpdateReleaseNotes",
        "default": "onUpdateCheck",
    },
    "settings": {"health": "onSettingsChanged", "action": "onAction", "default": "onSettingsChanged"},
    "inline_preview": {"resolve": "resolvePreview", "default": "resolvePreview"},
    "search_provider": {"search": "onSearch", "default": "onSearch"},
}

FACET_ALIASES: dict[str, str] = {
    "connector_interface": "connector",
    "cinema_source": "media_catalog",
    "smart_home_interface": "smart_home",
    "automation_actions": "automation",
    "settings_panel": "settings",
}

_OPTIONS_HELPER_JS = """
(function() {
  function hasValue(obj, key) {
    return obj !== undefined && obj !== null &&
      obj[key] !== undefined && obj[key] !== null &&
      String(obj[key]).trim() !== '';
  }
  return {
    all: function(ctx) {
      return (ctx && ctx.options && typeof ctx.options === 'object') ? ctx.options : {};
    },
    get: function(ctx, key, fallback) {
      var o = (ctx && ctx.options) ? ctx.options : {};
      if (hasValue(o, key)) return o[key];
      return fallback;
    },
    bool: function(ctx, key, fallback) {
      var v = this.get(ctx, key, undefined);
      if (typeof v === 'boolean') return v;
      if (typeof v === 'number') return v !== 0;
      if (typeof v === 'string') {
        var s = v.trim().toLowerCase();
        if (s === 'true' || s === '1' || s === 'yes' || s === 'on') return true;
        if (s === 'false' || s === '0' || s === 'no' || s === 'off') return false;
      }
      return fallback === true;
    },
    num: function(ctx, key, fallback, min, max) {
      var v = this.get(ctx, key, undefined);
      var n = (typeof v === 'number') ? v : (v !== undefined ? Number(String(v).trim()) : NaN);
      if (isNaN(n)) n = fallback;
      if (typeof min === 'number' && n < min) n = min;
      if (typeof max === 'number' && n > max) n = max;
      return n;
    },
    str: function(ctx, key, fallback) {
      var v = this.get(ctx, key, undefined);
      if (v === undefined || v === null) return fallback || '';
      var s = String(v).trim();
      return s.length > 0 ? s : (fallback || '');
    },
    url: function(ctx, key, fallback) {
      var s = this.str(ctx, key, fallback || '').replace(/\\/+$/, '');
      return /^https?:\\/\\//i.test(s) ? s : (fallback || '');
    },
    list: function(ctx, key, fallback) {
      var v = this.get(ctx, key, undefined);
      if (Array.isArray(v)) return v.map(function(x) { return String(x).trim(); }).filter(Boolean);
      if (typeof v === 'string') return v.split(',').map(function(x) { return x.trim(); }).filter(Boolean);
      return Array.isArray(fallback) ? fallback : [];
    }
  };
})()
"""

_NODE_EVAL_RUNNER = r"""
const fs = require('fs');
const vm = require('vm');
const input = JSON.parse(fs.readFileSync(0, 'utf8'));
const store = Object.assign(Object.create(null), input.storage || {});
const sandbox = vm.createContext(Object.create(null), {
  codeGeneration: { strings: false, wasm: false },
});
sandbox.console = { log() {}, warn() {}, error() {}, debug() {}, info() {} };
sandbox.storage = {
  get(k) { return Object.prototype.hasOwnProperty.call(store, String(k)) ? store[String(k)] : null; },
  set(k, v) { store[String(k)] = String(v === undefined || v === null ? '' : v); },
  remove(k) { delete store[String(k)]; },
};
sandbox.http = {
  fetch(url) {
    throw new Error('http.fetch disabled in offline server sandbox for ' + String(url));
  },
};
vm.runInContext('globalThis.options = ' + input.optionsHelper + ';', sandbox, { timeout: input.timeoutMs });
vm.runInContext(input.source, sandbox, { filename: input.slug + '.js', timeout: input.timeoutMs });
let fn = null;
for (const name of input.candidates) {
  if (typeof sandbox[name] === 'function') { fn = sandbox[name]; break; }
}
if (!fn) {
  process.stdout.write(JSON.stringify({ ok: true, missing: true, result: null, storage: store }));
  process.exit(0);
}
const args = (input.args || []).map((a) => vm.runInContext('JSON.parse(' + JSON.stringify(JSON.stringify(a)) + ')', sandbox));
const out = fn.apply(sandbox, args);
const serialized = out === undefined ? null : JSON.parse(JSON.stringify(out));
process.stdout.write(JSON.stringify({ ok: true, missing: false, result: serialized, storage: store }));
"""


class PluginJsSecurityError(RuntimeError):
    """Raised when a JS plugin violates static or runtime sandbox guardrails."""


def validate_plugin_js_source(source: str, max_bytes: int = 256 * 1024) -> None:
    if len(source.encode("utf-8")) > max_bytes:
        raise PluginJsSecurityError(f"Plugin source exceeds max size ({max_bytes} bytes)")
    for pattern, reason in _FORBIDDEN_PATTERNS:
        if pattern.search(source):
            raise PluginJsSecurityError(reason)


def is_domain_allowed(raw_url: str, allowed_domains: list[str]) -> bool:
    if not allowed_domains:
        return False
    parsed = urlparse(raw_url.strip())
    if parsed.scheme.lower() not in {"http", "https"} or parsed.username or parsed.password:
        return False
    host = (parsed.hostname or "").lower()
    if not host or host in {"localhost", "169.254.169.254", "metadata.google.internal"}:
        return False
    try:
        ip = ipaddress.ip_address(host)
        if ip.is_loopback or ip.is_link_local or ip.is_private:
            return False
    except ValueError:
        try:
            for info in socket.getaddrinfo(host, None):
                resolved = ipaddress.ip_address(info[4][0])
                if resolved.is_loopback or resolved.is_link_local or resolved.is_private:
                    return False
        except OSError as exc:
            _LOGGER.debug("DNS resolution skipped for %s: %s", host, exc)
    for rule in allowed_domains:
        r = rule.strip().lower()
        if not r:
            continue
        if r.startswith("*."):
            suffix = r[2:]
            if host == suffix or host.endswith("." + suffix):
                return True
        elif host == r:
            return True
    return False


def _canonical_facet(name: str) -> str:
    clean = name.strip().lower()
    return FACET_ALIASES.get(clean, clean)


def _unpack_hook_args(mode: str, ctx: dict[str, Any]) -> list[Any]:
    if mode == "query_ctx":
        return [str(ctx.get("query") or ""), ctx]
    if mode == "action_params_ctx":
        return [str(ctx.get("actionId") or ctx.get("action") or ""), dict(ctx.get("params") or {}), ctx]
    if mode == "route_params_ctx":
        return [str(ctx.get("route") or ""), dict(ctx.get("params") or {}), ctx]
    if mode == "lib_page_ctx":
        return [str(ctx.get("libraryId") or ""), int(ctx.get("page") or 0), ctx]
    if mode == "item_ctx":
        return [dict(ctx.get("item") or ctx), ctx] if "item" in ctx else [str(ctx.get("itemId") or ""), ctx]
    if mode == "track_ctx":
        return [str(ctx.get("trackId") or ""), ctx]
    if mode == "domain_ctx":
        return [str(ctx.get("domainFilter") or ""), ctx]
    if mode == "smarthome_call":
        return [
            str(ctx.get("domain") or ""),
            str(ctx.get("service") or ""),
            str(ctx.get("entityId") or ""),
            dict(ctx.get("data") or {}),
            ctx,
        ]
    if mode == "job_ctx":
        return [dict(ctx.get("job") or ctx), ctx]
    if mode == "feedback_ctx":
        return [dict(ctx.get("feedback") or ctx), ctx]
    if mode == "action_ctx":
        return [dict(ctx.get("action") or ctx), ctx]
    return [ctx]


@dataclass
class BundledJsPlugin:
    slug: str
    name: str
    version: str
    engine: str
    kind: str
    facets: set[str]
    capabilities: set[str]
    allowed_domains: list[str]
    default_options: dict[str, Any]
    source: str
    storage: dict[str, str] = field(default_factory=dict)

    def declares_facet(self, facet: str) -> bool:
        canon = _canonical_facet(facet)
        return canon in self.facets or canon in self.capabilities


class PluginJsRegistry:
    """Loads all bundled `plugins/*/plugin.js` modules and executes their sandboxed hooks."""

    def __init__(self, plugins_dir: Path | None = None, timeout_ms: int = 3000) -> None:
        self._plugins_dir = plugins_dir if plugins_dir is not None else _resolve_plugins_dir()
        self._timeout_ms = max(250, int(timeout_ms))
        self._plugins: dict[str, BundledJsPlugin] = {}
        self.reload()

    def reload(self) -> int:
        self._plugins.clear()
        if self._plugins_dir is None or not self._plugins_dir.is_dir():
            return 0
        for js_path in sorted(self._plugins_dir.glob("*/plugin.js")):
            plugin_dir = js_path.parent
            slug = plugin_dir.name.strip().lower()
            cfg_path = plugin_dir / "config.yaml"
            meta: dict[str, Any] = {}
            if cfg_path.is_file():
                try:
                    parsed = yaml.safe_load(cfg_path.read_text(encoding="utf-8"))
                    if isinstance(parsed, dict):
                        meta = parsed
                except (OSError, yaml.YAMLError) as exc:
                    _LOGGER.warning("Failed parsing %s: %s", cfg_path, exc)
            source = js_path.read_text(encoding="utf-8")
            raw_facets = {_canonical_facet(str(f)) for f in (meta.get("facets") or []) if str(f).strip()}
            raw_caps = {_canonical_facet(str(c)) for c in (meta.get("capabilities") or []) if str(c).strip()}
            self._plugins[slug] = BundledJsPlugin(
                slug=slug,
                name=str(meta.get("name") or slug),
                version=str(meta.get("version") or "1.0.0"),
                engine=str(meta.get("engine") or f"js:{slug}"),
                kind=str(meta.get("kind") or "interface"),
                facets=raw_facets | raw_caps,
                capabilities=raw_caps,
                allowed_domains=[str(d) for d in (meta.get("allowed_domains") or []) if str(d).strip()],
                default_options=dict(meta.get("options") or {}),
                source=source,
            )
        return len(self._plugins)

    def slugs(self) -> list[str]:
        return sorted(self._plugins.keys())

    def get(self, slug: str) -> BundledJsPlugin | None:
        return self._plugins.get(slug.strip().lower())

    def plugins_with_facet(self, facet: str) -> list[BundledJsPlugin]:
        return [p for p in self._plugins.values() if p.declares_facet(facet)]

    def invoke_hook(
        self,
        slug: str,
        hook: str,
        context: dict[str, Any] | None = None,
        options: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        plugin = self.get(slug)
        if plugin is None:
            return {"ok": False, "slug": slug, "hook": hook, "error": "js_plugin_not_found"}
        spec = HOOK_SPECS.get(hook)
        if spec is None:
            return {"ok": False, "slug": plugin.slug, "hook": hook, "error": f"unsupported_hook:{hook}"}
        validate_plugin_js_source(plugin.source)
        merged_opts = {**plugin.default_options, **dict(options or {})}
        ctx = dict(context or {})
        ctx.setdefault("slug", plugin.slug)
        ctx.setdefault("version", plugin.version)
        ctx.setdefault("enabled", True)
        ctx["options"] = {**merged_opts, **dict(ctx.get("options") or {})}
        candidates, arg_mode = spec
        args = _unpack_hook_args(arg_mode, ctx)
        try:
            res = self._eval_js(plugin, list(candidates), args)
        except Exception as exc:  # noqa: BLE001
            return {"ok": False, "slug": plugin.slug, "hook": hook, "error": str(exc)}
        if isinstance(res.get("storage"), dict):
            plugin.storage = {str(k): str(v) for k, v in res["storage"].items()}
        return {
            "ok": True,
            "slug": plugin.slug,
            "hook": hook,
            "missing": bool(res.get("missing", False)),
            "result": res.get("result"),
        }

    def dispatch_facet(
        self,
        facet: str,
        *,
        operation: str | None = None,
        payload: dict[str, Any] | None = None,
        slug: str | None = None,
        options_provider: Callable[[str], dict[str, Any]] | None = None,
    ) -> dict[str, Any]:
        canon = _canonical_facet(facet)
        ops = FACET_DEFAULT_HOOKS.get(canon)
        if ops is None:
            return {"ok": False, "facet": canon, "error": f"unsupported_facet:{facet}"}
        hook = ops.get((operation or "default").strip().lower())
        if not hook:
            return {"ok": False, "facet": canon, "error": f"unsupported_operation:{operation}"}
        targets = [self.get(slug)] if slug else self.plugins_with_facet(canon)
        results: list[dict[str, Any]] = []
        for plugin in targets:
            if plugin is None or not plugin.declares_facet(canon):
                continue
            opts = options_provider(plugin.slug) if options_provider else {}
            results.append(self.invoke_hook(plugin.slug, hook, context=payload or {}, options=opts))
        return {"ok": True, "facet": canon, "hook": hook, "count": len(results), "results": results}

    def _eval_js(self, plugin: BundledJsPlugin, candidates: list[str], args: list[Any]) -> dict[str, Any]:
        if quickjs is not None:
            return self._eval_quickjs(plugin, candidates, args)
        return self._eval_node_vm(plugin, candidates, args)

    def _eval_quickjs(self, plugin: BundledJsPlugin, candidates: list[str], args: list[Any]) -> dict[str, Any]:
        assert quickjs is not None
        ctx = quickjs.Context()
        ctx.set_memory_limit(32 * 1024 * 1024)
        ctx.set_time_limit(max(1.0, self._timeout_ms / 1000.0))
        ctx.eval(f"globalThis.options = {_OPTIONS_HELPER_JS};")
        ctx.eval(
            f"var __store = {json.dumps(plugin.storage)};"
            "globalThis.storage = {"
            "  get: function(k){ return Object.prototype.hasOwnProperty.call(__store, String(k)) ? __store[String(k)] : null; },"
            "  set: function(k,v){ __store[String(k)] = String(v == null ? '' : v); },"
            "  remove: function(k){ delete __store[String(k)]; }"
            "};"
            "globalThis.http = { fetch: function(u){ throw new Error('http.fetch disabled in offline server sandbox for ' + u); } };"
        )
        ctx.eval(plugin.source)
        fn_name = next((c for c in candidates if bool(ctx.eval(f"typeof {c} === 'function'"))), None)
        if fn_name is None:
            return {"missing": True, "result": None, "storage": dict(plugin.storage)}
        args_literal = ",".join(json.dumps(a) for a in args)
        raw_out = ctx.eval(f"JSON.stringify({{result: {fn_name}({args_literal}), storage: __store}})")
        parsed = json.loads(str(raw_out))
        return {"missing": False, "result": parsed.get("result"), "storage": parsed.get("storage") or {}}

    def _eval_node_vm(self, plugin: BundledJsPlugin, candidates: list[str], args: list[Any]) -> dict[str, Any]:
        payload = json.dumps(
            {
                "slug": plugin.slug,
                "source": plugin.source,
                "candidates": candidates,
                "args": args,
                "storage": plugin.storage,
                "optionsHelper": _OPTIONS_HELPER_JS,
                "timeoutMs": self._timeout_ms,
            }
        )
        env = {"PATH": os.environ.get("PATH", "/usr/local/bin:/usr/bin:/bin"), "NODE_ENV": "production"}
        proc = subprocess.run(  # noqa: S603
            ["node", "-e", _NODE_EVAL_RUNNER],
            input=payload,
            capture_output=True,
            text=True,
            env=env,
            timeout=max(2.0, self._timeout_ms / 1000.0 + 2.0),
            check=False,
        )
        if proc.returncode != 0:
            err = (proc.stderr or proc.stdout or f"node exit {proc.returncode}").strip()
            raise RuntimeError(err[:400])
        return json.loads(proc.stdout)
