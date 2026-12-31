# SPDX-License-Identifier: GPL-3.0-only
"""FastAPI routes for bundled JS plugin hook and facet dispatch (`/api/v1/plugins/*`)."""

from __future__ import annotations

import asyncio
from collections.abc import Callable
from typing import Any

from fastapi import APIRouter, HTTPException

from .plugin_hub_bridge import _options_with_secrets, get_plugin_js_registry


def register_js_plugin_routes(
    router: APIRouter,
    user_auth: list[Any],
    get_hub: Callable[[], Any],
) -> None:
    """Attach `/api/v1/plugins/{slug}/hooks/{hook}` and `/api/v1/plugins/facets/{facet}`."""

    @router.post("/api/v1/plugins/{slug}/hooks/{hook}", dependencies=user_auth)
    async def invoke_plugin_js_hook(
        slug: str,
        hook: str,
        body: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        clean = slug.strip().lower()
        js_reg = get_plugin_js_registry()
        if js_reg.get(clean) is None:
            raise HTTPException(status_code=404, detail=f"js_plugin_not_found: {clean}")
        opts = _options_with_secrets(get_hub(), clean)
        res = await asyncio.to_thread(js_reg.invoke_hook, clean, hook, dict(body or {}), opts)
        if not res.get("ok"):
            raise HTTPException(status_code=400, detail=str(res.get("error") or "hook_failed"))
        return res

    @router.post("/api/v1/plugins/facets/{facet}", dependencies=user_auth)
    async def dispatch_plugin_facet(
        facet: str,
        body: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        payload = dict(body or {})
        operation = str(payload.pop("operation", "") or "").strip() or None
        target_slug = str(payload.pop("slug", "") or "").strip().lower() or None
        hub = get_hub()
        js_reg = get_plugin_js_registry()
        res = await asyncio.to_thread(
            js_reg.dispatch_facet,
            facet,
            operation=operation,
            payload=payload,
            slug=target_slug,
            options_provider=lambda s: _options_with_secrets(hub, s),
        )
        if not res.get("ok"):
            raise HTTPException(status_code=400, detail=str(res.get("error") or "facet_dispatch_failed"))
        return res
