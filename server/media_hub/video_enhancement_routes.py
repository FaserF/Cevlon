# SPDX-License-Identifier: GPL-3.0-only
"""Video enhancement routes (DeArrow, RYD, SponsorBlock, comments, and sidecar health)."""

from __future__ import annotations

from typing import Any

import httpx
from fastapi import APIRouter, HTTPException, Query

from .sponsorblock import ALL_SPONSORBLOCK_CATEGORIES
from .video_enhancements import (
    fetch_comments,
    fetch_dearrow,
    fetch_ryd,
    fetch_sponsor_segments,
    load_signed_runtime_config,
)
from .video_proxy_helpers import extract_video_id, normalize_comments
from .video_ytdlp_resolver import get_pot_base_url, is_ytdlp_available


def attach_video_enhancement_routes(router: APIRouter, state: Any, user_auth: list[Any], piped_bases_fn: Any) -> None:
    _piped_bases = piped_bases_fn

    @router.get("/dearrow", dependencies=user_auth)
    async def video_dearrow(id: str = Query(..., min_length=1)) -> dict[str, Any]:
        vid = extract_video_id(id)
        if not vid:
            raise HTTPException(status_code=400, detail="Invalid video identifier")
        async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
            return await fetch_dearrow(client, vid)

    @router.get("/ryd", dependencies=user_auth)
    async def video_ryd(id: str = Query(..., min_length=1)) -> dict[str, Any]:
        vid = extract_video_id(id)
        if not vid:
            raise HTTPException(status_code=400, detail="Invalid video identifier")
        async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
            return await fetch_ryd(client, vid)

    @router.get("/sponsorblock", dependencies=user_auth)
    async def video_sponsorblock(id: str = Query(..., min_length=1)) -> dict[str, Any]:
        vid = extract_video_id(id)
        if not vid:
            raise HTTPException(status_code=400, detail="Invalid video identifier")
        async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
            segments = await fetch_sponsor_segments(client, vid)
        return {"video_id": vid, "categories": list(ALL_SPONSORBLOCK_CATEGORIES), "segments": segments}

    async def _comments_core(
        raw_id: str, *, limit: int, sort: str, continuation: str, include_replies: bool
    ) -> dict[str, Any]:
        vid = extract_video_id(raw_id)
        if not vid:
            raise HTTPException(status_code=400, detail="Invalid video identifier")
        raw = await fetch_comments(vid, limit=limit, piped_bases=_piped_bases(state))
        comments = normalize_comments(list(raw.get("comments") or []), sort=sort, include_replies=include_replies)
        nextpage = raw.get("nextpage") or ""
        return {
            "video_id": vid,
            "source": str(raw.get("source") or "none"),
            "sort": sort.strip().lower() or "top",
            "comments": comments,
            "nextpage": nextpage or None,
            "continuation": str(nextpage or continuation or ""),
        }

    @router.get("/comments", dependencies=user_auth)
    async def video_comments_query(
        id: str = Query(..., min_length=1),
        limit: int = Query(25, ge=1, le=100),
        sort: str = Query("top"),
        continuation: str = Query(""),
        include_replies: bool = Query(False),
    ) -> dict[str, Any]:
        return await _comments_core(
            id, limit=limit, sort=sort, continuation=continuation, include_replies=include_replies
        )

    @router.get("/comments/{video_id}", dependencies=user_auth)
    async def video_comments_path(
        video_id: str,
        limit: int = Query(25, ge=1, le=100),
        sort: str = Query("top"),
        continuation: str = Query(""),
        include_replies: bool = Query(False),
    ) -> dict[str, Any]:
        return await _comments_core(
            video_id, limit=limit, sort=sort, continuation=continuation, include_replies=include_replies
        )

    @router.get("/health", dependencies=user_auth)
    async def video_health() -> dict[str, Any]:
        cfg, sha256 = load_signed_runtime_config()
        pot_url = get_pot_base_url(str(state.options.get("bgutil_pot_base_url") or ""))
        sidecar_ok = is_ytdlp_available()
        return {
            "ok": True,
            "sidecar_available": sidecar_ok,
            "sidecar_ok": sidecar_ok,
            "engine": "ytdlp" if sidecar_ok else "piped",
            "version": str(cfg.get("version") or ""),
            "pot_provider_configured": bool(pot_url),
            "config_version": str(cfg.get("version") or ""),
            "config_sha256": sha256,
            "piped_bases": _piped_bases(state),
            "sponsorblock_categories": list(ALL_SPONSORBLOCK_CATEGORIES),
        }
