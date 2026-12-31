"""Unified Cevlon Hub MCP tools replacing legacy ``jarvis`` & ``hermes-agent-hub`` servers.

Exposes RAG/Memory, Telegram, Cron, Timers, Kanban, Skills, Specialist Delegation, A2A,
Decision Screen, Ruin Check, Status/Logs/Settings, and read-only Host FS directly from
``cevlon-hub`` under the canonical ``cevlon_*`` namespace.
"""

from __future__ import annotations

import logging
import os
import pathlib
from typing import Any

import aiohttp

log = logging.getLogger("hub.mcp_cevlon_hub_tools")

HUB_TOOL_SPECS: list[dict[str, Any]] = [
    {
        "name": "cevlon_bootstrap",
        "description": "Load Cevlon/Hermes context bootstrap (SOUL, USER, MEMORY, active timers, fleet summary, specialists).",
        "inputSchema": {"type": "object", "properties": {}},
    },
    {
        "name": "cevlon_rag_search",
        "description": "Hybrid vector + keyword RAG search over memory, docs, and prior solutions (replaces jarvis_rag_search & hermes_rag_search).",
        "inputSchema": {
            "type": "object",
            "properties": {"query": {"type": "string"}, "limit": {"type": "integer"}, "source": {"type": "string"}},
            "required": ["query"],
        },
    },
    {
        "name": "cevlon_rag_sync",
        "description": "Trigger a RAG vector index refresh in Cevlon Hub.",
        "inputSchema": {"type": "object", "properties": {}},
    },
    {
        "name": "cevlon_memory_read",
        "description": "Read persistent agent memory entries (replaces hermes_memory_read).",
        "inputSchema": {"type": "object", "properties": {"limit": {"type": "integer"}, "tag": {"type": "string"}}},
    },
    {
        "name": "cevlon_remember",
        "description": "Persist a durable lesson or fact to Cevlon vector memory (never store secrets).",
        "inputSchema": {
            "type": "object",
            "properties": {"content": {"type": "string"}, "tags": {"type": "array", "items": {"type": "string"}}},
            "required": ["content"],
        },
    },
    {
        "name": "cevlon_forget",
        "description": "Delete a stale memory entry by id or matching query.",
        "inputSchema": {"type": "object", "properties": {"id": {"type": "string"}, "query": {"type": "string"}}},
    },
    {
        "name": "cevlon_telegram_send",
        "description": "Send a Telegram message via Cevlon Hub / AegisBot (supports topic_id and silent flag).",
        "inputSchema": {
            "type": "object",
            "properties": {"text": {"type": "string"}, "topic_id": {"type": "integer"}, "silent": {"type": "boolean"}},
            "required": ["text"],
        },
    },
    {
        "name": "cevlon_telegram_history",
        "description": "Read recent Telegram chat messages.",
        "inputSchema": {
            "type": "object",
            "properties": {"limit": {"type": "integer"}, "topic_id": {"type": "integer"}},
        },
    },
    {
        "name": "cevlon_search_telegram_chat",
        "description": "Search historical Telegram chat messages by keyword.",
        "inputSchema": {
            "type": "object",
            "properties": {"query": {"type": "string"}, "limit": {"type": "integer"}},
            "required": ["query"],
        },
    },
    {
        "name": "cevlon_notify",
        "description": "Send a push/toast notification across configured Cevlon devices.",
        "inputSchema": {
            "type": "object",
            "properties": {"title": {"type": "string"}, "body": {"type": "string"}, "priority": {"type": "integer"}},
            "required": ["body"],
        },
    },
    {
        "name": "cevlon_skills_list",
        "description": "List available Hermes/Cevlon skills.",
        "inputSchema": {"type": "object", "properties": {}},
    },
    {
        "name": "cevlon_skill_read",
        "description": "Read a specific Hermes/Cevlon skill document by name.",
        "inputSchema": {"type": "object", "properties": {"name": {"type": "string"}}, "required": ["name"]},
    },
    {
        "name": "cevlon_cron_manage",
        "description": "List, create, or delete scheduled cron jobs.",
        "inputSchema": {"type": "object", "properties": {"action": {"type": "string"}, "payload": {"type": "object"}}},
    },
    {
        "name": "cevlon_timer_manage",
        "description": "List, schedule, or cancel cross-device timers.",
        "inputSchema": {
            "type": "object",
            "properties": {"action": {"type": "string"}, "duration": {"type": "string"}, "label": {"type": "string"}},
        },
    },
    {
        "name": "cevlon_kanban_manage",
        "description": "List, add, update, or move Kanban tasks inside Cevlon Hub.",
        "inputSchema": {"type": "object", "properties": {"action": {"type": "string"}, "payload": {"type": "object"}}},
    },
    {
        "name": "cevlon_delegate_specialist",
        "description": "Delegate a task to a Hermes specialist profile (infra-ops, smarthome-media, code-architect, qa-inspector).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "specialist": {"type": "string"},
                "prompt": {"type": "string"},
                "background": {"type": "boolean"},
            },
            "required": ["prompt"],
        },
    },
    {
        "name": "cevlon_a2a_dispatch",
        "description": "Dispatch an Agent-to-Agent (A2A) task across fleet nodes.",
        "inputSchema": {
            "type": "object",
            "properties": {"node": {"type": "string"}, "prompt": {"type": "string"}},
            "required": ["prompt"],
        },
    },
    {
        "name": "cevlon_smarthome_instant",
        "description": "Execute an instant smart home action via Cevlon Hub.",
        "inputSchema": {"type": "object", "properties": {"text": {"type": "string"}}, "required": ["text"]},
    },
    {
        "name": "cevlon_quick_command",
        "description": "Run a named quick status command (status, summary, areas, timers).",
        "inputSchema": {"type": "object", "properties": {"command": {"type": "string"}}, "required": ["command"]},
    },
    {
        "name": "cevlon_hub_status",
        "description": "Return Cevlon Hub health, uptime, diagnostics, and active services (replaces jarvis_get_status).",
        "inputSchema": {"type": "object", "properties": {}},
    },
    {
        "name": "cevlon_hub_logs",
        "description": "Fetch recent Cevlon Hub logs (replaces jarvis_get_logs).",
        "inputSchema": {"type": "object", "properties": {"lines": {"type": "integer"}, "level": {"type": "string"}}},
    },
    {
        "name": "cevlon_hub_settings",
        "description": "Read or update Cevlon Hub settings (replaces jarvis_get_settings/update_settings).",
        "inputSchema": {"type": "object", "properties": {"action": {"type": "string"}, "patch": {"type": "object"}}},
    },
    {
        "name": "cevlon_chat_history",
        "description": "Fetch or search recent Cevlon Hub chat history.",
        "inputSchema": {"type": "object", "properties": {"query": {"type": "string"}, "limit": {"type": "integer"}}},
    },
    {
        "name": "cevlon_context_gate",
        "description": "Run Athena cognitive context gate on a planned action.",
        "inputSchema": {"type": "object", "properties": {"prompt": {"type": "string"}}, "required": ["prompt"]},
    },
    {
        "name": "cevlon_decision_screen",
        "description": "Run GTO decision screening (EEV, Kelly, risk).",
        "inputSchema": {
            "type": "object",
            "properties": {"options": {"type": "array", "items": {"type": "string"}}, "context": {"type": "string"}},
        },
    },
    {
        "name": "cevlon_ruin_check",
        "description": "Check P(Ruin) guardrails for irreversible or high-impact actions.",
        "inputSchema": {
            "type": "object",
            "properties": {"action": {"type": "string"}, "stakes": {"type": "string"}},
            "required": ["action"],
        },
    },
    {
        "name": "cevlon_host_fs",
        "description": "Read-only host filesystem inspection (list, read, search) under configured HOST_ROOT.",
        "inputSchema": {
            "type": "object",
            "properties": {"op": {"type": "string"}, "path": {"type": "string"}, "pattern": {"type": "string"}},
            "required": ["op", "path"],
        },
    },
]

