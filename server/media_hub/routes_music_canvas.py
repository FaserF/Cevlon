# SPDX-License-Identifier: GPL-3.0-only
"""Cached looping Canvas video lookup endpoint with strict HTTPS/public-IP validation."""

from __future__ import annotations

import logging
import time
from collections import OrderedDict
from typing import Any
from urllib.parse import urlparse

from fastapi import APIRouter, Depends, Query

from .stream_helpers import assert_safe_public_url

_LOGGER = logging.getLogger("media_hub.music_canvas")

HIT_TTL_SEC = 24 * 3600.0
MISS_TTL_SEC = 3600.0
MAX_CACHE_ENTRIES = 512


class CanvasLookupCache:
    """Bounded in-memory TTL cache for Canvas lookups (24h hit / 1h miss)."""

    def __init__(self, max_entries: int = MAX_CACHE_ENTRIES) -> None:
        self._max_entries = max(1, max_entries)
        self._entries: OrderedDict[str, tuple[float, dict[str, Any]]] = OrderedDict()

    def get(self, key: str, now: float | None = None) -> dict[str, Any] | None:
        ts = time.monotonic() if now is None else now
        item = self._entries.get(key)
        if not item:
            return None
        expires_at, payload = item
        if ts >= expires_at:
            self._entries.pop(key, None)
            return None
        self._entries.move_to_end(key)
        return dict(payload)

    def put(self, key: str, payload: dict[str, Any], now: float | None = None) -> None:
        ts = time.monotonic() if now is None else now
        ttl = HIT_TTL_SEC if payload.get("found") else MISS_TTL_SEC
        self._entries[key] = (ts + ttl, dict(payload))
        self._entries.move_to_end(key)
        while len(self._entries) > self._max_entries:
            self._entries.popitem(last=False)


def _is_valid_canvas_scheme(raw_url: str) -> bool:
    try:
        parsed = urlparse((raw_url or "").strip())
    except ValueError:
        return False
    return parsed.scheme.lower() == "https" and bool(parsed.hostname)


def _infer_mime_type(url: str, hint: str = "") -> str:
    if hint and "/" in hint:
        return hint.split(";", 1)[0].strip().lower()
    path = (urlparse(url).path or "").lower()
    if path.endswith(".webm"):
        return "video/webm"
    if path.endswith(".m3u8"):
        return "application/x-mpegURL"
    return "video/mp4"


async def _resolve_via_extensions(
    state: Any,
    *,
    track_id: str,
    title: str,
    artist: str,
    provider: str,
) -> dict[str, Any] | None:
    ext_mgr = getattr(state, "extensions", None)
    if ext_mgr is None:
        return None
    exts = getattr(ext_mgr, "extensions", {}) or {}
    if not isinstance(exts, dict):
        return None
    for ext_id, ext in exts.items():
        if not getattr(ext, "enabled", False):
            continue
        manifest = getattr(ext, "manifest", None)
        caps = set(getattr(manifest, "capabilities", []) or [])
        if "canvas" not in caps and "music_canvas" not in caps:
            continue
        invoker = getattr(ext_mgr, "invoke", None) or getattr(ext_mgr, "call", None)
        if not callable(invoker):
            continue
        try:
            res = await invoker(
                ext_id,
                "get_canvas",
                {"track_id": track_id, "title": title, "artist": artist, "provider": provider},
            )
        except Exception as exc:  # noqa: BLE001
            _LOGGER.debug("Canvas hook failed for %s: %s", ext_id, exc)
            continue
        if isinstance(res, dict) and str(res.get("canvas_url") or res.get("url") or "").strip():
            return {
                "canvas_url": str(res.get("canvas_url") or res.get("url")).strip(),
                "mime_type": str(res.get("mime_type") or ""),
                "source": str(res.get("source") or ext_id),
            }
    return None


def build_music_canvas_router(state: Any, get_user: Any) -> APIRouter:
    """Build `/api/v1/music/canvas` endpoint backed by bounded TTL cache and extension hooks."""
    router = APIRouter()
    user_auth = [Depends(get_user)]
    cache = CanvasLookupCache()

    @router.get("/api/v1/music/canvas", dependencies=user_auth)
    async def get_music_canvas(
        track_id: str = Query("", max_length=256),
        title: str = Query("", max_length=256),
        artist: str = Query("", max_length=256),
        provider: str = Query("", max_length=64),
    ) -> dict[str, Any]:
        cache_key = f"{provider.strip().lower()}|{track_id.strip()}|{artist.strip().lower()}|{title.strip().lower()}"
        if not cache_key.replace("|", ""):
            return {"found": False, "canvas_url": "", "mime_type": "", "source": "", "cached": False}
        cached = cache.get(cache_key)
        if cached is not None:
            return {**cached, "cached": True}

        found_payload = {"found": False, "canvas_url": "", "mime_type": "", "source": ""}
        resolved = await _resolve_via_extensions(
            state,
            track_id=track_id.strip(),
            title=title.strip(),
            artist=artist.strip(),
            provider=provider.strip(),
        )
        if resolved:
            candidate_url = resolved["canvas_url"]
            if _is_valid_canvas_scheme(candidate_url) and await assert_safe_public_url(candidate_url):
                found_payload = {
                    "found": True,
                    "canvas_url": candidate_url,
                    "mime_type": _infer_mime_type(candidate_url, resolved.get("mime_type", "")),
                    "source": resolved.get("source") or "extension",
                }
            else:
                _LOGGER.warning("Rejected unsafe canvas URL for key=%s", cache_key)

        cache.put(cache_key, found_payload)
        return {**found_payload, "cached": False}

    return router
