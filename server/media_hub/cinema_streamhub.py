# SPDX-License-Identifier: GPL-3.0-only
"""StreamHub Recommendations (Evening Feed SWR cache), Weekly Digest, and Newsletter prefs proxy."""

from __future__ import annotations

import asyncio
import logging
import time
from typing import Any
from urllib.parse import quote

import httpx
from fastapi import APIRouter, Depends, HTTPException, Query, Request
from fastapi.responses import JSONResponse

from .cinema_streamhub_normalize import (
    CANONICAL_EVENING_PRESETS,
    build_offline_recommendations,
    normalize_evening_payload,
    normalize_preset,
)
from .cinema_watch_party import pick_cinema_server, resolve_cinema_user_id
from .jellyfin_auth import jellyfin_auth_headers

_LOGGER = logging.getLogger("media_hub.cinema_streamhub")

EVENING_FRESH_TTL_S = 120.0
EVENING_STALE_TTL_S = 600.0
_PLUGIN_MISSING_STATUS = frozenset({404, 405, 501})

_evening_cache: dict[tuple[str, str, int, str], tuple[float, dict[str, Any]]] = {}
_bg_tasks: set[asyncio.Task[Any]] = set()


def clear_streamhub_caches() -> None:
    """Clear in-memory StreamHub SWR caches (useful in tests)."""
    _evening_cache.clear()


def _fallback_evening_payload(
    preset: str,
    *,
    configured: bool,
    reason: str = "",
    items: list[dict[str, Any]] | None = None,
) -> dict[str, Any]:
    norm_preset = normalize_preset(preset)
    fallback_items = items or []
    return {
        "configured": configured,
        "plugin_available": False,
        "fallback": True,
        "presetId": norm_preset,
        "availablePresets": [dict(p) for p in CANONICAL_EVENING_PRESETS],
        "items": fallback_items,
        "localLibraryPicks": fallback_items,
        "seerrDiscoveryPicks": [],
        "catchUpEpisodes": [],
        "fromCache": False,
        "detail": reason or "StreamHub plugin not installed.",
    }


def _fallback_digest_payload(*, configured: bool, reason: str = "") -> dict[str, Any]:
    return {
        "configured": configured,
        "plugin_available": False,
        "fallback": True,
        "headline": "",
        "summary": "",
        "topPicks": [],
        "catchUpHighlights": [],
        "detail": reason or "StreamHub plugin not installed.",
    }


async def _fetch_evening_upstream(
    srv: dict[str, Any],
    *,
    preset: str,
    limit: int,
    user_id: str,
    force_refresh: bool = False,
) -> tuple[int, dict[str, Any]]:
    norm_preset = normalize_preset(preset)
    headers = jellyfin_auth_headers(srv["api_key"])
    async with httpx.AsyncClient(timeout=10.0) as client:
        uid = user_id or await resolve_cinema_user_id(client, srv)
        params: dict[str, Any] = {"preset": norm_preset, "count": limit, "limit": limit}
        if uid:
            params["userId"] = uid
        if force_refresh:
            params["forceRefresh"] = "true"
        resp = await client.get(f"{srv['url']}/StreamHub/Recommendations/EveningFeed", headers=headers, params=params)
        if resp.status_code in _PLUGIN_MISSING_STATUS:
            fallback_items: list[dict[str, Any]] = []
            if uid:
                try:
                    items_resp = await client.get(
                        f"{srv['url']}/Users/{quote(uid, safe='')}/Items",
                        headers=headers,
                        params={
                            "Recursive": "true",
                            "IncludeItemTypes": "Movie,Series",
                            "Filters": "IsUnplayed",
                            "Fields": "Genres,CommunityRating,ProductionYear",
                            "Limit": str(max(limit * 2, 24)),
                        },
                    )
                    if items_resp.status_code == 200:
                        items_json = items_resp.json()
                        raw_items = items_json.get("Items") if isinstance(items_json, dict) else []
                        if isinstance(raw_items, list):
                            fallback_items = build_offline_recommendations(raw_items, preset=norm_preset, limit=limit)
                except (httpx.HTTPError, ValueError) as exc:
                    _LOGGER.debug("Offline faserf-ai-core fallback skipped: %s", exc)
            return resp.status_code, _fallback_evening_payload(norm_preset, configured=True, items=fallback_items)
    resp.raise_for_status()
    data = resp.json() if resp.content else {}
    if not isinstance(data, dict):
        data = {"items": []}
    normalized = normalize_evening_payload(data, preset=norm_preset)
    normalized["fromCache"] = False
    return 200, normalized