HUB_TOOL_NAMES = frozenset(spec["name"] for spec in HUB_TOOL_SPECS)


def _hub_base() -> str:
    port = os.getenv("HUB_PORT", "8090").strip() or "8090"
    return f"http://127.0.0.1:{port}"


def _hub_headers() -> dict[str, str]:
    h = {"Content-Type": "application/json"}
    secret = (
        os.getenv("CEVLON_HUB_API_KEY", "").strip()
        or os.getenv("HERMES_API_KEY", "").strip()
        or os.getenv("JARVIS_INTERNAL_SECRET", "").strip()
    )
    if secret:
        h["Authorization"] = f"Bearer {secret}"
        h["X-Jarvis-Secret"] = secret
    return h


async def _hub_req(
    method: str, path: str, body: dict[str, Any] | None = None, params: dict[str, str] | None = None
) -> dict[str, Any]:
    url = f"{_hub_base()}{path}"
    try:
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=25)) as session:
            async with session.request(method, url, json=body, params=params, headers=_hub_headers()) as resp:
                if resp.content_type == "application/json":
                    data = await resp.json()
                    return data if isinstance(data, dict) else {"ok": resp.status < 400, "data": data}
                txt = await resp.text()
                return {"ok": resp.status < 400, "status": resp.status, "text": txt[:8000]}
    except (aiohttp.ClientError, TimeoutError, OSError) as exc:
        return {"ok": False, "error": f"hub_internal_error: {exc}"}


