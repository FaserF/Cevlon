# SPDX-License-Identifier: GPL-3.0-only
"""Sandboxed runtime dispatcher for bundled `plugins/*/plugin.js` modules on Server.

Supports all 9 SandboxedLauncherPlugin facets plus notification assistant and
notification source hooks, using QuickJS when installed or isolated `node:vm`.
"""

from __future__ import annotations

import asyncio
import json
import logging
import os
import re
import shutil
from pathlib import Path
from typing import Any

import yaml

from server.security_utils import sanitize_filename_segment

try:
    import quickjs  # type: ignore[import-not-found]
except ImportError:
    quickjs = None

log = logging.getLogger("hub.js_plugin_runtime")

_SLUG_RE = re.compile(r"^[a-z0-9][a-z0-9_-]{0,63}$")
_MAX_SOURCE_BYTES = 256 * 1024
_DEFAULT_TIMEOUT_S = 2.0

_FORBIDDEN_PATTERNS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"\beval\s*\("), "eval() is forbidden"),
    (re.compile(r"\bnew\s+Function\b"), "new Function() is forbidden"),
    (re.compile(r"\bFunction\s*\("), "Function() constructor is forbidden"),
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

# Maps canonical hook wire name -> ordered JS function candidates (matching SandboxedPluginRuntime.kt)
HOOK_CANDIDATES: dict[str, tuple[str, ...]] = {
    "onHomeShelves": ("onHomeShelves", "homeShelves"),
    "onSearch": ("onSearch", "search"),
    "onAction": ("onAction", "executeAction"),
    "onSettingsChanged": ("onSettingsChanged", "healthCheck"),
    "onVirtualAppPage": ("onVirtualAppPage", "virtualAppPage"),
    "onMediaBrowse": ("onMediaBrowse", "mediaBrowse"),
    "onMediaResolveStream": ("onMediaResolveStream", "resolveStream"),
    "onAudioSearch": ("onAudioSearch", "searchTracks"),
    "onAudioResolveStream": ("onAudioResolveStream", "resolveAudioStream"),
    "onSmartHomeEntities": ("onSmartHomeEntities", "listEntities"),
    "onSmartHomeCall": ("onSmartHomeCall", "callService"),
    "onConnectorCards": ("onConnectorCards", "summaryCards"),
    "onNotificationTriage": ("onNotificationTriage", "triageNotification"),
    "onAssistantJob": ("onAssistantJob", "runAssistantJob"),
    "onReflexFeedback": ("onReflexFeedback", "reflexFeedback"),
    "onNotificationSourcePoll": ("onNotificationSourcePoll", "pollNotifications"),
    "onNotificationSourceAct": ("onNotificationSourceAct", "executeRemoteAction"),
    "onNotificationSourceDismiss": ("onNotificationSourceDismiss", "dismissRemote"),
    "onUpdateCheck": ("onUpdateCheck", "checkUpdates"),
    "onUpdateInstall": ("onUpdateInstall", "installUpdate"),
    "onUpdateSkip": ("onUpdateSkip", "skipUpdate"),
    "onUpdateClearSkip": ("onUpdateClearSkip", "clearSkip"),
    "onUpdateCancel": ("onUpdateCancel", "cancelUpdate"),
    "onUpdateReleaseNotes": ("onUpdateReleaseNotes", "fetchReleaseNotes"),
    "resolvePreview": ("resolvePreview", "onInlinePreviewResolve"),
}

_NODE_RUNNER = r"""
const vm = require('node:vm');
let raw = '';
process.stdin.setEncoding('utf8');
process.stdin.on('data', (c) => { raw += c; if (raw.length > 524288) process.exit(2); });
process.stdin.on('end', () => {
  try {
    const req = JSON.parse(raw);
    const store = Object.create(null);
    const sandbox = Object.create(null);
    sandbox.JSON = JSON;
    sandbox.Math = Math;
    sandbox.Date = Date;
    sandbox.RegExp = RegExp;
    sandbox.Array = Array;
    sandbox.Object = Object;
    sandbox.String = String;
    sandbox.Number = Number;
    sandbox.Boolean = Boolean;
    sandbox.parseInt = parseInt;
    sandbox.parseFloat = parseFloat;
    sandbox.isNaN = isNaN;
    sandbox.isFinite = isFinite;
    sandbox.console = { debug: () => {}, log: () => {}, warn: () => {}, error: () => {} };
    sandbox.storage = {
      get: (k) => (Object.prototype.hasOwnProperty.call(store, String(k)) ? store[String(k)] : null),
      set: (k, v) => { store[String(k)] = v; return true; },
      remove: (k) => { delete store[String(k)]; return true; },
    };
    const ctx = vm.createContext(sandbox, { codeGeneration: { strings: false, wasm: false } });
    const timeout = Math.max(100, Math.min(5000, Number(req.timeout_ms || 2000)));
    vm.runInContext(String(req.source || ''), ctx, { timeout, filename: String(req.slug || 'plugin') + '.js' });
    const candidates = Array.isArray(req.candidates) ? req.candidates : [];
    const args = Array.isArray(req.args) ? req.args : [];
    let found = null;
    for (const name of candidates) {
      if (typeof sandbox[name] === 'function') { found = name; break; }
    }
    if (!found) {
      process.stdout.write(JSON.stringify({ ok: false, error: 'hook_not_found', hook: req.hook }));
      return;
    }
    const callCode = `${found}.apply(null, ${JSON.stringify(args)})`;
    const result = vm.runInContext(callCode, ctx, { timeout });
    process.stdout.write(JSON.stringify({ ok: true, hook: found, result: result === undefined ? null : result }));
  } catch (err) {
    process.stdout.write(JSON.stringify({ ok: false, error: String((err && err.message) || err) }));
  }
});
"""


