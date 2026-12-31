# SPDX-License-Identifier: GPL-3.0-only
"""REST routes for CSV (Exportify), JSON playlist portability, and duplicate-aware merge planning."""

from __future__ import annotations

import json
from typing import Any

from fastapi import APIRouter, Depends, HTTPException
from fastapi.responses import PlainTextResponse
from pydantic import BaseModel

from .playlist_portability import (
    export_exportify_csv,
    export_playlist_json,
    parse_exportify_csv,
    parse_playlist_json,
    plan_playlist_merge,
)


class PlaylistExportRequest(BaseModel):
    name: str = "playlist"
    tracks: list[dict[str, Any]] = []


class PlaylistTextImportRequest(BaseModel):
    content: str


class PlaylistMergePlanRequest(BaseModel):
    existing_ids: list[str] = []
    incoming_ids: list[str] = []


def _safe_filename(raw: str) -> str:
    return "".join(c if c.isalnum() or c in " -_" else "_" for c in (raw or "")).strip() or "playlist"


def build_music_portability_router(_state: Any, get_user: Any) -> APIRouter:
    """Build playlist CSV/JSON portability and merge-plan endpoints."""
    router = APIRouter()
    user_auth = [Depends(get_user)]

    @router.post("/api/v1/playlists/csv/export", dependencies=user_auth)
    async def export_playlist_csv_route(req: PlaylistExportRequest) -> PlainTextResponse:
        csv_text = export_exportify_csv(req.tracks)
        safe = _safe_filename(req.name)
        return PlainTextResponse(
            csv_text,
            media_type="text/csv; charset=utf-8",
            headers={"content-disposition": f'attachment; filename="{safe}.csv"'},
        )

    @router.post("/api/v1/playlists/csv/import", dependencies=user_auth)
    async def import_playlist_csv_route(req: PlaylistTextImportRequest) -> dict[str, Any]:
        tracks = parse_exportify_csv(req.content)
        skipped = max(0, len([ln for ln in (req.content or "").splitlines()[1:] if ln.strip()]) - len(tracks))
        return {"ok": True, "count": len(tracks), "skipped": skipped, "tracks": tracks}

    @router.post("/api/v1/playlists/json/export", dependencies=user_auth)
    async def export_playlist_json_route(req: PlaylistExportRequest) -> dict[str, Any]:
        return export_playlist_json(req.name, req.tracks)

    @router.post("/api/v1/playlists/json/import", dependencies=user_auth)
    async def import_playlist_json_route(req: PlaylistTextImportRequest) -> dict[str, Any]:
        try:
            name, tracks = parse_playlist_json(req.content)
        except (ValueError, json.JSONDecodeError) as exc:
            raise HTTPException(status_code=400, detail=f"Invalid playlist JSON: {exc}") from exc
        return {"ok": True, "name": name, "count": len(tracks), "tracks": tracks}

    @router.post("/api/v1/playlists/merge/plan", dependencies=user_auth)
    async def playlist_merge_plan_route(req: PlaylistMergePlanRequest) -> dict[str, Any]:
        return {"ok": True, **plan_playlist_merge(req.existing_ids, req.incoming_ids)}

    return router
