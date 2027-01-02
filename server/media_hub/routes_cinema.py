# SPDX-License-Identifier: GPL-3.0-only
"""Cinema REST proxy routes (Jellyfin/Emby), DVR timers, Watch Party v2, and FaserF plugin passthrough."""

from __future__ import annotations

import logging
import os
import time
from typing import Any
from urllib.parse import quote

import httpx
from fastapi import APIRouter, Depends, HTTPException, Query, Request
from fastapi.responses import Response, StreamingResponse

from .auth import AuthPrincipal, require_principal
from .cinema_passthrough_routes import attach_cinema_passthrough_routes
from .cinema_playback_profile import build_playback_info_payload, format_cinema_playback_response
from .cinema_streamhub import attach_streamhub_routes
from .cinema_watch_party import (
    build_watch_party_router,
    cinema_image_url,
    configured_cinema_servers,
    normalize_cinema_item,
    pick_cinema_server,
    resolve_cinema_user_id,
    validate_cinema_id,
)
from .jellyfin_auth import jellyfin_auth_headers

_LOGGER = logging.getLogger("media_hub.routes_cinema")


_USERS_SEG = "Users"


def _jf_user_url(base: str, uid: str, suffix: str) -> str:
    return f"{base}/{_USERS_SEG}/{quote(uid)}/{suffix}"


def _fmt_exc(exc: Exception) -> str:
    msg = str(exc).strip()
    return f"{type(exc).__name__}: {msg}" if msg else type(exc).__name__


_CINEMA_TIMEOUT = httpx.Timeout(25.0, connect=5.0)
_CONTINUE_CACHE_TTL_S = 15.0