def plugins_dir() -> Path:
    override = os.environ.get("CEVLON_PLUGINS_DIR", "").strip()
    if override:
        return Path(override)
    return Path(__file__).resolve().parents[2] / "plugins"


def _safe_slug(slug: str) -> str | None:
    clean = str(slug or "").strip().lower()
    return clean if _SLUG_RE.match(clean) else None


def validate_js_source(source: str) -> str | None:
    if len(source.encode("utf-8")) > _MAX_SOURCE_BYTES:
        return f"plugin.js exceeds max payload size ({_MAX_SOURCE_BYTES} bytes)"
    for pattern, message in _FORBIDDEN_PATTERNS:
        if pattern.search(source):
            return message
    return None


def _load_manifest_and_source(slug: str) -> tuple[dict[str, Any], str] | None:
    safe = _safe_slug(slug)
    if not safe:
        return None
    try:
        safe = sanitize_filename_segment(safe)
    except ValueError:
        return None
    base_abs = os.path.normpath(os.path.realpath(os.fspath(plugins_dir())))
    plugin_abs = os.path.normpath(os.path.realpath(os.path.join(base_abs, safe)))
    if not plugin_abs.startswith(base_abs + os.sep):
        return None
    js_abs = os.path.normpath(os.path.realpath(os.path.join(plugin_abs, "plugin.js")))
    if not js_abs.startswith(plugin_abs + os.sep) or not os.path.isfile(js_abs):
        return None
    cfg_abs = os.path.normpath(os.path.realpath(os.path.join(plugin_abs, "config.yaml")))
    manifest: dict[str, Any] = {"slug": safe}
    if cfg_abs.startswith(plugin_abs + os.sep) and os.path.isfile(cfg_abs):
        try:
            loaded = yaml.safe_load(Path(cfg_abs).read_text(encoding="utf-8"))
            if isinstance(loaded, dict):
                manifest = loaded
        except (OSError, yaml.YAMLError) as exc:
            log.warning("Failed parsing manifest for %s: %s", safe, exc)
    source = Path(js_abs).read_text(encoding="utf-8")
    return manifest, source


def is_js_plugin(slug: str) -> bool:
    safe = _safe_slug(slug)
    if not safe:
        return False
    try:
        safe = sanitize_filename_segment(safe)
    except ValueError:
        return False
    base_abs = os.path.normpath(os.path.realpath(os.fspath(plugins_dir())))
    js_abs = os.path.normpath(os.path.realpath(os.path.join(base_abs, safe, "plugin.js")))
    if not js_abs.startswith(base_abs + os.sep):
        return False
    return os.path.isfile(js_abs)


def list_js_plugins() -> list[dict[str, Any]]:
    pdir = plugins_dir()
    if not pdir.is_dir():
        return []
    out: list[dict[str, Any]] = []
    for js_file in sorted(pdir.glob("*/plugin.js")):
        slug = js_file.parent.name
        loaded = _load_manifest_and_source(slug)
        if not loaded:
            continue
        manifest, _source = loaded
        out.append(
            {
                "slug": slug,
                "name": str(manifest.get("name") or slug),
                "kind": str(manifest.get("kind") or "interface"),
                "facets": list(manifest.get("facets") or []),
                "capabilities": list(manifest.get("capabilities") or []),
                "engine": str(manifest.get("engine") or f"js:{slug}"),
            }
        )
    return out


def _build_args(hook: str, context: dict[str, Any]) -> list[Any]:
    if hook == "onAction":
        return [str(context.get("actionId") or context.get("action") or ""), context.get("params") or {}, context]
    if hook == "onSearch":
        return [str(context.get("query") or ""), context]
    if hook == "onVirtualAppPage":
        return [str(context.get("route") or ""), context.get("params") or {}, context]
    if hook == "onMediaBrowse":
        return [str(context.get("libraryId") or ""), int(context.get("page") or 0), context]
    if hook == "onMediaResolveStream":
        return [str(context.get("itemId") or ""), context]
    if hook == "onAudioSearch":
        return [str(context.get("query") or ""), context]
    if hook == "onAudioResolveStream":
        return [str(context.get("trackId") or ""), context]
    if hook == "onSmartHomeEntities":
        return [str(context.get("domainFilter") or ""), context]
    if hook == "onSmartHomeCall":
        return [
            str(context.get("domain") or ""),
            str(context.get("service") or ""),
            str(context.get("entityId") or ""),
            context.get("data") or {},
            context,
        ]
    if hook == "onAssistantJob":
        job = context.get("job") if isinstance(context.get("job"), dict) else context
        return [job, context]
    if hook == "onReflexFeedback":
        feedback = context.get("feedback") if isinstance(context.get("feedback"), dict) else context
        return [feedback, context]
    if hook == "onNotificationSourceAct":
        action = context.get("action") if isinstance(context.get("action"), dict) else context
        return [action, context]
    if hook == "onNotificationSourceDismiss":
        item = context.get("item") if isinstance(context.get("item"), dict) else context
        return [item, context]
    return [context]


