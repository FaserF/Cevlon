# SPDX-License-Identifier: GPL-3.0-only
"""Isolated JS (node:vm), restricted Python AST, and gated PowerShell relay sandboxes."""

from __future__ import annotations

import ast
import asyncio
import json
import logging
import os
import shutil
import sys
from typing import Any

log = logging.getLogger("hub.workflows.sandboxes")

ALLOWED_PY_MODULES: frozenset[str] = frozenset({"json", "math", "re", "datetime", "statistics", "urllib.parse"})
BLOCKED_PY_CALLS: frozenset[str] = frozenset(
    {
        "open",
        "exec",
        "eval",
        "compile",
        "__import__",
        "getattr",
        "setattr",
        "delattr",
        "globals",
        "locals",
        "vars",
        "type",
        "object",
        "breakpoint",
        "input",
    }
)
MAX_CODE_LEN = 16384

_JS_RUNNER = r"""
const vm = require('node:vm');
let raw = '';
process.stdin.setEncoding('utf8');
process.stdin.on('data', (c) => { raw += c; if (raw.length > 262144) process.exit(2); });
process.stdin.on('end', () => {
  try {
    const req = JSON.parse(raw);
    const sandbox = Object.create(null);
    sandbox.context = req.context || {};
    sandbox.Math = Math;
    sandbox.JSON = JSON;
    sandbox.Date = Date;
    sandbox.result = null;
    const ctx = vm.createContext(sandbox, { codeGeneration: { strings: false, wasm: false } });
    const wrapped = `(function(context) { ${req.code}\n })(context)`;
    const out = vm.runInContext(wrapped, ctx, { timeout: Math.max(100, Math.min(5000, Number(req.timeout_ms || 4000))) });
    process.stdout.write(JSON.stringify({ ok: true, result: out === undefined ? sandbox.result : out }));
  } catch (err) {
    process.stdout.write(JSON.stringify({ ok: false, error: String(err && err.message || err) }));
  }
});
"""

_PY_RUNNER = r"""
import json, sys
try:
    import resource
    resource.setrlimit(resource.RLIMIT_CPU, (4, 4))
    resource.setrlimit(resource.RLIMIT_AS, (256 * 1024 * 1024, 256 * 1024 * 1024))
except (OSError, ValueError) as exc:
    sys.stderr.write(f"sandbox setrlimit skipped: {exc}\n")

req = json.loads(sys.stdin.read(262144))
allowed_mods = set(req["allowed_modules"])
real_import = __import__
def safe_import(name, globals=None, locals=None, fromlist=(), level=0):
    if name not in allowed_mods and name.split(".")[0] not in {"urllib"}:
        raise ImportError(f"Module '{name}' is blocked in workflow sandbox")
    if name.startswith("urllib") and name != "urllib.parse":
        raise ImportError(f"Module '{name}' is blocked in workflow sandbox")
    return real_import(name, globals, locals, fromlist, level)

safe_builtins = {
    "abs": abs, "all": all, "any": any, "bool": bool, "dict": dict,
    "enumerate": enumerate, "float": float, "int": int, "len": len,
    "list": list, "max": max, "min": min, "range": range, "round": round,
    "set": set, "sorted": sorted, "str": str, "sum": sum, "tuple": tuple,
    "zip": zip, "True": True, "False": False, "None": None,
    "__import__": safe_import,
}
ns = {"__builtins__": safe_builtins, "context": req.get("context") or {}, "result": None}
try:
    exec(compile(req["code"], "<workflow-sandbox>", "exec"), ns, ns)
    out = ns.get("result")
    print(json.dumps({"ok": True, "result": out}, default=str))
except Exception as exc:
    print(json.dumps({"ok": False, "error": str(exc)}))
"""


def validate_python_ast(code: str) -> tuple[bool, str]:
    """Validate workflow Python snippet against strict import, dunder, and call allowlists."""
    if len(code) > MAX_CODE_LEN:
        return False, f"code exceeds maximum length ({MAX_CODE_LEN})"
    try:
        tree = ast.parse(code, mode="exec")
    except SyntaxError as exc:
        return False, f"syntax error: {exc.msg}"

    for node in ast.walk(tree):
        if isinstance(node, ast.Import):
            for alias in node.names:
                if alias.name not in ALLOWED_PY_MODULES:
                    return False, f"import '{alias.name}' is not allowed"
                if alias.asname and alias.asname.startswith("__"):
                    return False, f"dunder alias '{alias.asname}' is blocked"
        elif isinstance(node, ast.ImportFrom):
            mod = node.module or ""
            if mod not in ALLOWED_PY_MODULES:
                return False, f"import from '{mod}' is not allowed"
            for alias in node.names:
                if alias.name.startswith("__") or (alias.asname and alias.asname.startswith("__")):
                    return False, f"dunder import '{alias.name}' is blocked"
        elif isinstance(node, ast.Attribute) and node.attr.startswith("__"):
            return False, f"dunder attribute '{node.attr}' is blocked"
        elif isinstance(node, ast.Name) and node.id.startswith("__"):
            return False, f"dunder name '{node.id}' is blocked"
        elif isinstance(node, ast.Call) and isinstance(node.func, ast.Name) and node.func.id in BLOCKED_PY_CALLS:
            return False, f"call to '{node.func.id}()' is blocked"
    return True, ""