def build_cinema_router(state: Any, get_user: Any) -> APIRouter:
    """Create `/api/v1/cinema/*` routes for Cinema proxy, DVR, Watch Party v2, and FaserF plugins."""
    router = APIRouter(prefix="/api/v1/cinema", tags=["cinema"])
    user_auth = [Depends(get_user)]

    @router.get("/servers", dependencies=user_auth)
    async def cinema_servers(probe: bool = False) -> dict[str, Any]:
        out: list[dict[str, Any]] = []
        async with httpx.AsyncClient(timeout=5.0) as client:
            for srv in configured_cinema_servers(state):
                entry: dict[str, Any] = {
                    "id": srv["id"],
                    "name": srv["name"],
                    "type": srv["type"],
                    "url": srv["url"],
                    "configured": True,
                    "is_primary": srv["is_primary"],
                    "iptv_enabled": srv["iptv_enabled"],
                }
                if probe:
                    try:
                        r = await client.get(f"{srv['url']}/System/Info/Public")
                        entry["online"] = r.status_code == 200
                        if r.status_code == 200 and isinstance(r.json(), dict):
                            entry["version"] = str(r.json().get("Version") or "")
                    except (httpx.HTTPError, ValueError) as exc:
                        _LOGGER.debug("Cinema server probe failed for %s: %s", srv["id"], exc)
                        entry["online"] = False
                out.append(entry)
        return {"configured": bool(out), "servers": out}

    @router.get("/libraries", dependencies=user_auth)
    async def cinema_libraries(server_id: str = "") -> dict[str, Any]:
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            return {"configured": False, "server_id": "", "libraries": []}
        try:
            async with httpx.AsyncClient(timeout=8.0) as client:
                resp = await client.get(
                    f"{srv['url']}/Library/VirtualFolders", headers=jellyfin_auth_headers(srv["api_key"])
                )
                resp.raise_for_status()
                raw = resp.json() or []
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"Cinema libraries error: {_fmt_exc(exc)}") from exc
        libs = [
            {
                "id": str(f.get("ItemId") or ""),
                "name": str(f.get("Name") or ""),
                "collection_type": str(f.get("CollectionType") or ""),
                "image_url": cinema_image_url(str(f.get("ItemId") or ""), srv, kind="Primary", max_width=640),
            }
            for f in raw
            if isinstance(f, dict)
        ]
        return {"configured": True, "server_id": srv["id"], "libraries": libs}

    @router.get("/image/{item_id}", dependencies=user_auth)
    async def cinema_image_proxy(
        item_id: str,
        kind: str = Query("Primary"),
        maxWidth: int = Query(640, ge=64, le=2560),
        server_id: str = "",
    ) -> Response:
        clean_id = validate_cinema_id(item_id, "item_id")
        clean_kind = kind if kind in ("Primary", "Backdrop", "Thumb", "Logo", "Banner") else "Primary"
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            raise HTTPException(status_code=503, detail="No Cinema server configured.")
        try:
            async with httpx.AsyncClient(timeout=8.0) as client:
                resp = await client.get(
                    f"{srv['url']}/Items/{quote(clean_id)}/Images/{clean_kind}",
                    headers=jellyfin_auth_headers(srv["api_key"]),
                    params={"maxWidth": maxWidth},
                )
                if resp.status_code == 404:
                    raise HTTPException(status_code=404, detail="Image not found.")
                resp.raise_for_status()
        except HTTPException:
            raise
        except httpx.HTTPError as exc:
            raise HTTPException(status_code=502, detail=f"Cinema image error: {exc}") from exc
        return Response(
            content=resp.content,
            media_type=resp.headers.get("content-type", "image/jpeg"),
            headers={"Cache-Control": "public, max-age=86400"},
        )

    @router.get("/stream/{item_id}", dependencies=user_auth)
    @router.head("/stream/{item_id}", dependencies=user_auth, include_in_schema=False)
    async def cinema_stream_proxy(
        item_id: str,
        request: Request,
        hls: bool = Query(False),
        server_id: str = "",
        MediaSourceId: str = Query(""),  # noqa: N803
        PlaySessionId: str = Query(""),  # noqa: N803
    ) -> Response:
        clean_id = validate_cinema_id(item_id, "item_id")
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            raise HTTPException(status_code=503, detail="No Cinema server configured.")
        from urllib.parse import urlencode

        if hls:
            q: dict[str, str] = {"DeviceId": "cevlon-hub"}
            if MediaSourceId:
                q["MediaSourceId"] = MediaSourceId
            if PlaySessionId:
                q["PlaySessionId"] = PlaySessionId
            suffix = f"master.m3u8?{urlencode(q)}"
        else:
            q = {"Static": "true"}
            if MediaSourceId:
                q["MediaSourceId"] = MediaSourceId
            suffix = f"stream?{urlencode(q)}"
        upstream = f"{srv['url']}/Videos/{quote(clean_id)}/{suffix}"
        headers = jellyfin_auth_headers(srv["api_key"])
        rng = request.headers.get("range")
        if rng:
            headers["Range"] = rng
        client = httpx.AsyncClient(timeout=httpx.Timeout(connect=8.0, read=60.0, write=15.0, pool=10.0))
        try:
            req = client.build_request(request.method, upstream, headers=headers)
            resp = await client.send(req, stream=True)
        except httpx.HTTPError as exc:
            await client.aclose()
            raise HTTPException(status_code=502, detail=f"Cinema stream error: {exc}") from exc
        out_headers = {
            k: v for k, v in resp.headers.items()
            if k.lower() in ("content-type", "content-length", "content-range", "accept-ranges", "cache-control")
        }

        async def _iter() -> Any:
            try:
                async for chunk in resp.aiter_bytes(65536):
                    yield chunk
            finally:
                await resp.aclose()
                await client.aclose()

        return StreamingResponse(_iter(), status_code=resp.status_code, headers=out_headers)

    @router.get("/continue-watching", dependencies=user_auth)
    async def cinema_continue_watching(limit: int = Query(20, ge=1, le=50), server_id: str = "") -> dict[str, Any]:
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            return {"configured": False, "server_id": "", "items": []}
        cache: dict[tuple[str, int], tuple[float, dict[str, Any]]] = getattr(state, "_cinema_continue_cache", {})
        if not hasattr(state, "_cinema_continue_cache"):
            state._cinema_continue_cache = cache
        cache_key = (str(srv["id"]), limit)
        now = time.monotonic()
        cached = cache.get(cache_key)
        if cached is not None and (now - cached[0]) < _CONTINUE_CACHE_TTL_S:
            return cached[1]
        try:
            async with httpx.AsyncClient(timeout=_CINEMA_TIMEOUT) as client:
                uid = await resolve_cinema_user_id(client, srv, state=state)
                if not uid:
                    return {"configured": True, "server_id": srv["id"], "items": []}
                resp = await client.get(
                    _jf_user_url(srv["url"], uid, "Items/Resume"),
                    headers=jellyfin_auth_headers(srv["api_key"]),
                    params={
                        "Limit": limit,
                        "IncludeItemTypes": "Movie,Episode",
                        "Fields": "Overview,RunTimeTicks,BackdropImageTags,SeriesName,UserData",
                    },
                )
                resp.raise_for_status()
                items = (resp.json() or {}).get("Items") or []
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"Cinema continue-watching error: {_fmt_exc(exc)}") from exc
        payload = {
            "configured": True,
            "server_id": srv["id"],
            "items": [normalize_cinema_item(it, srv) for it in items if isinstance(it, dict) and it.get("Id")],
        }
        cache[cache_key] = (now, payload)
        return payload

    @router.get("/items/{item_id}", dependencies=user_auth)
    async def cinema_item_detail(item_id: str, server_id: str = "") -> dict[str, Any]:
        clean_id = validate_cinema_id(item_id, "item_id")
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            raise HTTPException(status_code=503, detail="No Cinema server configured.")
        try:
            async with httpx.AsyncClient(timeout=_CINEMA_TIMEOUT) as client:
                uid = await resolve_cinema_user_id(client, srv, state=state)
                if not uid:
                    raise HTTPException(status_code=502, detail="Could not resolve Cinema user id.")
                resp = await client.get(
                    _jf_user_url(srv["url"], uid, f"Items/{quote(clean_id)}"),
                    headers=jellyfin_auth_headers(srv["api_key"]),
                )
                if resp.status_code == 404:
                    raise HTTPException(status_code=404, detail="Cinema item not found.")
                resp.raise_for_status()
                raw = resp.json()
        except HTTPException:
            raise
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"Cinema item detail error: {_fmt_exc(exc)}") from exc
        norm = normalize_cinema_item(raw if isinstance(raw, dict) else {}, srv)
        norm["genres"] = list(raw.get("Genres") or []) if isinstance(raw, dict) else []
        norm["chapters"] = list(raw.get("Chapters") or []) if isinstance(raw, dict) else []
        norm["media_sources"] = list(raw.get("MediaSources") or []) if isinstance(raw, dict) else []
        return {"configured": True, "server_id": srv["id"], "item": norm}

    @router.get("/search", dependencies=user_auth)
    async def cinema_search(
        q: str = Query(..., min_length=1),
        limit: int = Query(24, ge=1, le=100),
        media_types: str = Query("Movie,Series,Episode"),
        use_ai: bool = Query(True),
        server_id: str = "",
    ) -> dict[str, Any]:
        srv = pick_cinema_server(state, server_id)
        query = q.strip()
        if srv is None:
            return {"configured": False, "query": query, "source": "none", "items": []}
        headers = jellyfin_auth_headers(srv["api_key"])
        try:
            async with httpx.AsyncClient(timeout=_CINEMA_TIMEOUT) as client:
                uid = await resolve_cinema_user_id(client, srv, state=state)
                if use_ai:
                    try:
                        ai_resp = await client.get(
                            f"{srv['url']}/AiSearch/Search",
                            headers=headers,
                            params={"query": query, "userId": uid, "limit": limit},
                        )
                        if ai_resp.status_code == 200:
                            ai_raw = ai_resp.json()
                            ai_items = (
                                ai_raw
                                if isinstance(ai_raw, list)
                                else (
                                    ai_raw.get("Items") or ai_raw.get("results") or []
                                    if isinstance(ai_raw, dict)
                                    else []
                                )
                            )
                            if ai_items:
                                return {
                                    "configured": True,
                                    "server_id": srv["id"],
                                    "query": query,
                                    "source": "ai_search",
                                    "items": [
                                        normalize_cinema_item(it, srv)
                                        for it in ai_items[:limit]
                                        if isinstance(it, dict) and it.get("Id")
                                    ],
                                }
                    except (httpx.HTTPError, ValueError) as exc:
                        _LOGGER.debug("AiSearch fallback to native search: %s", exc)
                search_url = _jf_user_url(srv["url"], uid, "Items") if uid else f"{srv['url']}/Items"
                resp = await client.get(
                    search_url,
                    headers=headers,
                    params={
                        "searchTerm": query,
                        "Recursive": "true",
                        "Limit": limit,
                        "IncludeItemTypes": media_types,
                        "Fields": "Overview,RunTimeTicks,BackdropImageTags,SeriesName,UserData",
                    },
                )
                resp.raise_for_status()
                items = (resp.json() or {}).get("Items") or []
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"Cinema search error: {_fmt_exc(exc)}") from exc
        return {
            "configured": True,
            "server_id": srv["id"],
            "query": query,
            "source": srv["type"],
            "items": [normalize_cinema_item(it, srv) for it in items[:limit] if isinstance(it, dict) and it.get("Id")],
        }

    @router.get("/playback/{item_id}", dependencies=user_auth)
    async def cinema_playback(item_id: str, server_id: str = "") -> dict[str, Any]:
        clean_id = validate_cinema_id(item_id, "item_id")
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            raise HTTPException(
                status_code=503,
                detail="No Cinema server configured. Set JELLYFIN_URL and JELLYFIN_API_KEY (or Hub options).",
            )
        try:
            async with httpx.AsyncClient(timeout=_CINEMA_TIMEOUT) as client:
                uid = await resolve_cinema_user_id(client, srv, state=state)
                resp = await client.post(
                    f"{srv['url']}/Items/{quote(clean_id)}/PlaybackInfo",
                    headers=jellyfin_auth_headers(srv["api_key"]),
                    params={"UserId": uid} if uid else {},
                    json=build_playback_info_payload(),
                )
                resp.raise_for_status()
                data = resp.json() if isinstance(resp.json(), dict) else {}
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"Cinema playback info error: {_fmt_exc(exc)}") from exc
        return format_cinema_playback_response(srv, clean_id, data)

    @router.post("/playstate", dependencies=user_auth)
    async def cinema_playstate(request: Request, server_id: str = "") -> dict[str, Any]:
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            raise HTTPException(status_code=503, detail="No Cinema server configured.")
        try:
            body = await request.json()
            if not isinstance(body, dict):
                raise TypeError("JSON object required")
        except (ValueError, TypeError) as exc:
            raise HTTPException(status_code=400, detail=f"Invalid playstate payload: {exc}") from exc
        clean_id = validate_cinema_id(str(body.get("item_id") or ""), "item_id")
        action = str(body.get("action") or "progress").strip().lower()
        if action not in ("start", "progress", "stop", "played", "unplayed"):
            raise HTTPException(status_code=400, detail=f"Unsupported playstate action: {action}")
        headers = jellyfin_auth_headers(srv["api_key"], extra={"Content-Type": "application/json"})
        report = {
            "ItemId": clean_id,
            "PositionTicks": max(0, int(body.get("position_ticks") or 0)),
            "IsPaused": bool(body.get("is_paused", False)),
            "MediaSourceId": str(body.get("media_source_id") or clean_id),
            "PlaySessionId": str(body.get("play_session_id") or ""),
        }
        try:
            async with httpx.AsyncClient(timeout=8.0) as client:
                if action in ("played", "unplayed"):
                    uid = await resolve_cinema_user_id(client, srv, state=state)
                    if not uid:
                        raise HTTPException(status_code=502, detail="Could not resolve Cinema user id.")
                    resp = await client.request(
                        "POST" if action == "played" else "DELETE",
                        _jf_user_url(srv["url"], uid, f"PlayedItems/{quote(clean_id)}"),
                        headers=headers,
                    )
                else:
                    endpoint = {
                        "start": "/Sessions/Playing",
                        "progress": "/Sessions/Playing/Progress",
                        "stop": "/Sessions/Playing/Stopped",
                    }[action]
                    resp = await client.post(f"{srv['url']}{endpoint}", headers=headers, json=report)
                resp.raise_for_status()
        except HTTPException:
            raise
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"Cinema playstate error: {exc}") from exc
        return {
            "ok": True,
            "server_id": srv["id"],
            "item_id": clean_id,
            "action": action,
            "position_ticks": report["PositionTicks"],
        }

    @router.get("/dvr/timers", dependencies=user_auth)
    async def list_dvr_timers(server_id: str = "") -> dict[str, Any]:
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            return {"configured": False, "timers": []}
        try:
            async with httpx.AsyncClient(timeout=10.0) as client:
                resp = await client.get(f"{srv['url']}/LiveTv/Timers", headers=jellyfin_auth_headers(srv["api_key"]))
                resp.raise_for_status()
                items = (resp.json() or {}).get("Items") or []
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"Cinema DVR timers error: {exc}") from exc
        return {"configured": True, "server_id": srv["id"], "timers": items}

    @router.post("/dvr/timers", dependencies=user_auth)
    async def create_dvr_timer(request: Request, server_id: str = "") -> dict[str, Any]:
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            raise HTTPException(status_code=503, detail="No Cinema server configured.")
        try:
            payload = await request.json()
            if not isinstance(payload, dict):
                raise TypeError("JSON object required")
        except (ValueError, TypeError) as exc:
            raise HTTPException(status_code=400, detail=f"Invalid DVR timer payload: {exc}") from exc
        try:
            async with httpx.AsyncClient(timeout=10.0) as client:
                resp = await client.post(
                    f"{srv['url']}/LiveTv/Timers",
                    headers=jellyfin_auth_headers(srv["api_key"], extra={"Content-Type": "application/json"}),
                    json=payload,
                )
                resp.raise_for_status()
                result = resp.json() if resp.content else {}
        except (httpx.HTTPError, ValueError) as exc:
            raise HTTPException(status_code=502, detail=f"Cinema create DVR timer error: {exc}") from exc
        return {"ok": True, "server_id": srv["id"], "timer": result}

    @router.delete("/dvr/timers/{timer_id}", dependencies=user_auth)
    async def delete_dvr_timer(timer_id: str, server_id: str = "") -> dict[str, Any]:
        clean_id = validate_cinema_id(timer_id, "timer_id")
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            raise HTTPException(status_code=503, detail="No Cinema server configured.")
        try:
            async with httpx.AsyncClient(timeout=10.0) as client:
                resp = await client.delete(
                    f"{srv['url']}/LiveTv/Timers/{quote(clean_id)}", headers=jellyfin_auth_headers(srv["api_key"])
                )
                resp.raise_for_status()
        except httpx.HTTPError as exc:
            raise HTTPException(status_code=502, detail=f"Cinema delete DVR timer error: {exc}") from exc
        return {"ok": True, "server_id": srv["id"], "deleted": clean_id}

    attach_cinema_passthrough_routes(router, state, user_auth)
    attach_streamhub_routes(router, state, get_user)
    router.include_router(build_watch_party_router(state, get_user))
    return router


def register_cinema_routes(router_or_app: Any, state: Any, get_user: Any | None = None) -> APIRouter:
    """Mount Cinema routes onto an APIRouter or FastAPI application and return the mounted router."""
    if get_user is None:

        def _default_get_user(request: Request) -> AuthPrincipal:
            sup_tok = os.getenv("SUPERVISOR_TOKEN", "")
            return require_principal(state.auth.resolve_request(request, supervisor_token=sup_tok))

        resolved_get_user: Any = _default_get_user
    else:
        resolved_get_user = get_user
    cinema_router = build_cinema_router(state, resolved_get_user)
    router_or_app.include_router(cinema_router)
    return cinema_router