def _run_quickjs(slug: str, source: str, candidates: tuple[str, ...], args: list[Any], timeout_s: float) -> dict[str, Any]:
    ctx = quickjs.Context()
    ctx.set_time_limit(timeout_s)
    ctx.set_memory_limit(16 * 1024 * 1024)
    ctx.eval(
        "var console = { debug: function(){}, log: function(){}, warn: function(){}, error: function(){} };"
        "var _store = {};"
        "var storage = { get: function(k){ return _store.hasOwnProperty(k) ? _store[k] : null; },"
        " set: function(k, v){ _store[k] = v; return true; },"
        " remove: function(k){ delete _store[k]; return true; } };"
    )
    ctx.eval(source)
    found = next((name for name in candidates if ctx.eval(f"typeof {name} === 'function'")), None)
    if not found:
        return {"ok": False, "error": "hook_not_found", "slug": slug}
    raw = ctx.eval(f"JSON.stringify({found}.apply(null, {json.dumps(args)}))")
    return {"ok": True, "hook": found, "result": json.loads(raw) if raw else None}


async def _run_node(slug: str, source: str, hook: str, candidates: tuple[str, ...], args: list[Any], timeout_s: float) -> dict[str, Any]:
    node_bin = shutil.which("node")
    if not node_bin:
        return {"ok": False, "error": "js_runtime_unavailable"}
    payload = json.dumps(
        {
            "slug": slug,
            "source": source,
            "hook": hook,
            "candidates": list(candidates),
            "args": args,
            "timeout_ms": int(timeout_s * 1000),
        }
    ).encode("utf-8")
    proc = await asyncio.create_subprocess_exec(
        node_bin,
        "-e",
        _NODE_RUNNER,
        stdin=asyncio.subprocess.PIPE,
        stdout=asyncio.subprocess.PIPE,
        stderr=asyncio.subprocess.PIPE,
    )
    try:
        stdout, _stderr = await asyncio.wait_for(proc.communicate(payload), timeout=timeout_s + 2.0)
    except TimeoutError:
        proc.kill()
        await proc.wait()
        return {"ok": False, "error": "timeout"}
    if proc.returncode != 0:
        return {"ok": False, "error": f"node_exit_{proc.returncode}"}
    try:
        data = json.loads(stdout.decode("utf-8", errors="replace").strip() or "{}")
    except json.JSONDecodeError:
        return {"ok": False, "error": "invalid_json_output"}
    return data if isinstance(data, dict) else {"ok": False, "error": "invalid_result"}


async def execute_js_plugin_hook(
    slug: str,
    hook_name: str,
    context: dict[str, Any] | None = None,
    *,
    options: dict[str, Any] | None = None,
    timeout_s: float = _DEFAULT_TIMEOUT_S,
) -> dict[str, Any]:
    """Execute a sandboxed hook on `plugins/<slug>/plugin.js`."""
    candidates = HOOK_CANDIDATES.get(hook_name)
    if not candidates:
        return {"ok": False, "error": "unsupported_hook", "hook": hook_name}
    loaded = _load_manifest_and_source(slug)
    if not loaded:
        return {"ok": False, "error": "plugin_js_not_found", "slug": slug}
    manifest, source = loaded
    sec_err = validate_js_source(source)
    if sec_err:
        return {"ok": False, "error": "security_violation", "detail": sec_err}
    merged_ctx: dict[str, Any] = dict(context or {})
    merged_ctx.setdefault("slug", str(manifest.get("slug") or slug))
    base_opts = dict(manifest.get("options") or {})
    if options is not None:
        merged_ctx["options"] = {**base_opts, **dict(options)}
    elif "options" not in merged_ctx:
        merged_ctx["options"] = base_opts
    else:
        merged_ctx["options"] = {**base_opts, **dict(merged_ctx["options"] or {})}
    args = _build_args(hook_name, merged_ctx)
    if quickjs is not None:
        try:
            res = await asyncio.to_thread(_run_quickjs, slug, source, candidates, args, timeout_s)
        except Exception as exc:  # noqa: BLE001
            return {"ok": False, "error": str(exc)}
    else:
        res = await _run_node(slug, source, hook_name, candidates, args, timeout_s)
    res.setdefault("slug", str(manifest.get("slug") or slug))
    return res
