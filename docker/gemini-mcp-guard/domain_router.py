"""Domain-scoped Read/Write MCP gateway router with native MCP Tool Annotations."""

from __future__ import annotations

import json
import re
from dataclasses import dataclass
from pathlib import Path
from typing import Any

import yaml

SERVER_INSTRUCTIONS = (
    "MCPHub Smart Gateway gives access to 5 main domains with independent Read and Write permissions. "
    "Step 1: Call `search_tools` to discover exact tool names (and `describe_tool` for input schemas). "
    "Step 2: Invoke the matching domain gateway (`*_read` for read-only lookups, `*_write` for state changes). "
    "Always cite the exact MCPHub tool name used and ask the user before making destructive or irreversible changes."
)

META_ANNOTATIONS: dict[str, dict[str, Any]] = {
    "search_tools": {
        "title": "Search Tools",
        "readOnlyHint": True,
        "destructiveHint": False,
        "idempotentHint": True,
        "openWorldHint": False,
    },
    "describe_tool": {
        "title": "Describe Tool",
        "readOnlyHint": True,
        "destructiveHint": False,
        "idempotentHint": True,
        "openWorldHint": False,
    },
}


@dataclass(frozen=True)
class DomainConfig:
    domain_id: str
    title: str
    description: str
    prefix_regex: re.Pattern[str]
    read_enabled: bool
    write_enabled: bool


@dataclass(frozen=True)
class GatewayPolicy:
    write_verb_regex: re.Pattern[str]
    domains: dict[str, DomainConfig]
    gateway_map: dict[
        str, tuple[DomainConfig, str]
    ]  # tool_name -> (domain, "read"|"write")


def load_gateway_policy(path: Path) -> GatewayPolicy:
    data = yaml.safe_load(path.read_text(encoding="utf-8")) or {}
    verb_raw = str(data.get("write_verb_pattern", ""))
    write_verb_regex = (
        re.compile(verb_raw, re.IGNORECASE) if verb_raw else re.compile(r"$^")
    )
    domains: dict[str, DomainConfig] = {}
    gateway_map: dict[str, tuple[DomainConfig, str]] = {}
    for domain_id, entry in (data.get("domains") or {}).items():
        if not isinstance(entry, dict):
            continue
        prefixes = [str(p) for p in entry.get("prefixes", []) if str(p).strip()]
        combined = "^(?:" + "|".join(prefixes) + ")" if prefixes else r"$^"
        cfg = DomainConfig(
            domain_id=str(domain_id),
            title=str(entry.get("title", domain_id)),
            description=str(entry.get("description", "")),
            prefix_regex=re.compile(combined, re.IGNORECASE),
            read_enabled=bool(entry.get("read_enabled", True)),
            write_enabled=bool(entry.get("write_enabled", True)),
        )
        domains[cfg.domain_id] = cfg
        if cfg.read_enabled:
            gateway_map[f"{cfg.domain_id}_read"] = (cfg, "read")
        if cfg.write_enabled:
            gateway_map[f"{cfg.domain_id}_write"] = (cfg, "write")
    return GatewayPolicy(
        write_verb_regex=write_verb_regex, domains=domains, gateway_map=gateway_map
    )


def _domain_tool_schema(mode: str, cfg: DomainConfig) -> dict[str, Any]:
    is_read = mode == "read"
    suffix = "Read" if is_read else "Write"
    constraint = (
        "Read-only queries only." if is_read else "Allows state-changing actions."
    )
    return {
        "name": f"{cfg.domain_id}_{mode}",
        "title": f"{cfg.title} ({suffix})",
        "description": f"{cfg.description} {constraint} Use search_tools first to get exact toolName.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "toolName": {
                    "type": "string",
                    "description": "Exact tool name returned by search_tools belonging to this domain.",
                },
                "arguments": {
                    "type": "object",
                    "additionalProperties": True,
                    "description": "Arguments matching the tool's inputSchema.",
                },
            },
            "required": ["toolName"],
        },
        "annotations": {
            "title": f"{cfg.title} ({suffix})",
            "readOnlyHint": is_read,
            "destructiveHint": not is_read,
            "idempotentHint": is_read,
            "openWorldHint": True,
        },
    }


def build_exposed_tools(
    upstream_tools: list[dict[str, Any]], policy: GatewayPolicy
) -> list[dict[str, Any]]:
    """Keep search_tools & describe_tool (annotated read-only) and replace call_tool with domain gateways."""
    exposed: list[dict[str, Any]] = []
    for tool in upstream_tools:
        name = str(tool.get("name", ""))
        if name in META_ANNOTATIONS:
            enriched = dict(tool)
            enriched["title"] = META_ANNOTATIONS[name]["title"]
            enriched["annotations"] = META_ANNOTATIONS[name]
            exposed.append(enriched)
    for cfg in policy.domains.values():
        if cfg.read_enabled:
            exposed.append(_domain_tool_schema("read", cfg))
    for cfg in policy.domains.values():
        if cfg.write_enabled:
            exposed.append(_domain_tool_schema("write", cfg))
    return exposed


def _find_matching_domain(target: str, policy: GatewayPolicy) -> DomainConfig | None:
    """Return the first domain whose prefix regex matches target."""
    for cfg in policy.domains.values():
        if cfg.prefix_regex.search(target):
            return cfg
    return None


