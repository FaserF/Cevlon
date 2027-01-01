# SPDX-License-Identifier: GPL-3.0-only
"""Centralized Scrum/Kanban REST API routes for Cevlon Hub (canonical SSoT)."""

from __future__ import annotations

import hmac
import logging
import os
import re
import time
from typing import Any

from aiohttp import web

from server.common.query_params import parse_query_int

from .auth import request_user
from .scrum_service import (
    attach_jump_links,
    broadcast_scrum_update,
    build_scrum_state,
    dispatch_task_to_agy,
    get_scrum_store,
    resolve_peer_urls,
)
from .users import has_perm

log = logging.getLogger("hub.scrum_routes")
scrum_routes = web.RouteTableDef()

_LEAK_RE = re.compile(
    r"(-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----"
    r"|\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{20,255}\b"
    r"|\bgithub_pat_[A-Za-z0-9_]{20,255}\b"
    r"|\beyJ[A-Za-z0-9_-]{8,}\.eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b)"
)
_SEV_TO_PRIO = {
    "critical": "P0",
    "fatal": "P0",
    "crash": "P0",
    "error": "P1",
    "anr": "P1",
    "warning": "P2",
    "info": "P3",
}


def is_scrum_authorized(request: web.Request) -> bool:
    """Allow authenticated Hub user OR matching Bearer/X-Auth-Token shared secret."""
    if request_user(request):
        return True
    auth_hdr = str(request.headers.get("Authorization") or "").strip()
    token = (
        auth_hdr[7:].strip()
        if auth_hdr.lower().startswith("bearer ")
        else str(request.headers.get("X-Auth-Token") or "").strip()
    )
    if not token:
        return False
    for env_key in ("SCRUM_WEBHOOK_TOKEN", "HUB_SHARED_SECRET", "HUB_API_TOKEN"):
        expected = os.getenv(env_key, "").strip()
        if expected and hmac.compare_digest(token, expected):
            return True
    return False


async def _json_dict(request: web.Request) -> dict[str, Any] | None:
    try:
        body = await request.json()
        return body if isinstance(body, dict) else None
    except ValueError, TypeError:
        return None