async def _run_subprocess_json(cmd: list[str], payload: dict[str, Any], timeout_s: float) -> dict[str, Any]:
    # Strip parent environment secrets so sandboxed subprocesses cannot read tokens or credentials.
    safe_env = {"PATH": os.environ.get("PATH", ""), "LANG": "C.UTF-8", "LC_ALL": "C.UTF-8"}
    proc = await asyncio.create_subprocess_exec(
        *cmd,
        stdin=asyncio.subprocess.PIPE,
        stdout=asyncio.subprocess.PIPE,
        stderr=asyncio.subprocess.PIPE,
        env=safe_env,
    )
    raw = json.dumps(payload, default=str).encode("utf-8")
    try:
        stdout, stderr = await asyncio.wait_for(proc.communicate(raw), timeout=max(0.5, min(10.0, timeout_s)))
    except TimeoutError:
        proc.kill()
        await proc.wait()
        return {"ok": False, "error": f"sandbox timed out after {timeout_s}s"}
    text = stdout.decode("utf-8", errors="replace").strip()
    if not text:
        err = stderr.decode("utf-8", errors="replace").strip()[:300]
        return {"ok": False, "error": err or f"sandbox exited with status {proc.returncode}"}
    try:
        return dict(json.loads(text.splitlines()[-1]))
    except ValueError:
        return {"ok": False, "error": f"invalid sandbox output: {text[:200]}"}


async def run_js_sandbox(code: str, ctx: dict[str, Any], *, timeout_s: float = 5.0) -> dict[str, Any]:
    """Execute workflow JS snippet inside an isolated Node.js node:vm subprocess."""
    if len(code) > MAX_CODE_LEN:
        return {"ok": False, "error": f"code exceeds maximum length ({MAX_CODE_LEN})"}
    node_bin = shutil.which("node")
    if not node_bin:
        return {"ok": False, "error": "node binary unavailable for JS sandbox", "status_code": 503}
    bounded_s = max(0.5, min(5.0, float(timeout_s)))
    return await _run_subprocess_json(
        [node_bin, "--disallow-code-generation-from-strings", "-e", _JS_RUNNER],
        {"code": code, "context": ctx, "timeout_ms": int(bounded_s * 1000)},
        bounded_s + 1.0,
    )


async def run_python_ast_sandbox(code: str, ctx: dict[str, Any], *, timeout_s: float = 5.0) -> dict[str, Any]:
    """Validate AST then execute workflow Python snippet in an isolated python3 -I subprocess."""
    ok, err = validate_python_ast(code)
    if not ok:
        return {"ok": False, "error": err, "blocked": True}
    bounded_s = max(0.5, min(5.0, float(timeout_s)))
    return await _run_subprocess_json(
        [sys.executable, "-I", "-c", _PY_RUNNER],
        {"code": code, "context": ctx, "allowed_modules": sorted(ALLOWED_PY_MODULES)},
        bounded_s,
    )


async def run_powershell_relay(
    script: str,
    ctx: dict[str, Any],
    *,
    agent_id: str | None = None,
    timeout_s: float = 25.0,
) -> dict[str, Any]:
    """Dispatch PowerShell script to a paired SwitchCraft Windows agent when explicitly enabled."""
    if os.getenv("SWITCHCRAFT_ALLOW_PS_RELAY", "").strip().lower() not in ("1", "true", "yes"):
        return {
            "ok": False,
            "error": "PowerShell relay disabled (set SWITCHCRAFT_ALLOW_PS_RELAY=true)",
            "status_code": 503,
        }
    if len(script) > MAX_CODE_LEN:
        return {"ok": False, "error": f"script exceeds maximum length ({MAX_CODE_LEN})"}
    try:
        from server.switchcraft.routes import get_shared_windows_agents

        agents = get_shared_windows_agents()
    except ImportError:
        return {"ok": False, "error": "SwitchCraft Windows relay unavailable", "status_code": 503}

    online = [a for a in agents.list_online() if "powershell_exec" in a.capabilities]
    if agent_id:
        online = [a for a in online if a.agent_id == agent_id]
    if not online:
        return {
            "ok": False,
            "error": "no online Windows agent with 'powershell_exec' capability",
            "status_code": 503,
        }
    target = online[0]
    try:
        code, env = await agents.dispatch(
            "powershell_exec",
            {"script": script, "context": ctx},
            preferred_agent_id=target.agent_id,
            timeout_s=max(1.0, min(25.0, float(timeout_s))),
        )
        if isinstance(env, dict):
            return {"status_code": code, **env}
        return {"ok": code < 400, "status_code": code, "result": env}
    except Exception as exc:
        return {"ok": False, "error": f"powershell relay error: {exc}", "status_code": 502}