def rewrite_call_tool(
    rpc_item: dict[str, Any],
    policy: GatewayPolicy,
    denylist_patterns: list[re.Pattern[str]],
) -> tuple[dict[str, Any] | None, str, tuple[Any, str] | None]:
    """Validate & rewrite a domain gateway tools/call into upstream MCPHub call_tool.

    Returns (rewritten_item, audit_tool_name, error_tuple_or_none).
    """
    params = rpc_item.get("params") or {}
    if not isinstance(params, dict):
        return rpc_item, "", None
    name = str(params.get("name", "")).strip()
    args = params.get("arguments") or {}
    if name in META_ANNOTATIONS:
        return rpc_item, name, None
    if name == "call_tool":
        return (
            None,
            name,
            (
                rpc_item.get("id"),
                "Direct 'call_tool' is disabled; use a domain gateway (*_read / *_write).",
            ),
        )

    mapping = policy.gateway_map.get(name)
    if mapping is None:
        return (
            None,
            name,
            (
                rpc_item.get("id"),
                f"Tool '{name}' is not allowed on the public MCP gateway.",
            ),
        )

    domain_cfg, mode = mapping
    if not isinstance(args, dict):
        return None, name, (rpc_item.get("id"), f"Invalid arguments for '{name}'.")
    target = str(args.get("toolName") or args.get("tool_name") or "").strip()
    if not target:
        return (
            None,
            name,
            (rpc_item.get("id"), f"Missing 'toolName' argument for '{name}'."),
        )
    if any(p.search(target) for p in denylist_patterns):
        return (
            None,
            target,
            (
                rpc_item.get("id"),
                f"Tool '{target}' is blocked by the public MCP gateway policy.",
            ),
        )
    if not domain_cfg.prefix_regex.search(target):
        suggested = _find_matching_domain(target, policy)
        if suggested is not None:
            is_mutating = bool(policy.write_verb_regex.search(target))
            rec_mode = "write" if is_mutating else "read"
            return (
                None,
                target,
                (
                    rpc_item.get("id"),
                    f"Tool '{target}' belongs to '{suggested.title}' — call '{suggested.domain_id}_{rec_mode}' instead.",
                ),
            )
        return (
            None,
            target,
            (
                rpc_item.get("id"),
                f"Tool '{target}' is not mapped to any public gateway domain (requested '{domain_cfg.title}').",
            ),
        )
    if mode == "read" and policy.write_verb_regex.search(target):
        return (
            None,
            target,
            (
                rpc_item.get("id"),
                f"Tool '{target}' requires '{domain_cfg.domain_id}_write' (read-only gateway).",
            ),
        )

    rewritten = dict(rpc_item)
    rewritten["params"] = {
        "name": "call_tool",
        "arguments": {"toolName": target, "arguments": args.get("arguments") or {}},
    }
    return rewritten, f"{name}:{target}", None


def _transform_json_or_sse(raw_bytes: bytes, transform_fn: Any) -> bytes:
    """Apply transform_fn to either raw JSON or SSE `data: {...}` framed responses."""
    text = raw_bytes.decode("utf-8", errors="replace")
    stripped = text.lstrip()
    if stripped.startswith(("{", "[")):
        try:
            obj = json.loads(text)
            updated, changed = transform_fn(obj)
            return json.dumps(updated).encode("utf-8") if changed else raw_bytes
        except json.JSONDecodeError:
            return raw_bytes

    out_lines: list[str] = []
    any_changed = False
    for line in text.splitlines(keepends=True):
        if line.startswith("data: "):
            payload_str = line[6:].strip()
            newline = (
                "\r\n"
                if line.endswith("\r\n")
                else ("\n" if line.endswith("\n") else "")
            )
            try:
                obj = json.loads(payload_str)
            except json.JSONDecodeError:
                obj = None
            if obj is not None:
                updated, changed = transform_fn(obj)
                if changed:
                    any_changed = True
                    out_lines.append(f"data: {json.dumps(updated)}{newline}")
                    continue
        out_lines.append(line)
    return "".join(out_lines).encode("utf-8") if any_changed else raw_bytes


def rewrite_tools_list_response(raw_bytes: bytes, policy: GatewayPolicy) -> bytes:
    def _fn(obj: Any) -> tuple[Any, bool]:
        if isinstance(obj, list):
            changed = False
            for item in obj:
                _, c = _rewrite_single_tools_list(item, policy)
                changed = changed or c
            return obj, changed
        return _rewrite_single_tools_list(obj, policy)

    return _transform_json_or_sse(raw_bytes, _fn)


def _rewrite_single_tools_list(obj: Any, policy: GatewayPolicy) -> tuple[Any, bool]:
    if not isinstance(obj, dict):
        return obj, False
    result = obj.get("result")
    if isinstance(result, dict) and isinstance(result.get("tools"), list):
        result["tools"] = build_exposed_tools(result["tools"], policy)
        return obj, True
    return obj, False


def rewrite_initialize_response(raw_bytes: bytes) -> bytes:
    def _fn(obj: Any) -> tuple[Any, bool]:
        if not isinstance(obj, dict):
            return obj, False
        result = obj.get("result")
        if isinstance(result, dict) and isinstance(result.get("serverInfo"), dict):
            result["serverInfo"]["title"] = "MCPHub Smart Gateway"
            result["instructions"] = SERVER_INSTRUCTIONS
            return obj, True
        return obj, False

    return _transform_json_or_sse(raw_bytes, _fn)
