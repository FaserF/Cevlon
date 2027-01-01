# SPDX-License-Identifier: GPL-3.0-only
"""YAML Workflow Store: built-in templates, safe YAML import/export, and remote catalog fetch."""

from __future__ import annotations

import json
import logging
import time
import uuid
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

import httpx
import yaml
from aiohttp import web

from server.hermes_hub.auth import request_user
from server.hermes_hub.live_sync import publish_sync_event
from server.security_utils import validate_outbound_url

log = logging.getLogger("hub.workflows.store")
workflow_store_routes = web.RouteTableDef()

WORKFLOWS_DIR = Path(__file__).resolve().parents[2] / "workflows"
ALLOWED_STORE_HOSTS = frozenset({"raw.githubusercontent.com", "github.com"})


def load_builtin_catalog() -> list[dict[str, Any]]:
    idx = WORKFLOWS_DIR / "workflows.json"
    if not idx.is_file():
        return []
    try:
        data = json.loads(idx.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        log.warning("Failed reading workflows.json: %s", exc)
        return []
    items = data.get("workflows") if isinstance(data, dict) else []
    return [i for i in items if isinstance(i, dict) and i.get("id")]


def load_builtin_yaml(template_id: str) -> str | None:
    for entry in load_builtin_catalog():
        if entry.get("id") == template_id:
            rel = str(entry.get("file") or "").strip().lstrip("/")
            if not rel or ".." in rel:
                return None
            fpath = (WORKFLOWS_DIR / rel).resolve()
            if not fpath.is_relative_to(WORKFLOWS_DIR.resolve()) or not fpath.is_file():
                return None
            return fpath.read_text(encoding="utf-8")
    return None


def yaml_to_flow(yaml_text: str, user_id: str) -> dict[str, Any]:
    """Parse a YAML workflow document into a Cevlon flow object."""
    doc = yaml.safe_load(yaml_text)
    if not isinstance(doc, dict):
        raise ValueError("Workflow YAML must be a mapping")
    fid = str(doc.get("flow_id") or doc.get("id") or f"flow_{uuid.uuid4().hex[:10]}")
    steps = doc.get("steps")
    nodes = doc.get("nodes")
    if isinstance(steps, list) and not nodes:
        nodes = [
            {
                "id": str(s.get("id") or f"n_{i + 1}"),
                "kind": str(s.get("kind") or "action"),
                "action": str(s.get("action") or s.get("service") or ""),
                "label": str(s.get("label") or s.get("action") or s.get("id") or f"step_{i + 1}"),
                "params": dict(s.get("params") or s.get("data") or {}),
                "code": str(s.get("code") or ""),
                "position": {"x": 120 + i * 220, "y": 140},
            }
            for i, s in enumerate(steps)
            if isinstance(s, dict)
        ]
    edges = doc.get("edges") if isinstance(doc.get("edges"), list) else []
    if not edges and isinstance(nodes, list) and len(nodes) > 1:
        edges = [{"from": nodes[i]["id"], "to": nodes[i + 1]["id"], "branch": "default"} for i in range(len(nodes) - 1)]
    return {
        "flow_id": fid,
        "user_id": str(user_id),
        "name": str(doc.get("name") or fid)[:120],
        "description": str(doc.get("description") or "")[:400],
        "scope": str(doc.get("scope") or "hybrid"),
        "enabled": bool(doc.get("enabled", True)),
        "trigger": dict(doc.get("trigger") or {"type": "manual"}),
        "steps": steps if isinstance(steps, list) else [],
        "nodes": nodes if isinstance(nodes, list) else [],
        "edges": edges,
        "target_platforms": list(doc.get("target_platforms") or ["web", "android", "windows"]),
        "updated_at": time.time(),
    }


def flow_to_yaml(flow: dict[str, Any]) -> str:
    """Serialize a Cevlon flow object cleanly as YAML."""
    doc = {
        "id": flow.get("flow_id"),
        "name": flow.get("name"),
        "description": flow.get("description", ""),
        "scope": flow.get("scope", "hybrid"),
        "enabled": bool(flow.get("enabled", True)),
        "trigger": flow.get("trigger") or {"type": "manual"},
        "steps": flow.get("steps") or [],
        "nodes": flow.get("nodes") or [],
        "edges": flow.get("edges") or [],
    }
    return yaml.safe_dump(doc, sort_keys=False, allow_unicode=True)


async def _fetch_remote_yaml(url: str) -> str:
    parsed = urlparse(url)
    if parsed.scheme != "https" or (parsed.hostname or "").lower() not in ALLOWED_STORE_HOSTS:
        raise ValueError("Only https://raw.githubusercontent.com or https://github.com URLs are allowed")
    safe_url = validate_outbound_url(
        url,
        allowed_hosts=ALLOWED_STORE_HOSTS,
        allow_private=False,
        allowed_schemes=("https",),
    )
    async with httpx.AsyncClient(timeout=10.0, follow_redirects=False) as client:
        resp = await client.get(safe_url)
        resp.raise_for_status()
        if len(resp.text) > 131072:
            raise ValueError("Remote workflow YAML exceeds 128 KB limit")
        return resp.text


@workflow_store_routes.get("/api/v1/automations/store")
async def api_list_workflow_store(request: web.Request) -> web.Response:
    if not request_user(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    return web.json_response({"ok": True, "workflows": load_builtin_catalog()})


@workflow_store_routes.post("/api/v1/automations/store/install")
async def api_install_workflow_store(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
        if not isinstance(body, dict):
            return web.json_response({"error": "invalid json"}, status=400)
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    tid = str(body.get("id") or "").strip()
    remote_url = str(body.get("url") or "").strip()
    if tid:
        yaml_text = load_builtin_yaml(tid)
        if yaml_text is None:
            return web.json_response({"error": f"template '{tid}' not found"}, status=404)
    elif remote_url:
        try:
            yaml_text = await _fetch_remote_yaml(remote_url)
        except (ValueError, httpx.HTTPError) as exc:
            return web.json_response({"error": str(exc)}, status=400)
    else:
        return web.json_response({"error": "id or url required"}, status=400)

    try:
        flow = yaml_to_flow(yaml_text, uid)
    except (yaml.YAMLError, ValueError) as exc:
        return web.json_response({"error": f"invalid workflow yaml: {exc}"}, status=400)
    from server.hermes_hub.automation_engine import _load_flows, _save_flows

    stored = _load_flows()
    existing = stored.get(flow["flow_id"])
    if existing and str(existing.get("user_id")) != str(uid):
        return web.json_response({"error": "forbidden: flow owned by another user"}, status=403)
    stored[flow["flow_id"]] = flow
    _save_flows(stored)
    await publish_sync_event(uid, "automation.flow_updated", flow)
    return web.json_response({"ok": True, "flow": flow})


@workflow_store_routes.post("/api/v1/automations/yaml/import")
async def api_import_workflow_yaml(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
        if not isinstance(body, dict):
            return web.json_response({"error": "invalid json"}, status=400)
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    yaml_text = str(body.get("yaml") or "").strip()
    if not yaml_text:
        return web.json_response({"error": "yaml required"}, status=400)
    try:
        flow = yaml_to_flow(yaml_text, uid)
    except (yaml.YAMLError, ValueError) as exc:
        return web.json_response({"error": f"invalid workflow yaml: {exc}"}, status=400)
    from server.hermes_hub.automation_engine import _load_flows, _save_flows

    stored = _load_flows()
    existing = stored.get(flow["flow_id"])
    if existing and str(existing.get("user_id")) != str(uid):
        return web.json_response({"error": "forbidden: flow owned by another user"}, status=403)
    stored[flow["flow_id"]] = flow
    _save_flows(stored)
    await publish_sync_event(uid, "automation.flow_updated", flow)
    return web.json_response({"ok": True, "flow": flow})


@workflow_store_routes.get("/api/v1/automations/flows/{fid}/yaml")
async def api_export_workflow_yaml(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid:
        return web.json_response({"error": "unauthorized"}, status=401)
    from server.hermes_hub.automation_engine import _load_flows

    flow = _load_flows().get(request.match_info["fid"])
    if not flow or str(flow.get("user_id")) != str(uid):
        return web.json_response({"error": "flow not found"}, status=404)
    return web.json_response({"ok": True, "yaml": flow_to_yaml(flow)})
