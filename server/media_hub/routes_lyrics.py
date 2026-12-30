# SPDX-License-Identifier: GPL-3.0-only
"""Lyrics REST routes: live LRCLIB/NetEase fetch, search, ±ms offset persistence, LRC import/export."""

from __future__ import annotations

import time
from collections import OrderedDict
from typing import Any

from fastapi import APIRouter, Depends, HTTPException
from fastapi.responses import PlainTextResponse
from pydantic import BaseModel

from .lyrics_aggregator import fetch_and_select_lyrics
from .lyrics_sources import export_lrc, lrclib_search, parse_lrc

_LYRICS_CACHE_MAX = 256
_LYRICS_CACHE_TTL_S = 86_400.0
_lyrics_ttl_cache: OrderedDict[str, tuple[float, dict[str, Any]]] = OrderedDict()


def _lyrics_cache_key(title: str, artist: str, track_id: str) -> str:
    return f"{artist.strip().lower()}|{title.strip().lower()}|{track_id.strip().lower()}"


def _lyrics_cache_get(key: str) -> dict[str, Any] | None:
    hit = _lyrics_ttl_cache.get(key)
    if hit is None:
        return None
    ts, payload = hit
    if (time.monotonic() - ts) > _LYRICS_CACHE_TTL_S:
        _lyrics_ttl_cache.pop(key, None)
        return None
    _lyrics_ttl_cache.move_to_end(key)
    return dict(payload)


def _lyrics_cache_put(key: str, payload: dict[str, Any]) -> None:
    if not (payload.get("lines") or payload.get("plain")):
        return
    _lyrics_ttl_cache[key] = (time.monotonic(), dict(payload))
    _lyrics_ttl_cache.move_to_end(key)
    while len(_lyrics_ttl_cache) > _LYRICS_CACHE_MAX:
        _lyrics_ttl_cache.popitem(last=False)


class LyricsOffsetRequest(BaseModel):
    track_id: str
    offset_ms: int


class LyricsImportRequest(BaseModel):
    track_id: str
    lrc: str


def build_lyrics_router(state: Any, get_user: Any) -> APIRouter:
    router = APIRouter(prefix="/api/v1/lyrics", tags=["lyrics"])
    user_auth = [Depends(get_user)]

    @router.get("", dependencies=user_auth)
    async def get_lyrics(
        title: str = "",
        artist: str = "",
        duration_s: float = 0.0,
        track_id: str = "",
    ) -> dict[str, Any]:
        tid = (track_id or f"{artist}:{title}").strip()
        if not title.strip() and not tid:
            return {"track_id": tid, "provider": "none", "source": "none", "offset_ms": 0, "lines": [], "plain": ""}
        ckey = _lyrics_cache_key(title, artist, tid)
        cached = _lyrics_cache_get(ckey)
        if cached is not None:
            return {**cached, "cached": True}
        bundle = await fetch_and_select_lyrics(
            track_id=tid,
            title=title,
            artist=artist,
            duration_s=duration_s,
            offset_store=state.lyrics_offsets,
        )
        data = bundle.to_dict()
        _lyrics_cache_put(ckey, data)
        return data

    @router.get("/search", dependencies=user_auth)
    async def search_lyrics(q: str = "") -> dict[str, Any]:
        if not q.strip():
            return {"query": q, "results": []}
        hits = await lrclib_search(q.strip())
        return {"query": q, "results": hits}

    @router.post("/offset", dependencies=user_auth)
    async def set_lyrics_offset(req: LyricsOffsetRequest) -> dict[str, Any]:
        tid = req.track_id.strip()
        if not tid:
            raise HTTPException(status_code=400, detail="track_id is required")
        saved = state.lyrics_offsets.set_offset(tid, req.offset_ms)
        if hasattr(state, "sync_revision"):
            state.sync_revision.bump("lyrics_offset")
        return {"ok": True, "track_id": tid, "offset_ms": saved}

    @router.post("/import", dependencies=user_auth)
    async def import_lyrics_lrc(req: LyricsImportRequest) -> dict[str, Any]:
        tid = req.track_id.strip()
        if not tid or not req.lrc.strip():
            raise HTTPException(status_code=400, detail="track_id and lrc content are required")
        parsed = parse_lrc(req.lrc)
        if not parsed:
            raise HTTPException(status_code=400, detail="No valid LRC timestamp lines found")
        state.lyrics_offsets.set_custom_lrc(tid, req.lrc)
        if hasattr(state, "sync_revision"):
            state.sync_revision.bump("lyrics_import")
        return {"ok": True, "track_id": tid, "line_count": len(parsed), "lines": parsed}

    @router.get("/export", dependencies=user_auth)
    async def export_lyrics_lrc(
        title: str = "",
        artist: str = "",
        duration_s: float = 0.0,
        track_id: str = "",
    ) -> PlainTextResponse:
        tid = (track_id or f"{artist}:{title}").strip()
        bundle = await fetch_and_select_lyrics(
            track_id=tid,
            title=title,
            artist=artist,
            duration_s=duration_s,
            offset_store=state.lyrics_offsets,
        )
        raw_lines = [{"start_ms": ln.start_ms, "original": ln.original} for ln in bundle.lines]
        lrc_text = export_lrc(raw_lines, title=title, artist=artist, offset_ms=bundle.offset_ms)
        safe_name = "".join(c if c.isalnum() or c in " -_" else "_" for c in (title or "lyrics")).strip() or "lyrics"
        return PlainTextResponse(
            lrc_text,
            media_type="text/plain; charset=utf-8",
            headers={"content-disposition": f'attachment; filename="{safe_name}.lrc"'},
        )

    return router
