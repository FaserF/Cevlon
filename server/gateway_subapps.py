# SPDX-License-Identifier: GPL-3.0-only
"""Sub-App SPA, manifest, icon, and service-worker routes for the unified FastAPI app."""

from __future__ import annotations

import asyncio
import os
from pathlib import Path
from typing import Any

from fastapi import APIRouter, FastAPI, Request
from fastapi.responses import FileResponse, HTMLResponse, JSONResponse, Response

from server.subapps import (
    build_public_subapp_config,
    build_subapp_manifest,
    find_subapp,
    inject_subapp_head,
    load_subapp_config,
    render_subapp_icon_svg,
    render_subapp_sw,
    resolve_subapp_from_host,
)


def _resolve_static_candidate(static_root: Path, norm_rel: str) -> str | None:
    base_abs = os.path.normpath(os.path.realpath(os.fspath(static_root)))
    candidate_abs = os.path.normpath(os.path.realpath(os.path.join(base_abs, norm_rel)))
    if candidate_abs.startswith(base_abs + os.sep) and os.path.isfile(candidate_abs):
        return candidate_abs
    return None


def register_subapp_routes(
    app: FastAPI,
    resolved_static: Path,
    identity: Any,
    get_subapp_yaml_config: Any,
) -> None:
    """Register Sub-App discovery, dynamic PWA manifest/SW/icon, and SPA fallback routes."""
    static_root = resolved_static.resolve()
    router = APIRouter()

    def _active_subapp(request: Request) -> tuple[Any, Any]:
        cfg = load_subapp_config(get_subapp_yaml_config())
        host_hdr = request.headers.get("x-forwarded-host") or request.headers.get("host") or ""
        resolved = resolve_subapp_from_host(host_hdr, cfg)
        if resolved is not None:
            return cfg, resolved
        path = request.url.path or ""
        if path.startswith("/subapps/") and "/api/hassio_ingress/" not in path:
            slug = path.removeprefix("/subapps/").split("/", 1)[0].strip().lower()
            if slug:
                return cfg, find_subapp(slug)
        return cfg, None

    @router.get("/api/v1/subapps/config")
    async def handle_subapp_config(request: Request) -> Response:
        cfg, active = _active_subapp(request)
        payload = build_public_subapp_config(cfg)
        payload["activeSubAppId"] = active.id if active else None
        return JSONResponse(payload)

    @router.get("/subapp-icon/{app_id}.svg")
    async def handle_subapp_icon(app_id: str) -> Response:
        spec = find_subapp(app_id.strip().lower())
        if spec is None:
            return JSONResponse({"error": "unknown_subapp"}, status_code=404)
        return Response(
            content=render_subapp_icon_svg(spec),
            media_type="image/svg+xml",
            headers={"Cache-Control": "public, max-age=86400"},
        )

    @router.get("/manifest.webmanifest")
    async def handle_manifest(request: Request) -> Response:
        _, active = _active_subapp(request)
        if active is not None:
            return JSONResponse(
                build_subapp_manifest(active),
                media_type="application/manifest+json",
                headers={"Cache-Control": "no-cache"},
            )
        manifest_file = resolved_static / "manifest.webmanifest"
        if manifest_file.is_file():
            return FileResponse(str(manifest_file))
        return JSONResponse(
            {"name": identity.display_name, "short_name": identity.short_name, "start_url": "./"},
            media_type="application/manifest+json",
        )

    @router.get("/sw.js")
    async def handle_sw(request: Request) -> Response:
        _, active = _active_subapp(request)
        if active is not None:
            return Response(
                content=render_subapp_sw(active),
                media_type="application/javascript",
                headers={"Cache-Control": "no-cache", "Service-Worker-Allowed": "/"},
            )
        sw_file = resolved_static / "sw.js"
        if sw_file.is_file():
            return FileResponse(str(sw_file))
        return Response(content="", media_type="application/javascript")

    async def _serve_spa(request: Request, tail: str = "") -> Response:
        rel = tail.lstrip("/")
        if rel == "api" or rel.startswith("api/"):
            return JSONResponse({"error": "not_found"}, status_code=404)
        if rel and rel != "index.html":
            norm_rel = rel.replace("\\", "/")
            if "\x00" in norm_rel or os.path.isabs(norm_rel) or ".." in norm_rel.split("/"):
                return JSONResponse({"error": "not_found"}, status_code=404)
            candidate_abs = await asyncio.to_thread(_resolve_static_candidate, static_root, norm_rel)
            if candidate_abs is not None:
                return FileResponse(candidate_abs)
        index = resolved_static / "index.html"
        if index.is_file():
            cfg, active = _active_subapp(request)
            if active is not None:
                raw_html = await asyncio.to_thread(index.read_text, encoding="utf-8")
                return HTMLResponse(
                    content=inject_subapp_head(raw_html, active, cfg),
                    headers={"Cache-Control": "no-cache"},
                )
            return FileResponse(str(index))
        return JSONResponse(
            {"service": identity.service_id, "canonical_name": identity.slug, "status": "spa_not_built"},
            status_code=200,
        )

    @router.get("/")
    async def handle_root(request: Request) -> Response:
        return await _serve_spa(request, "")

    @router.get("/{tail:path}")
    async def handle_spa(request: Request, tail: str) -> Response:
        return await _serve_spa(request, tail)

    app.include_router(router)
