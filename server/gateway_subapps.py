# SPDX-License-Identifier: GPL-3.0-only
"""Sub-App SPA, manifest, icon, and service-worker routes for the Hub gateway."""

from __future__ import annotations

import asyncio
from pathlib import Path
from typing import Any

from aiohttp import web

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


def register_subapp_routes(
    app: web.Application,
    resolved_static: Path,
    identity: Any,
    get_subapp_yaml_config: Any,
) -> None:
    """Register Sub-App discovery, dynamic PWA manifest/SW/icon, and SPA fallback routes."""
    static_root = resolved_static.resolve()

    def _active_subapp(request: web.Request):
        cfg = load_subapp_config(get_subapp_yaml_config())
        host_hdr = request.headers.get("X-Forwarded-Host") or request.host
        resolved = resolve_subapp_from_host(host_hdr, cfg)
        if resolved is not None:
            return cfg, resolved
        path = request.path or ""
        if path.startswith("/subapps/") and "/api/hassio_ingress/" not in path:
            slug = path.removeprefix("/subapps/").split("/", 1)[0].strip().lower()
            if slug:
                return cfg, find_subapp(slug)
        return cfg, None

    async def handle_subapp_config(request: web.Request) -> web.Response:
        cfg, active = _active_subapp(request)
        payload = build_public_subapp_config(cfg)
        payload["activeSubAppId"] = active.id if active else None
        return web.json_response(payload)

    async def handle_subapp_icon(request: web.Request) -> web.Response:
        app_id = request.match_info.get("app_id", "").strip().lower()
        spec = find_subapp(app_id)
        if spec is None:
            return web.json_response({"error": "unknown_subapp"}, status=404)
        return web.Response(
            text=render_subapp_icon_svg(spec),
            content_type="image/svg+xml",
            headers={"Cache-Control": "public, max-age=86400"},
        )

    async def handle_manifest(request: web.Request) -> web.StreamResponse:
        _, active = _active_subapp(request)
        if active is not None:
            return web.json_response(
                build_subapp_manifest(active),
                content_type="application/manifest+json",
                headers={"Cache-Control": "no-cache"},
            )
        manifest_file = resolved_static / "manifest.webmanifest"
        if manifest_file.is_file():
            return web.FileResponse(manifest_file)
        return web.json_response(
            {"name": identity.display_name, "short_name": identity.short_name, "start_url": "./"},
            content_type="application/manifest+json",
        )

    async def handle_sw(request: web.Request) -> web.StreamResponse:
        _, active = _active_subapp(request)
        if active is not None:
            return web.Response(
                text=render_subapp_sw(active),
                content_type="application/javascript",
                headers={"Cache-Control": "no-cache", "Service-Worker-Allowed": "/"},
            )
        sw_file = resolved_static / "sw.js"
        if sw_file.is_file():
            return web.FileResponse(sw_file)
        return web.Response(text="", content_type="application/javascript")

    async def handle_spa(request: web.Request) -> web.StreamResponse:
        rel = request.match_info.get("tail", "").lstrip("/")
        if rel and rel != "index.html":
            from server.security_utils import safe_resolve_under

            try:
                candidate = safe_resolve_under(static_root, rel)
            except ValueError:
                candidate = None
            if candidate is not None and candidate.is_file():
                return web.FileResponse(candidate)
        index = resolved_static / "index.html"
        if index.is_file():
            cfg, active = _active_subapp(request)
            if active is not None:
                raw_html = await asyncio.to_thread(index.read_text, encoding="utf-8")
                return web.Response(
                    text=inject_subapp_head(raw_html, active, cfg),
                    content_type="text/html",
                    charset="utf-8",
                    headers={"Cache-Control": "no-cache"},
                )
            return web.FileResponse(index)
        return web.json_response(
            {"service": identity.service_id, "canonical_name": identity.slug, "status": "spa_not_built"},
            status=200,
        )

    app.router.add_get("/api/v1/subapps/config", handle_subapp_config)
    app.router.add_get("/subapp-icon/{app_id}.svg", handle_subapp_icon)
    app.router.add_get("/manifest.webmanifest", handle_manifest)
    app.router.add_get("/sw.js", handle_sw)
    app.router.add_get("/", handle_spa)
    app.router.add_get("/{tail:.*}", handle_spa)
