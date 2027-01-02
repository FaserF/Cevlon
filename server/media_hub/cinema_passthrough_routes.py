# SPDX-License-Identifier: GPL-3.0-only
"""Cinema plugin passthrough proxy routes and parallel plugin health probe."""

from __future__ import annotations

import asyncio
from typing import Any

import httpx
from fastapi import APIRouter, HTTPException, Request
from fastapi.responses import Response

from .cinema_watch_party import pick_cinema_server, validate_plugin_subpath
from .jellyfin_auth import jellyfin_auth_headers


def attach_cinema_passthrough_routes(router: APIRouter, state: Any, user_auth: list[Any]) -> None:
    async def _proxy_plugin(prefix: str, subpath: str, request: Request, server_id: str = "") -> Response:
        clean_sub = validate_plugin_subpath(subpath)
        srv = pick_cinema_server(state, server_id)
        if srv is None:
            raise HTTPException(status_code=503, detail="No Cinema server configured.")
        params = [(k, v) for k, v in request.query_params.multi_items() if k != "server_id"]
        headers = jellyfin_auth_headers(srv["api_key"])
        if request.headers.get("content-type"):
            headers["Content-Type"] = request.headers["content-type"]
        body = await request.body() if request.method in ("POST", "PUT", "PATCH") else None
        try:
            async with httpx.AsyncClient(timeout=12.0) as client:
                resp = await client.request(
                    request.method, f"{srv['url']}/{prefix}/{clean_sub}", headers=headers, params=params, content=body
                )
        except httpx.HTTPError as exc:
            raise HTTPException(status_code=502, detail=f"Cinema plugin passthrough error ({prefix}): {exc}") from exc
        return Response(
            content=resp.content,
            status_code=resp.status_code,
            media_type=resp.headers.get("content-type", "application/json"),
        )

    @router.api_route("/AiSearch/{subpath:path}", methods=["GET", "POST", "PUT", "DELETE"], dependencies=user_auth, include_in_schema=False)
    async def passthrough_ai_search(subpath: str, request: Request, server_id: str = "") -> Response:
        return await _proxy_plugin("AiSearch", subpath, request, server_id=server_id)

    @router.api_route("/StreamHub/{subpath:path}", methods=["GET", "POST", "PUT", "DELETE"], dependencies=user_auth, include_in_schema=False)
    async def passthrough_streamhub(subpath: str, request: Request, server_id: str = "") -> Response:
        return await _proxy_plugin("StreamHub", subpath, request, server_id=server_id)

    @router.api_route(
        "/api/youtubePlugin/{subpath:path}", methods=["GET", "POST", "PUT", "DELETE"], dependencies=user_auth, include_in_schema=False
    )
    async def passthrough_youtube_plugin(subpath: str, request: Request, server_id: str = "") -> Response:
        return await _proxy_plugin("api/youtubePlugin", subpath, request, server_id=server_id)

    @router.api_route(
        "/api/embyPlugin/{subpath:path}", methods=["GET", "POST", "PUT", "DELETE"], dependencies=user_auth, include_in_schema=False
    )
    async def passthrough_emby_plugin(subpath: str, request: Request, server_id: str = "") -> Response:
        return await _proxy_plugin("api/embyPlugin", subpath, request, server_id=server_id)

    @router.api_route("/EmbyJellyfin/{subpath:path}", methods=["GET", "POST"], dependencies=user_auth, include_in_schema=False)
    async def passthrough_emby_legacy(subpath: str, request: Request, server_id: str = "") -> Response:
        return await _proxy_plugin("EmbyJellyfin", subpath, request, server_id=server_id)

    @router.api_route("/IssueReporter/{subpath:path}", methods=["GET", "POST"], dependencies=user_auth, include_in_schema=False)
    async def passthrough_issue_reporter(subpath: str, request: Request, server_id: str = "") -> Response:
        return await _proxy_plugin("IssueReporter", subpath, request, server_id=server_id)

    @router.get("/HomeScreen/{subpath:path}", dependencies=user_auth)
    async def passthrough_home_screen_sections(subpath: str, request: Request, server_id: str = "") -> Response:
        return await _proxy_plugin("HomeScreen", subpath, request, server_id=server_id)

    @router.get("/JellyfinEnhanced/public-config", dependencies=user_auth)
    async def passthrough_jellyfin_enhanced_config(request: Request, server_id: str = "") -> Response:
        return await _proxy_plugin("JellyfinEnhanced", "public-config", request, server_id=server_id)

    @router.get("/plugins/health", dependencies=user_auth)
    async def plugins_health(server_id: str = "") -> dict[str, Any]:
        """Probe all FaserF & companion Jellyfin plugins in parallel."""
        from .youtube_jellyfin_adapter import resolve_youtube_backend

        srv = pick_cinema_server(state, server_id)
        yt_backend = resolve_youtube_backend(state)
        if srv is None:
            return {"configured": False, "server_id": None, "youtube_backend": yt_backend, "plugins": {}}

        probes = {
            "streamhub": "/StreamHub/Status",
            "ai_search": "/AiSearch/Health",
            "youtube": "/api/youtubePlugin/status",
            "emby_federation": "/api/embyPlugin/status",
            "issue_reporter": "/IssueReporter/Status",
            "home_screen_sections": "/HomeScreen/Sections",
            "jellyfin_enhanced": "/JellyfinEnhanced/public-config",
        }
        headers = jellyfin_auth_headers(srv["api_key"]) if srv.get("api_key") else {}

        async def _probe_one(client: httpx.AsyncClient, name: str, path: str) -> tuple[str, dict[str, Any]]:
            try:
                resp = await client.get(f"{srv['url']}{path}", headers=headers)
                ok = 200 <= resp.status_code < 300
                data = resp.json() if ok and resp.content and "json" in resp.headers.get("content-type", "") else {}
                return name, {
                    "available": ok,
                    "status_code": resp.status_code,
                    "version": data.get("version") or data.get("Version") if isinstance(data, dict) else None,
                }
            except (httpx.HTTPError, ValueError) as exc:
                return name, {"available": False, "error": str(exc)}

        async with httpx.AsyncClient(timeout=3.0) as client:
            results = await asyncio.gather(*(_probe_one(client, n, p) for n, p in probes.items()))
        return {
            "configured": True,
            "server_id": srv["id"],
            "youtube_backend": yt_backend,
            "plugins": dict(results),
        }
