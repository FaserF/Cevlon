# SPDX-License-Identifier: GPL-3.0-only
"""Opt-in Jellyfin YouTube plugin delegation adapter delegating to ``faserf_addon_sdk``."""

from __future__ import annotations

import os
from typing import Any

from faserf_addon_sdk.youtube_plugin_adapter import (
    fetch_plugin_ryd,
    fetch_plugin_search,
    fetch_plugin_sponsorblock,
    fetch_plugin_stream_info,
)
from faserf_addon_sdk.youtube_plugin_adapter import (
    resolve_youtube_backend as _sdk_resolve_backend,
)


def resolve_youtube_backend(state: Any) -> str:
    """Return ``'jellyfin_plugin'`` when explicitly opted in, otherwise ``'builtin'``."""
    opts = getattr(state, "options", {}) or {}
    return _sdk_resolve_backend(opts, os.getenv("YOUTUBE_BACKEND", ""))


def _jellyfin_target(state: Any) -> tuple[str, str]:
    opts = getattr(state, "options", {}) or {}
    url = str(opts.get("jellyfin_url") or os.getenv("JELLYFIN_URL") or os.getenv("JELLYFIN_INTERNAL_URL") or "").strip().rstrip("/")
    key = str(opts.get("jellyfin_api_key") or os.getenv("JELLYFIN_API_KEY") or "").strip()
    return url, key


async def try_plugin_resolve(
    state: Any,
    video_id: str,
    *,
    audio_only: bool = False,
    max_height: int = 2160,
    with_enhancements: bool = True,
) -> dict[str, Any] | None:
    """Delegate stream resolution to ``youtube-jellyfin`` when opted in; return ``None`` to fall back."""
    if resolve_youtube_backend(state) != "jellyfin_plugin":
        return None
    base, key = _jellyfin_target(state)
    info = await fetch_plugin_stream_info(base, key, video_id, audio_only=audio_only, max_height=max_height)
    if info is None:
        return None
    sb = (await fetch_plugin_sponsorblock(base, key, video_id) or []) if with_enhancements else []
    ryd = (await fetch_plugin_ryd(base, key, video_id) or {}) if with_enhancements else {}
    target_url = info["audio_url"] if audio_only else info["hls_url"]
    v_streams = list(info.get("video_streams") or [])
    a_tracks = list(info.get("audio_tracks") or [])
    if audio_only and not a_tracks and target_url:
        a_tracks = [{"url": target_url, "mime_type": "audio/mp4", "format_id": "plugin_audio", "is_default": True}]
    elif not audio_only and not v_streams and target_url:
        v_streams = [{"url": target_url, "mime_type": "application/x-mpegURL", "format_id": "plugin_hls", "height": max_height}]
    return {
        **info,
        "resolved": bool(target_url),
        "video_id": str(info.get("video_id") or video_id),
        "stream_url": target_url,
        "proxy_url": target_url,
        "formats": list(info.get("formats") or v_streams or a_tracks),
        "video_streams": v_streams,
        "audio_tracks": a_tracks,
        "duration_ms": int(info.get("duration_ms") or 0),
        "subtitles": list(info.get("subtitles") or []),
        "headers": dict(info.get("headers") or {}),
        "sponsorblock": sb,
        "ryd": ryd,
        "backend": "jellyfin_plugin",
    }


async def try_plugin_search(state: Any, query: str, *, limit: int = 20) -> list[dict[str, Any]] | None:
    """Delegate YouTube search to ``youtube-jellyfin`` when opted in; return ``None`` to fall back."""
    if resolve_youtube_backend(state) != "jellyfin_plugin":
        return None
    base, key = _jellyfin_target(state)
    items = await fetch_plugin_search(base, key, query, limit=limit)
    if items is None:
        return None
    return [{**item, "backend": "jellyfin_plugin"} for item in items]