async def _refresh_evening_bg(
    cache_key: tuple[str, str, int, str],
    srv: dict[str, Any],
    preset: str,
    limit: int,
    user_id: str,
) -> None:
    try:
        status, payload = await _fetch_evening_upstream(srv, preset=preset, limit=limit, user_id=user_id)
        if status == 200:
            _evening_cache[cache_key] = (time.monotonic(), payload)
    except (httpx.HTTPError, ValueError) as exc:
        _LOGGER.debug("Background evening-feed SWR refresh failed: %s", exc)


def attach_streamhub_routes(router: APIRouter, state: Any, get_user: Any) -> None:
    """Attach StreamHub Evening Feed, Weekly Digest, and Newsletter prefs endpoints to ``router``."""
    user_auth = [Depends(get_user)]

    @router.get("/evening-feed", dependencies=user_auth)
    async def cinema_evening_feed(
        preset: str = Query("all"),
        limit: int = Query(24, ge=1, le=100),
        force_refresh: bool = Query(False),
        server_id: str = "",
        user_id: str = "",
    ) -> dict[str, Any]:
        norm_preset = normalize_preset(preset)
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            return _fallback_evening_payload(norm_preset, configured=False, reason="No Cinema server configured.")
        cache_key = (str(srv["id"]), norm_preset, int(limit), user_id.strip())
        now = time.monotonic()
        cached = _evening_cache.get(cache_key)
        if not force_refresh and cached is not None:
            stored_at, payload = cached
            age = now - stored_at
            if age < EVENING_FRESH_TTL_S:
                return {**payload, "fromCache": True, "stale": False}
            if age < EVENING_STALE_TTL_S:
                task = asyncio.create_task(_refresh_evening_bg(cache_key, srv, norm_preset, limit, user_id))
                _bg_tasks.add(task)
                task.add_done_callback(_bg_tasks.discard)
                return {**payload, "fromCache": True, "stale": True}
        try:
            status, payload = await _fetch_evening_upstream(
                srv, preset=norm_preset, limit=limit, user_id=user_id, force_refresh=force_refresh
            )
        except (httpx.HTTPError, ValueError) as exc:
            _LOGGER.warning("StreamHub evening feed error: %s", exc)
            if cached is not None:
                return {**cached[1], "fromCache": True, "stale": True, "detail": "upstream_unavailable"}
            raise HTTPException(status_code=502, detail="StreamHub evening feed unavailable") from exc
        if status == 200:
            _evening_cache[cache_key] = (now, payload)
        return payload

    @router.get("/weekly-digest", dependencies=user_auth)
    async def cinema_weekly_digest(
        limit: int = Query(12, ge=1, le=50),
        server_id: str = "",
        user_id: str = "",
    ) -> dict[str, Any]:
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            return _fallback_digest_payload(configured=False, reason="No Cinema server configured.")
        try:
            async with httpx.AsyncClient(timeout=10.0) as client:
                uid = user_id or await resolve_cinema_user_id(client, srv)
                params: dict[str, Any] = {"limit": limit}
                if uid:
                    params["userId"] = uid
                resp = await client.get(
                    f"{srv['url']}/StreamHub/Newsletter/Digest",
                    headers=jellyfin_auth_headers(srv["api_key"]),
                    params=params,
                )
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"StreamHub weekly digest error: {exc}") from exc
        if resp.status_code in _PLUGIN_MISSING_STATUS:
            return _fallback_digest_payload(configured=True)
        if resp.status_code >= 400:
            raise HTTPException(status_code=502, detail=f"StreamHub weekly digest HTTP {resp.status_code}")
        data = resp.json() if resp.content else {}
        if not isinstance(data, dict):
            return _fallback_digest_payload(configured=True, reason="Unexpected digest payload.")
        data.setdefault("configured", True)
        data.setdefault("plugin_available", True)
        return data

    @router.get("/newsletter-prefs", dependencies=user_auth)
    async def get_cinema_newsletter_prefs(server_id: str = "", user_id: str = "") -> dict[str, Any]:
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            return {
                "configured": False,
                "plugin_available": False,
                "fallback": True,
                "includeWatchedOrInProgress": False,
            }
        try:
            async with httpx.AsyncClient(timeout=10.0) as client:
                uid = user_id or await resolve_cinema_user_id(client, srv)
                params = {"userId": uid} if uid else {}
                resp = await client.get(
                    f"{srv['url']}/StreamHub/Newsletter/Me",
                    headers=jellyfin_auth_headers(srv["api_key"]),
                    params=params,
                )
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"StreamHub newsletter prefs error: {exc}") from exc
        if resp.status_code in _PLUGIN_MISSING_STATUS:
            return {
                "configured": True,
                "plugin_available": False,
                "fallback": True,
                "includeWatchedOrInProgress": False,
            }
        if resp.status_code >= 400:
            raise HTTPException(status_code=502, detail=f"StreamHub newsletter prefs HTTP {resp.status_code}")
        data = resp.json() if resp.content else {}
        if not isinstance(data, dict):
            data = {}
        data["includeWatchedOrInProgress"] = bool(data.get("includeWatchedOrInProgress", False))
        data.setdefault("configured", True)
        data.setdefault("plugin_available", True)
        return data

    @router.put("/newsletter-prefs", dependencies=user_auth)
    async def update_cinema_newsletter_prefs(
        request: Request,
        server_id: str = "",
        user_id: str = "",
    ) -> JSONResponse:
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            raise HTTPException(status_code=503, detail="No Cinema server configured.")
        try:
            body = await request.json()
            if not isinstance(body, dict):
                raise TypeError("JSON object required")
        except (ValueError, TypeError) as exc:
            raise HTTPException(status_code=400, detail=f"Invalid newsletter prefs payload: {exc}") from exc
        payload = {**body, "includeWatchedOrInProgress": bool(body.get("includeWatchedOrInProgress", False))}
        try:
            async with httpx.AsyncClient(timeout=10.0) as client:
                uid = user_id or await resolve_cinema_user_id(client, srv)
                params = {"userId": uid} if uid else {}
                resp = await client.put(
                    f"{srv['url']}/StreamHub/Newsletter/Me",
                    headers=jellyfin_auth_headers(srv["api_key"], extra={"Content-Type": "application/json"}),
                    params=params,
                    json=payload,
                )
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"StreamHub newsletter update error: {exc}") from exc
        if resp.status_code in _PLUGIN_MISSING_STATUS:
            return JSONResponse(
                status_code=404,
                content={
                    "ok": False,
                    "configured": True,
                    "plugin_available": False,
                    "fallback": True,
                    "includeWatchedOrInProgress": payload["includeWatchedOrInProgress"],
                    "detail": "StreamHub plugin not installed.",
                },
            )
        if resp.status_code >= 400:
            raise HTTPException(status_code=502, detail=f"StreamHub newsletter update HTTP {resp.status_code}")
        data = resp.json() if resp.content else {}
        if not isinstance(data, dict):
            data = {}
        data.setdefault("ok", True)
        data["includeWatchedOrInProgress"] = bool(
            data.get("includeWatchedOrInProgress", payload["includeWatchedOrInProgress"])
        )
        return JSONResponse(status_code=200, content=data)