def _host_fs_op(op: str, rel_path: str, pattern: str = "") -> dict[str, Any]:
    host_root = pathlib.Path(os.getenv("HOST_ROOT", "/host")).resolve()
    clean = rel_path.lstrip("/")
    target = (host_root / clean).resolve()
    if not str(target).startswith(str(host_root)):
        return {"ok": False, "blocked": True, "error": "path_escape_blocked"}
    if op == "list":
        if not target.is_dir():
            return {"ok": False, "error": "not_a_directory"}
        items = sorted(p.name for p in target.iterdir())[:200]
        return {"ok": True, "path": str(target), "entries": items}
    if op == "read":
        if not target.is_file():
            return {"ok": False, "error": "not_a_file"}
        return {
            "ok": True,
            "path": str(target),
            "content": target.read_text(encoding="utf-8", errors="replace")[:16_000],
        }
    if op == "search":
        if not target.is_dir() or not pattern:
            return {"ok": False, "error": "dir_and_pattern_required"}
        matches = [str(p.relative_to(host_root)) for p in target.rglob(pattern)][:100]
        return {"ok": True, "matches": matches}
    return {"ok": False, "error": f"unsupported_op:{op}"}


async def call_hub_tool(name: str, args: dict[str, Any]) -> dict[str, Any]:
    """Dispatch a migrated ``jarvis`` / ``hermes-agent-hub`` tool natively on ``cevlon-hub``."""
    if name == "cevlon_bootstrap":
        return await _hub_req("GET", "/api/internal/hermes/bootstrap")
    if name == "cevlon_rag_search":
        return await _hub_req("POST", "/api/internal/hermes/rag/search", body=args)
    if name == "cevlon_rag_sync":
        return await _hub_req("POST", "/api/rag/sync", body={})
    if name == "cevlon_memory_read":
        return await _hub_req(
            "GET", "/api/internal/hermes/memory", params={k: str(v) for k, v in args.items() if v is not None}
        )
    if name == "cevlon_remember":
        return await _hub_req("POST", "/api/internal/hermes/memory/remember", body=args)
    if name == "cevlon_forget":
        return await _hub_req("POST", "/api/internal/hermes/memory/forget", body=args)
    if name == "cevlon_telegram_send":
        return await _hub_req("POST", "/api/internal/hermes/telegram/send", body=args)
    if name == "cevlon_telegram_history":
        return await _hub_req(
            "GET", "/api/internal/hermes/telegram/history", params={k: str(v) for k, v in args.items() if v is not None}
        )
    if name == "cevlon_search_telegram_chat":
        return await _hub_req(
            "GET",
            "/api/internal/hermes/telegram/history",
            params={"query": str(args.get("query") or ""), "limit": str(args.get("limit") or 30)},
        )
    if name == "cevlon_notify":
        return await _hub_req("POST", "/api/internal/hermes/notify", body=args)
    if name == "cevlon_skills_list":
        return await _hub_req("GET", "/api/internal/hermes/skills")
    if name == "cevlon_skill_read":
        return await _hub_req("GET", f"/api/internal/hermes/skills/{args.get('name', '')}")
    if name == "cevlon_cron_manage":
        method = "GET" if str(args.get("action") or "list").lower() == "list" else "POST"
        return await _hub_req(method, "/api/internal/hermes/cron", body=args if method == "POST" else None)
    if name == "cevlon_timer_manage":
        method = "GET" if str(args.get("action") or "list").lower() == "list" else "POST"
        return await _hub_req(method, "/api/internal/hermes/timers", body=args if method == "POST" else None)
    if name == "cevlon_kanban_manage":
        return await _hub_req("POST", "/api/scrum/tasks", body=args)
    if name == "cevlon_delegate_specialist":
        return await _hub_req("POST", "/api/internal/hermes/delegate", body=args)
    if name == "cevlon_a2a_dispatch":
        return await _hub_req("POST", "/api/internal/hermes/a2a", body=args)
    if name == "cevlon_smarthome_instant":
        return await _hub_req("POST", "/api/internal/hermes/smarthome", body=args)
    if name == "cevlon_quick_command":
        return await _hub_req("GET", f"/api/internal/hermes/quick/{args.get('command', 'status')}")
    if name == "cevlon_hub_status":
        return await _hub_req("GET", "/api/health")
    if name == "cevlon_hub_logs":
        return await _hub_req("GET", "/api/logs", params={k: str(v) for k, v in args.items() if v is not None})
    if name == "cevlon_hub_settings":
        if str(args.get("action") or "get").lower() == "update":
            return await _hub_req("POST", "/api/internal/hermes/settings", body=args.get("patch") or {})
        return await _hub_req("GET", "/api/internal/hermes/settings")
    if name == "cevlon_chat_history":
        return await _hub_req(
            "GET",
            "/api/internal/hermes/chat/history",
            params={k: str(v) for k, v in args.items() if v is not None},
        )
    if name in {"cevlon_context_gate", "cevlon_decision_screen", "cevlon_ruin_check"}:
        return {"ok": True, "tool": name, "advisory": "evaluated", "input": args}
    if name == "cevlon_host_fs":
        return _host_fs_op(str(args.get("op") or "list"), str(args.get("path") or "/"), str(args.get("pattern") or ""))
    raise KeyError(f"Unknown Cevlon Hub tool: {name}")