@scrum_routes.get("/api/scrum/state")
async def scrum_state_endpoint(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    return web.json_response(build_scrum_state())


@scrum_routes.get("/api/scrum/tasks")
async def scrum_list_tasks(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    store = get_scrum_store()
    peers = resolve_peer_urls(store)
    internal_raw = request.query.get("internal_only")
    internal_only = None if internal_raw is None else internal_raw.lower() in ("1", "true", "yes")
    tasks = store.list_tasks(
        status=request.query.get("status") or None,
        repo=request.query.get("repo") or None,
        kind=request.query.get("kind") or None,
        internal_only=internal_only,
        q=request.query.get("q") or None,
        limit=parse_query_int(request.query, "limit", 250, min_value=1, max_value=500),
    )
    return web.json_response({"ok": True, "tasks": [attach_jump_links(t, peers) for t in tasks]})


@scrum_routes.get("/api/scrum/tasks/{key_or_id}")
async def scrum_get_task(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    store = get_scrum_store()
    task = store.get_task(request.match_info["key_or_id"])
    if task is None:
        return web.json_response({"ok": False, "error": "task_not_found"}, status=404)
    return web.json_response({"ok": True, "task": attach_jump_links(task, resolve_peer_urls(store))})


@scrum_routes.post("/api/scrum/tasks")
@scrum_routes.put("/api/scrum/tasks/{key_or_id}")
@scrum_routes.patch("/api/scrum/tasks/{key_or_id}")
async def scrum_upsert_task(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    body = await _json_dict(request)
    if body is None:
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    key_or_id = request.match_info.get("key_or_id")
    if key_or_id:
        if "-" in key_or_id and not key_or_id.startswith("scr_"):
            body.setdefault("issue_key", key_or_id)
        else:
            body.setdefault("task_id", key_or_id)
    store = get_scrum_store()
    task = store.upsert_task(body)
    broadcast_scrum_update("upsert", str(task.get("issue_key") or ""))
    return web.json_response({"ok": True, "task": attach_jump_links(task, resolve_peer_urls(store))})


@scrum_routes.delete("/api/scrum/tasks/{key_or_id}")
async def scrum_delete_task(request: web.Request) -> web.Response:
    uid = request_user(request)
    if not uid and not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    if uid and uid != "hermes" and not has_perm(uid, "manage_users"):
        return web.json_response({"ok": False, "error": "forbidden"}, status=403)
    deleted = get_scrum_store().delete_task(request.match_info["key_or_id"])
    if deleted:
        broadcast_scrum_update("delete", request.match_info["key_or_id"])
    return web.json_response({"ok": deleted}, status=200 if deleted else 404)


@scrum_routes.post("/api/scrum/tasks/{key_or_id}/subtasks")
async def scrum_add_subtask(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    body = await _json_dict(request)
    prompt = str((body or {}).get("prompt") or "").strip()
    if not prompt:
        return web.json_response({"ok": False, "error": "empty_prompt"}, status=400)
    try:
        sub = get_scrum_store().add_subtask(request.match_info["key_or_id"], prompt)
    except ValueError:
        return web.json_response({"ok": False, "error": "task_not_found"}, status=404)
    broadcast_scrum_update("subtask", request.match_info["key_or_id"])
    return web.json_response({"ok": True, "subtask": sub}, status=201)


@scrum_routes.get("/api/scrum/tasks/{key_or_id}/comments")
async def scrum_list_comments(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    store = get_scrum_store()
    if store.get_task(request.match_info["key_or_id"]) is None:
        return web.json_response({"ok": False, "error": "task_not_found"}, status=404)
    cmts = store.list_comments(request.match_info["key_or_id"], visibility=request.query.get("visibility"))
    return web.json_response({"ok": True, "comments": cmts})


@scrum_routes.post("/api/scrum/tasks/{key_or_id}/comments")
async def scrum_post_comment(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    body = await _json_dict(request)
    if body is None:
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    try:
        cmt = get_scrum_store().add_comment(
            request.match_info["key_or_id"],
            str(body.get("body") or ""),
            author=str(body.get("author") or request_user(request) or "agent"),
            visibility=str(body.get("visibility") or "internal"),
            kind=str(body.get("kind") or "note"),
        )
    except ValueError as exc:
        code = 404 if "not_found" in str(exc) else 400
        return web.json_response({"ok": False, "error": str(exc)}, status=code)
    broadcast_scrum_update("comment", request.match_info["key_or_id"])
    return web.json_response({"ok": True, "comment": cmt}, status=201)


@scrum_routes.post("/api/scrum/tasks/{key_or_id}/claim")
@scrum_routes.post("/api/scrum/tasks/{key_or_id}/progress")
@scrum_routes.post("/api/scrum/tasks/{key_or_id}/complete")
async def scrum_lifecycle_action(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    store = get_scrum_store()
    key = request.match_info["key_or_id"]
    task = store.get_task(key)
    if task is None:
        return web.json_response({"ok": False, "error": "task_not_found"}, status=404)
    body = (await _json_dict(request)) or {}
    action = request.path.rsplit("/", 1)[-1]
    patch: dict[str, Any] = {"task_id": task["task_id"], "last_heartbeat_at": time.time()}
    if action == "claim":
        patch["status"] = "running"
        patch["claimed_by"] = str(body.get("agent_id") or "agent")
    elif action == "progress":
        patch["progress_summary"] = str(body.get("summary") or "")[:500]
    else:
        st = str(body.get("status") or "done").lower()
        patch["status"] = st if st in ("in_review", "awaiting_release", "done", "failed") else "done"
        for k in ("branch_name", "pr_url", "pr_number"):
            if body.get(k) not in (None, ""):
                patch[k] = body[k]
    updated = store.upsert_task(patch)
    broadcast_scrum_update(action, str(updated.get("issue_key") or ""))
    return web.json_response({"ok": True, "task": attach_jump_links(updated, resolve_peer_urls(store))})


@scrum_routes.post("/api/scrum/tasks/{key_or_id}/approve")
async def scrum_approve_proposal(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    store = get_scrum_store()
    key = request.match_info["key_or_id"]
    body = (await _json_dict(request)) or {}
    reviewer = str(body.get("reviewer") or request_user(request) or "user")
    note = str(body.get("note") or "")
    try:
        res = store.approve_proposal(key, reviewer=reviewer, note=note)
    except ValueError:
        return web.json_response({"ok": False, "error": "task_not_found"}, status=404)
    if not res.get("ok"):
        return web.json_response(res, status=409)
    task = res["task"]
    dispatch_res = None
    if bool(body.get("dispatch", True)):
        dispatch_res = await dispatch_task_to_agy(task)
    broadcast_scrum_update("approved", str(task.get("issue_key") or ""))
    out: dict[str, Any] = {"ok": True, "task": attach_jump_links(task, resolve_peer_urls(store))}
    if dispatch_res is not None:
        out["dispatch"] = dispatch_res
    return web.json_response(out)


@scrum_routes.post("/api/scrum/tasks/{key_or_id}/dispatch")
async def scrum_dispatch(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    store = get_scrum_store()
    task = store.get_task(request.match_info["key_or_id"])
    if task is None:
        return web.json_response({"ok": False, "error": "task_not_found"}, status=404)
    res = await dispatch_task_to_agy(task)
    store.upsert_task({"task_id": task["task_id"], "status": "queued"})
    broadcast_scrum_update("dispatch", str(task.get("issue_key") or ""))
    return web.json_response(res)


@scrum_routes.post("/api/scrum/tasks/{key_or_id}/prompt")
async def scrum_followup_prompt(request: web.Request) -> web.Response:
    """Record an operator follow-up prompt on a task and forward to the executor queue."""
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    body = await _json_dict(request)
    prompt = str((body or {}).get("prompt") or "").strip()
    if not prompt:
        return web.json_response({"ok": False, "error": "empty_prompt"}, status=400)
    store = get_scrum_store()
    key = request.match_info["key_or_id"]
    task = store.get_task(key)
    if task is None:
        return web.json_response({"ok": False, "error": "task_not_found"}, status=404)
    author = str(request_user(request) or (body or {}).get("author") or "operator")
    cmt = store.add_comment(str(task["task_id"]), prompt, author=author, visibility="internal", kind="followup")
    store.upsert_task({"task_id": task["task_id"], "last_heartbeat_at": time.time(), "progress_summary": prompt[:200]})
    broadcast_scrum_update("prompt", str(task.get("issue_key") or key))
    return web.json_response({"ok": True, "comment": cmt, "task_id": task["task_id"]}, status=201)


@scrum_routes.post("/api/scrum/tasks/{key_or_id}/sandbox")
async def scrum_run_sandbox(request: web.Request) -> web.Response:
    """Record and queue a bounded sandbox verification check for a task."""
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    store = get_scrum_store()
    key = request.match_info["key_or_id"]
    task = store.get_task(key)
    if task is None:
        return web.json_response({"ok": False, "error": "task_not_found"}, status=404)
    body = (await _json_dict(request)) or {}
    target = str(body.get("target") or (task.get("sandbox_evidence") or {}).get("target") or "auto")
    now = time.time()
    evidence = {
        "target": target,
        "status": "queued",
        "requested_at": now,
        "url": str(task.get("sandbox_url") or ""),
        "log_tail": f"[{time.strftime('%Y-%m-%d %H:%M:%S', time.gmtime(now))}Z] Sandbox verification queued (target={target}).",
    }
    store.upsert_task(
        {"task_id": task["task_id"], "sandbox_status": "queued", "sandbox_evidence": evidence, "last_heartbeat_at": now}
    )
    cmt = store.add_comment(
        str(task["task_id"]),
        evidence["log_tail"],
        author=str(request_user(request) or "sandbox"),
        visibility="internal",
        kind="sandbox",
    )
    broadcast_scrum_update("sandbox", str(task.get("issue_key") or key))
    return web.json_response({"ok": True, "sandbox": evidence, "comment": cmt}, status=202)


@scrum_routes.post("/api/scrum/issues/report")
async def scrum_report_issue(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    body = await _json_dict(request)
    if body is None:
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    if _LEAK_RE.search(f"{body.get('title', '')}\n{body.get('body', '')}"):
        return web.json_response({"ok": False, "status": "error", "error": "leak_guard_blocked"}, status=400)
    store = get_scrum_store()
    peers = resolve_peer_urls(store)
    res = store.report_internal_issue(body, ui_base_url=peers.get("cevlon_board_url") or "")
    broadcast_scrum_update("issue_reported", str(res.get("issue_key") or ""))
    return web.json_response(res, status=201 if not res.get("commented") else 200)


@scrum_routes.get("/api/scrum/issues/open")
async def scrum_open_issues(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    store = get_scrum_store()
    peers = resolve_peer_urls(store)
    res = store.list_open_internal_issues(
        repo=request.query.get("repo", ""),
        limit=parse_query_int(request.query, "limit", 30, min_value=1, max_value=100),
        ui_base_url=peers.get("cevlon_board_url") or "",
    )
    return web.json_response(res)


@scrum_routes.post("/api/scrum/intake/sentinel")
async def scrum_intake_sentinel(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    body = await _json_dict(request)
    if body is None or not str(body.get("title") or "").strip():
        return web.json_response({"ok": False, "error": "invalid_payload"}, status=400)
    store = get_scrum_store()
    sev = str(body.get("severity") or "error").lower()
    prio = str(body.get("priority") or _SEV_TO_PRIO.get(sev, "P2")).upper()
    repo_full = str(body.get("repo_full_name") or "").strip()
    internal_only = bool(body.get("internal_only")) or (not body.get("issue_number"))
    task = store.upsert_task(
        {
            "title": str(body["title"])[:200],
            "repo_full_name": repo_full,
            "prompt": str(body.get("body") or body["title"]),
            "priority": prio,
            "status": str(body.get("status") or ("planned" if prio in ("P0", "P1") else "backlog")).lower(),
            "source": str(body.get("source") or "sentinel"),
            "severity": sev,
            "internal_only": internal_only,
            "dedup_key": str(body.get("dedup_key") or ""),
            "issue_number": body.get("issue_number"),
            "issue_url": str(body.get("issue_url") or ""),
            "pr_number": body.get("pr_number"),
            "pr_url": str(body.get("pr_url") or ""),
            "branch_name": str(body.get("branch_name") or ""),
        }
    )
    cmt = str(body.get("comment_body") or "").strip()
    if cmt:
        store.add_comment(
            str(task["task_id"]),
            cmt,
            author="sentinel",
            visibility="internal" if internal_only else str(body.get("comment_visibility") or "internal"),
        )
    broadcast_scrum_update("sentinel_intake", str(task.get("issue_key") or ""))
    return web.json_response(
        {"ok": True, "task": attach_jump_links(store.get_task(str(task["task_id"])) or task, resolve_peer_urls(store))}
    )


@scrum_routes.get("/api/scrum/settings")
@scrum_routes.post("/api/scrum/settings")
async def scrum_settings(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    store = get_scrum_store()
    if request.method == "POST":
        body = await _json_dict(request)
        if body is None:
            return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
        store.update_settings(body)
        broadcast_scrum_update("settings")
    return web.json_response({"ok": True, "settings": store.get_settings()})


@scrum_routes.post("/api/scrum/ideas")
async def scrum_create_idea(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    body = await _json_dict(request)
    if body is None:
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    from faserf_scrum_core.store_ops import create_idea

    store = get_scrum_store()
    res = create_idea(store, body)
    idea = res.get("idea") or {}
    broadcast_scrum_update("idea_created", str(idea.get("issue_key") or ""))
    return web.json_response({"ok": True, "idea": attach_jump_links(idea, resolve_peer_urls(store))}, status=201)


@scrum_routes.post("/api/scrum/tasks/{key_or_id}/promote")
async def scrum_promote_task(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    body = await _json_dict(request) or {}
    from faserf_scrum_core.store_ops import promote_idea

    store = get_scrum_store()
    try:
        res = promote_idea(
            store,
            request.match_info["key_or_id"],
            target_status=str(body.get("target_status") or "planned"),
            priority=body.get("priority"),
            repo_full_name=body.get("repo_full_name"),
            executor=body.get("executor"),
        )
    except ValueError:
        return web.json_response({"ok": False, "error": "task_not_found"}, status=404)
    task = res.get("task") or {}
    dispatched = None
    if bool(body.get("auto_dispatch")):
        dispatched = await dispatch_task_to_agy(task)
    broadcast_scrum_update("task_promoted", str(task.get("issue_key") or ""))
    return web.json_response(
        {"ok": True, "task": attach_jump_links(task, resolve_peer_urls(store)), "dispatched": dispatched}
    )


@scrum_routes.post("/api/scrum/tasks/{key_or_id}/triage")
async def scrum_triage_task(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    body = await _json_dict(request)
    if body is None or not str(body.get("action") or "").strip():
        return web.json_response({"ok": False, "error": "missing_action"}, status=400)
    from faserf_scrum_core.store_ops import apply_triage_action

    store = get_scrum_store()
    try:
        res = apply_triage_action(
            store, request.match_info["key_or_id"], str(body["action"]), note=str(body.get("note") or "")
        )
    except ValueError:
        return web.json_response({"ok": False, "error": "task_not_found"}, status=404)
    if not res.get("ok"):
        return web.json_response(res, status=400)
    task = res.get("task") or {}
    broadcast_scrum_update("task_triaged", str(task.get("issue_key") or ""))
    return web.json_response({"ok": True, "task": attach_jump_links(task, resolve_peer_urls(store))})


@scrum_routes.get("/api/scrum/prefixes")
@scrum_routes.put("/api/scrum/prefixes")
async def scrum_prefixes(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    store = get_scrum_store()
    if request.method == "PUT":
        body = await _json_dict(request)
        if body is None:
            return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
        mapping = body.get("prefixes") if isinstance(body.get("prefixes"), dict) else body
        store.set_repo_prefixes(mapping)
        broadcast_scrum_update("prefixes")
    return web.json_response({"ok": True, "prefixes": store.get_repo_prefixes()})
