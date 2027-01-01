# SPDX-License-Identifier: GPL-3.0-only
"""Video preview, feed, and search routes extracted from routes_video.py."""

from __future__ import annotations

import asyncio
import logging
import re
import time
from collections.abc import Callable
from typing import Any
from urllib.parse import quote

import httpx
from fastapi import APIRouter, HTTPException, Query
from fastapi.responses import RedirectResponse

from .auth import AuthPrincipal
from .routes_video_sync import (
    read_user_subscription_channel_ids,
    read_youtube_oauth_session,
)
from .video_proxy import build_preview_metadata
from .video_proxy_helpers import extract_video_id, normalize_piped_item
from .video_ytdlp_resolver import fetch_feed_ytdlp, resolve_video_ytdlp, search_ytdlp
from .youtube_jellyfin_adapter import resolve_youtube_backend, try_plugin_search

_LOGGER = logging.getLogger("media_hub.video_feed_routes")
_BROWSE_KIND_MAP = {
    "fewhat_to_watch": "home",
    "fetrending": "trending",
    "feexplore": "trending",
    "fesubscriptions": "subscriptions",
}
_FEED_CACHE_TTL_S = 300.0
_SEARCH_CACHE_TTL_S = 60.0
_CACHE_MAX_ENTRIES = 64


def _state_cache(state: Any, attr: str) -> dict[Any, tuple[float, dict[str, Any]]]:
    store = getattr(state, attr, None)
    if not isinstance(store, dict):
        store = {}
        setattr(state, attr, store)
    return store


def _cache_get(store: dict[Any, tuple[float, dict[str, Any]]], key: Any) -> dict[str, Any] | None:
    hit = store.get(key)
    if not hit:
        return None
    if hit[0] <= time.monotonic():
        store.pop(key, None)
        return None
    return hit[1]


def _cache_put(store: dict[Any, tuple[float, dict[str, Any]]], key: Any, value: dict[str, Any], ttl_s: float) -> None:
    if len(store) >= _CACHE_MAX_ENTRIES:
        oldest = min(store, key=lambda k: store[k][0])
        store.pop(oldest, None)
    store[key] = (time.monotonic() + ttl_s, value)


