# SPDX-License-Identifier: GPL-3.0-only
"""Commit, release, and GitHub webhook handlers mapping versions into Cevlon Scrum."""

from __future__ import annotations

import hashlib
import hmac
import json
import logging
import os
from typing import Any

from aiohttp import web
from faserf_scrum_core import classify_version_channel, extract_internal_issue_refs

from .scrum_routes import is_scrum_authorized
from .scrum_service import broadcast_scrum_update, get_scrum_store

log = logging.getLogger("hub.scrum_webhooks")
scrum_webhook_routes = web.RouteTableDef()


def _verify_github_signature(raw_body: bytes, sig_header: str) -> bool:
    secret = (os.getenv("GITHUB_WEBHOOK_SECRET") or os.getenv("SCRUM_WEBHOOK_SECRET") or "").strip()
    if not secret:
        return False
    expected = "sha256=" + hmac.new(secret.encode("utf-8"), raw_body, hashlib.sha256).hexdigest()
    return hmac.compare_digest(expected, str(sig_header or "").strip())


def _infer_release_channel(tag: str, prerelease: bool) -> str:
    ch = classify_version_channel(tag)
    if ch in ("dev", "beta", "rc"):
        return ch
    return "beta" if prerelease else "stable"


@scrum_webhook_routes.post("/api/scrum/events/commits")
async def scrum_commit_event(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except ValueError, TypeError:
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    commits = body.get("commits") if isinstance(body, dict) else None
    if not isinstance(commits, list):
        return web.json_response({"ok": False, "error": "commits_list_required"}, status=400)
    res = get_scrum_store().record_commit_event(
        repo_full_name=str(body.get("repo_full_name") or body.get("repo") or ""),
        commits=[c for c in commits if isinstance(c, dict)],
        branch=str(body.get("branch") or ""),
        repo_version=str(body.get("repo_version") or ""),
    )
    if res.get("updated") or res.get("referenced"):
        broadcast_scrum_update("commits")
    return web.json_response(res)


@scrum_webhook_routes.post("/api/scrum/events/release")
async def scrum_release_event(request: web.Request) -> web.Response:
    if not is_scrum_authorized(request):
        return web.json_response({"ok": False, "error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except ValueError, TypeError:
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"ok": False, "error": "invalid_body"}, status=400)
    version = str(body.get("version") or body.get("tag") or "").strip()
    if not version:
        return web.json_response({"ok": False, "error": "version_required"}, status=400)
    raw_keys = body.get("issue_keys")
    keys = [str(k).strip().upper() for k in raw_keys if str(k).strip()] if isinstance(raw_keys, list) else None
    res = get_scrum_store().promote_release_event(
        repo_full_name=str(body.get("repo_full_name") or body.get("repo") or ""),
        version=version,
        channel=str(body.get("channel") or ""),
        release_url=str(body.get("release_url") or ""),
        tag=str(body.get("tag") or ""),
        issue_keys=keys,
    )
    if res.get("promoted"):
        broadcast_scrum_update("release")
    return web.json_response(res)


@scrum_webhook_routes.post("/api/scrum/webhooks/github")
async def scrum_github_webhook(request: web.Request) -> web.Response:
    raw = await request.read()
    sig = request.headers.get("X-Hub-Signature-256", "")
    if not _verify_github_signature(raw, sig):
        return web.json_response({"ok": False, "error": "invalid_signature"}, status=401)
    try:
        payload: dict[str, Any] = json.loads(raw.decode("utf-8"))
    except ValueError, UnicodeDecodeError:
        return web.json_response({"ok": False, "error": "invalid_json"}, status=400)
    event = str(request.headers.get("X-GitHub-Event") or "").strip().lower()
    repo_full = str(((payload.get("repository") or {}).get("full_name")) or "").strip()
    store = get_scrum_store()

    if event == "push":
        branch = str(payload.get("ref") or "").removeprefix("refs/heads/")
        raw_commits = payload.get("commits") or []
        commits = [
            {
                "sha": str(c.get("id") or ""),
                "message": str(c.get("message") or ""),
                "url": str(c.get("url") or ""),
                "author": str(((c.get("author") or {}).get("username")) or ((c.get("author") or {}).get("name")) or ""),
            }
            for c in raw_commits
            if isinstance(c, dict)
        ]
        res = store.record_commit_event(repo_full_name=repo_full, commits=commits, branch=branch)
        if res.get("updated") or res.get("referenced"):
            broadcast_scrum_update("push")
        return web.json_response(res)

    if event == "release":
        action = str(payload.get("action") or "").lower()
        if action not in ("published", "edited"):
            return web.json_response({"ok": True, "ignored": f"release:{action}"})
        rel = payload.get("release") or {}
        tag = str(rel.get("tag_name") or "").strip()
        channel = _infer_release_channel(tag, bool(rel.get("prerelease")))
        res = store.promote_release_event(
            repo_full_name=repo_full,
            version=tag.lstrip("vV"),
            channel=channel,
            release_url=str(rel.get("html_url") or ""),
            tag=tag,
        )
        broadcast_scrum_update("release")
        return web.json_response(res)

    if event == "pull_request":
        pr = payload.get("pull_request") or {}
        pr_num = pr.get("number")
        pr_url = str(pr.get("html_url") or "")
        branch = str(((pr.get("head") or {}).get("ref")) or "")
        text = f"{pr.get('title', '')}\n{pr.get('body', '')}"
        refs = extract_internal_issue_refs(text, valid_prefixes=set(store.get_repo_prefixes().values()))
        linked: list[str] = []
        for key in refs["all"]:
            task = store.get_task(key)
            if not task:
                continue
            next_status = task["status"]
            if str(payload.get("action") or "").lower() in ("opened", "ready_for_review") and next_status != "done":
                next_status = "in_review"
            store.upsert_task(
                {
                    "task_id": task["task_id"],
                    "pr_number": pr_num,
                    "pr_url": pr_url,
                    "branch_name": branch,
                    "status": next_status,
                }
            )
            linked.append(key)
        if linked:
            broadcast_scrum_update("pull_request")
        return web.json_response({"ok": True, "linked": linked})

    return web.json_response({"ok": True, "ignored": event})
