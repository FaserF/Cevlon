# SPDX-License-Identifier: GPL-3.0-only
"""Shared Hub cache for one-time Play Store / Aurora / F-Droid app category metadata."""

from __future__ import annotations

import json
import logging
import os
import time
from typing import Any

from aiohttp import web

from .auth import request_user
from .config import DATA_DIR
from .mobile_link import _check_mobile_auth

log = logging.getLogger("hub.app_categories")
app_categories_routes = web.RouteTableDef()

CACHE_FILE = os.path.join(DATA_DIR, "app_categories_cache.json")
ALLOWED_CATEGORIES = frozenset({
    "COMMUNICATION",
    "MEDIA",
    "GAMES",
    "PRODUCTIVITY",
    "SMART_HOME_TRAVEL",
    "TOOLS",
})
_CACHE: dict[str, dict[str, Any]] = {}


def reset_app_categories_cache() -> None:
    _CACHE.clear()


def _load_cache() -> None:
    if _CACHE or not os.path.isfile(CACHE_FILE):
        return
    try:
        with open(CACHE_FILE, encoding="utf-8") as fh:
            raw = json.load(fh)
        if isinstance(raw, dict):
            _CACHE.update({str(k): v for k, v in raw.items() if isinstance(v, dict)})
    except (OSError, ValueError) as exc:
        log.warning("Failed reading app categories cache: %s", exc)


def _save_cache() -> None:
    try:
        os.makedirs(os.path.dirname(CACHE_FILE), exist_ok=True)
        tmp = f"{CACHE_FILE}.tmp"
        with open(tmp, "w", encoding="utf-8") as fh:
            json.dump(_CACHE, fh, indent=2, ensure_ascii=False)
        os.replace(tmp, CACHE_FILE)
    except OSError as exc:
        log.debug("Failed saving app categories cache: %s", exc)


def _is_authorized(request: web.Request) -> bool:
    return bool(request_user(request)) or bool(_check_mobile_auth(request))


@app_categories_routes.get("/api/v1/launcher/app-categories")
async def api_get_app_categories(request: web.Request) -> web.Response:
    if not _is_authorized(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    _load_cache()
    return web.json_response({"ok": True, "entries": _CACHE, "count": len(_CACHE)})


@app_categories_routes.post("/api/v1/launcher/app-categories/merge")
async def api_merge_app_categories(request: web.Request) -> web.Response:
    if not _is_authorized(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    try:
        body = await request.json()
    except (ValueError, TypeError):
        return web.json_response({"error": "invalid json"}, status=400)
    entries = body.get("entries") if isinstance(body, dict) else None
    if not isinstance(entries, dict):
        return web.json_response({"error": "entries object required"}, status=400)

    _load_cache()
    now = time.time()
    merged = 0
    for pkg, meta in entries.items():
        clean_pkg = str(pkg or "").strip()[:160]
        if not clean_pkg or not isinstance(meta, dict):
            continue
        raw_cats = meta.get("categories")
        if not isinstance(raw_cats, list):
            continue
        cats: list[str] = []
        for c in raw_cats:
            up = str(c or "").strip().upper()
            if up in ALLOWED_CATEGORIES and up not in cats:
                cats.append(up)
            if len(cats) >= 2:
                break
        if not cats:
            continue
        _CACHE[clean_pkg] = {
            "categories": cats,
            "play_genre": str(meta.get("play_genre") or "").strip()[:80],
            "source": str(meta.get("source") or "store").strip()[:32],
            "updated_at": now,
        }
        merged += 1
    if merged > 0:
        _save_cache()
    return web.json_response({"ok": True, "merged": merged, "count": len(_CACHE)})