def attach_video_feed_routes(
    router: APIRouter,
    state: Any,
    user_auth: list[Any],
    current_user: Any,
    piped_bases_fn: Callable[[Any], list[str]],
) -> None:
    """Register `/preview`, `/feed`, and `/search` routes on the video router."""

    @router.get("/preview", dependencies=user_auth)
    @router.get("/preview/{video_id}", dependencies=user_auth)
    async def video_preview(
        id: str = Query(""),
        video_id: str = "",
        format: str = Query(""),
    ) -> Any:
        vid = extract_video_id(video_id or id)
        if not vid:
            raise HTTPException(status_code=400, detail="Invalid video identifier")
        frames = [f"https://i.ytimg.com/vi/{vid}/{name}" for name in ("hq1.jpg", "hq2.jpg", "hq3.jpg", "hqdefault.jpg")]
        opts = getattr(state, "options", None) or {}
        resolved = await resolve_video_ytdlp(
            vid,
            audio_only=False,
            max_height=720,
            pot_base_url=str(opts.get("bgutil_pot_base_url") or ""),
        )
        meta = build_preview_metadata(
            vid,
            title=str((resolved or {}).get("title") or ""),
            channel_name=str((resolved or {}).get("channel_name") or ""),
            duration_ms=int((resolved or {}).get("duration_ms") or 0),
            stream_url=str((resolved or {}).get("url") or ""),
            formats=(resolved or {}).get("formats"),
        )
        preview_stream_url = str(meta.get("preview_stream_url") or "")
        if format.strip().lower() != "json" and preview_stream_url:
            return RedirectResponse(url=preview_stream_url, status_code=302)
        return {
            "ok": True,
            "video_id": vid,
            "videoId": vid,
            "kind": "stream" if preview_stream_url else "storyboard",
            "preview_stream_url": preview_stream_url,
            "thumbnail_url": f"https://i.ytimg.com/vi/{vid}/hqdefault.jpg",
            "frames": frames,
            "fallbackFrameUrls": frames,
            "storyboard": {
                "tile_width": 480,
                "tile_height": 360,
                "cols": 2,
                "rows": 2,
                "interval_sec": 2.0,
                "sprite_urls": frames,
            },
            "debounce_ms": 450,
            "max_duration_ms": 12000,
            "watch_url": f"https://www.youtube.com/watch?v={vid}",
        }

    @router.get("/feed", dependencies=user_auth)
    async def video_feed(
        kind: str = Query("trending"),
        region: str = Query("DE"),
        limit: int = Query(24, ge=1, le=60),
        browse_id: str = Query(""),
        principal: AuthPrincipal = current_user,
    ) -> dict[str, Any]:
        clean_kind = _BROWSE_KIND_MAP.get(browse_id.strip().lower(), kind.strip().lower() or "trending")
        clean_region = re.sub(r"[^A-Za-z]", "", region)[:2].upper() or "DE"
        cache_key = (clean_kind, clean_region, limit)
        feed_cache = _state_cache(state, "_video_feed_cache")
        if clean_kind != "subscriptions":
            cached = _cache_get(feed_cache, cache_key)
            if cached is not None:
                return cached
        ext_ans = await asyncio.to_thread(
            state.extensions.call_ordered, "video-feed", {"kind": clean_kind, "region": clean_region, "limit": limit}
        )
        if ext_ans and isinstance(ext_ans.get("result"), dict):
            ext_items = ext_ans["result"].get("items")
            if isinstance(ext_items, list) and ext_items:
                res = {"kind": clean_kind, "source": "extension", "items": ext_items[:limit]}
                if clean_kind != "subscriptions":
                    _cache_put(feed_cache, cache_key, res, _FEED_CACHE_TTL_S)
                return res

        sub_channels = read_user_subscription_channel_ids(principal) if clean_kind == "subscriptions" else None
        oauth_tok = (
            str(read_youtube_oauth_session(state, include_secrets=True).get("access_token") or "")
            if clean_kind == "subscriptions"
            else ""
        )
        ytdlp_items = await fetch_feed_ytdlp(
            clean_kind,
            clean_region,
            limit,
            channel_ids=sub_channels,
            oauth_token=oauth_tok,
            jellyfin_url=str(state.options.get("jellyfin_url") or ""),
            jellyfin_api_key=str(state.options.get("jellyfin_api_key") or ""),
        )
        if ytdlp_items:
            res = {
                "kind": clean_kind,
                "source": str(ytdlp_items[0].get("source") or "ytdlp"),
                "items": ytdlp_items[:limit],
            }
            if clean_kind != "subscriptions":
                _cache_put(feed_cache, cache_key, res, _FEED_CACHE_TTL_S)
            return res
        if clean_kind == "subscriptions":
            return {"kind": clean_kind, "source": "subscriptions", "items": []}

        async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
            for base in piped_bases_fn(state):
                try:
                    resp = await client.get(f"{base}/trending?region={quote(clean_region)}")
                    if resp.status_code != 200 or not isinstance(resp.json(), list):
                        continue
                    norm = [
                        n
                        for n in (normalize_piped_item(x, clean_kind) for x in resp.json() if isinstance(x, dict))
                        if n is not None
                    ][:limit]
                    if norm:
                        return {"kind": clean_kind, "source": "piped", "items": norm}
                except (httpx.HTTPError, ValueError, TypeError) as exc:
                    _LOGGER.debug("Piped feed failed via %s: %s", base, exc)
        return {"kind": clean_kind, "source": "none", "items": []}

    @router.get("/search", dependencies=user_auth)
    async def video_search(q: str = Query(..., min_length=1), limit: int = Query(24, ge=1, le=60)) -> dict[str, Any]:
        query = q.strip()
        cache_key = (query.lower(), limit)
        search_cache = _state_cache(state, "_video_search_cache")
        cached = _cache_get(search_cache, cache_key)
        if cached is not None:
            return cached
        if resolve_youtube_backend(state) == "jellyfin_plugin":
            plugin_items = await try_plugin_search(state, query, limit=limit)
            if plugin_items is not None:
                res = {"query": query, "source": "jellyfin_plugin", "items": plugin_items[:limit]}
                _cache_put(search_cache, cache_key, res, _SEARCH_CACHE_TTL_S)
                return res
        ext_ans = await asyncio.to_thread(state.extensions.call_ordered, "video-search", {"q": query, "limit": limit})
        if ext_ans and isinstance(ext_ans.get("result"), dict):
            ext_items = ext_ans["result"].get("items")
            if isinstance(ext_items, list) and ext_items:
                res = {"query": query, "source": "extension", "items": ext_items[:limit]}
                _cache_put(search_cache, cache_key, res, _SEARCH_CACHE_TTL_S)
                return res
        ytdlp_items = await search_ytdlp(query, limit)
        if ytdlp_items:
            res = {"query": query, "source": "ytdlp", "items": ytdlp_items[:limit]}
            _cache_put(search_cache, cache_key, res, _SEARCH_CACHE_TTL_S)
            return res
        async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
            for base in piped_bases_fn(state):
                try:
                    resp = await client.get(f"{base}/search?q={quote(query)}&filter=videos")
                    payload = resp.json() if resp.status_code == 200 else None
                    raw_items = payload.get("items") if isinstance(payload, dict) else None
                    if not isinstance(raw_items, list):
                        continue
                    norm = [
                        n
                        for n in (normalize_piped_item(x, "search") for x in raw_items if isinstance(x, dict))
                        if n is not None
                    ][:limit]
                    if norm:
                        return {"query": query, "source": "piped", "items": norm}
                except (httpx.HTTPError, ValueError, TypeError) as exc:
                    _LOGGER.debug("Piped search failed via %s: %s", base, exc)
        return {"query": query, "source": "none", "items": []}
