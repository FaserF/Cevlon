"""Native OpenWiki knowledge pages & synthesis routes integrated into Hermes Memory."""

from __future__ import annotations

import json
import logging
import os
import re
import tempfile
from datetime import UTC, datetime
from typing import Any

from aiohttp import web

from .action_receipts import record_receipt
from .config import DATA_DIR

log = logging.getLogger("hub.openwiki")
openwiki_routes = web.RouteTableDef()

WIKI_FILE = os.path.join(DATA_DIR, "openwiki_pages.json")
_SAFE_SEGMENT = re.compile(r"^[A-Za-z0-9._-]+$")


def _load_wiki_store() -> dict[str, dict[str, Any]]:
    if not os.path.isfile(WIKI_FILE):
        return {}
    try:
        with open(WIKI_FILE, encoding="utf-8") as fh:
            data = json.load(fh)
            return data if isinstance(data, dict) else {}
    except (OSError, json.JSONDecodeError) as exc:
        log.warning("Failed reading OpenWiki store: %s", exc)
        return {}


def _save_wiki_store(store: dict[str, dict[str, Any]]) -> None:
    target_dir = os.path.dirname(WIKI_FILE) or "."
    os.makedirs(target_dir, exist_ok=True)
    fd, tmp = tempfile.mkstemp(prefix=".openwiki.", suffix=".tmp", dir=target_dir)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as fh:
            json.dump(store, fh, ensure_ascii=False, indent=2)
        os.replace(tmp, WIKI_FILE)
    except Exception:
        if os.path.exists(tmp):
            os.unlink(tmp)
        raise


@openwiki_routes.get("/api/v1/memory/wiki")
async def list_wiki_pages(_request: web.Request) -> web.Response:
    store = _load_wiki_store()
    pages = sorted(store.values(), key=lambda p: str(p.get("updated_at", "")), reverse=True)
    return web.json_response({"pages": pages, "count": len(pages)})


@openwiki_routes.get("/api/v1/memory/wiki/{owner}/{repo}")
async def get_wiki_page(request: web.Request) -> web.Response:
    owner = request.match_info.get("owner", "").strip()
    repo = request.match_info.get("repo", "").strip()
    if not _SAFE_SEGMENT.match(owner) or not _SAFE_SEGMENT.match(repo):
        return web.json_response({"error": "invalid repository identifier"}, status=400)
    key = f"{owner}/{repo}"
    store = _load_wiki_store()
    page = store.get(key)
    if not page:
        return web.json_response({"pages": [], "repo": key, "found": False}, status=404)
    return web.json_response({"pages": [page], "repo": key, "found": True})


@openwiki_routes.post("/api/v1/memory/wiki/synthesize")
async def synthesize_wiki_page(request: web.Request) -> web.Response:
    try:
        body = await request.json() if request.can_read_body else {}
    except (ValueError, UnicodeDecodeError):
        return web.json_response({"error": "invalid json"}, status=400)
    if not isinstance(body, dict):
        return web.json_response({"error": "json object required"}, status=400)
    repo = str(body.get("repo", "")).strip()
    if "/" not in repo:
        return web.json_response({"error": "repo must be owner/name"}, status=400)
    owner, name = repo.split("/", 1)
    if not _SAFE_SEGMENT.match(owner) or not _SAFE_SEGMENT.match(name):
        return web.json_response({"error": "invalid repo name"}, status=400)

    title = str(body.get("title") or f"{repo} Architecture Wiki").strip()
    notes = str(body.get("summary") or body.get("notes") or "").strip()
    now_iso = datetime.now(UTC).isoformat()

    markdown = str(body.get("markdown") or "").strip()
    if not markdown:
        markdown = (
            f"# {title}\n\n"
            f"- **Repository:** `{repo}`\n"
            f"- **Updated:** `{now_iso}`\n\n"
            f"## Overview\n\n{notes or 'Living architecture summary stored in Hermes Memory OpenWiki.'}\n"
        )

    store = _load_wiki_store()
    previous = store.get(repo)
    page = {
        "repo": repo,
        "title": title,
        "summary": notes or f"Wiki page for {repo}",
        "markdown": markdown,
        "updated_at": now_iso,
    }
    store[repo] = page
    _save_wiki_store(store)
    receipt = record_receipt(
        action="memory.wiki.synthesize",
        summary=f"Synthesized OpenWiki page for {repo}",
        actor="openwiki",
        parameters={"repo": repo},
        previous_state={"repo": repo, "page": previous},
        rollback_handler="openwiki",
    )
    return web.json_response({"ok": True, "page": page, "receipt": receipt})
