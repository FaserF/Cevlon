# SPDX-License-Identifier: GPL-3.0-only
"""Clear-stream podcast download validation policy (Content-Type, magic bytes, size floor, DRM refusal)."""

from __future__ import annotations

import logging
from typing import Any
from urllib.parse import urljoin, urlparse

import httpx
from fastapi import APIRouter, Depends, Query
from server.security_utils import validate_outbound_url

from .stream_helpers import assert_safe_public_url

_LOGGER = logging.getLogger("media_hub.podcast_download_policy")

MIN_EPISODE_BYTES = 100_000
_MAX_REDIRECTS = 3

_CLEAR_AUDIO_CT_PREFIXES = ("audio/", "application/ogg")
_CLEAR_AUDIO_CTS = frozenset({"application/mp4", "application/octet-stream", "binary/octet-stream"})
_REJECT_CT_TOKENS = ("html", "xml", "json", "text/", "mpegurl", "dash+xml")
_DRM_TOKENS = ("widevine", "fairplay", "playready", "drm", "clearkey", ".wvm", ".mpd", ".ism/manifest", "exclusive")


def is_drm_indicator(url: str, content_type: str = "", extra: str = "") -> bool:
    haystack = f"{url} {content_type} {extra}".lower()
    return any(tok in haystack for tok in _DRM_TOKENS)


def is_clear_audio_content_type(content_type: str) -> bool:
    base = (content_type or "").split(";", 1)[0].strip().lower()
    if not base:
        return True
    if any(tok in base for tok in _REJECT_CT_TOKENS):
        return False
    return base.startswith(_CLEAR_AUDIO_CT_PREFIXES) or base in _CLEAR_AUDIO_CTS


def matches_audio_magic(header_bytes: bytes) -> bool:
    """Validate common clear-audio container/frame signatures."""
    if len(header_bytes) < 4:
        return False
    # MP3 ID3v2 header or MPEG ADTS/frame sync
    if header_bytes[:3] == b"ID3":
        return True
    if header_bytes[0] == 0xFF and (header_bytes[1] & 0xE0) == 0xE0:
        return True
    # MP4 / M4A ftyp box at offset 4
    if len(header_bytes) >= 8 and header_bytes[4:8] == b"ftyp":
        return True
    # OGG, WAV/RIFF, FLAC
    if header_bytes[:4] in (b"OggS", b"RIFF", b"fLaC"):
        return True
    return False


def validate_clear_stream_url(url: str) -> tuple[bool, str]:
    raw = (url or "").strip()
    if not raw:
        return False, "empty_url"
    try:
        parsed = urlparse(raw)
    except ValueError:
        return False, "invalid_url"
    if parsed.scheme.lower() != "https" or not parsed.hostname:
        return False, "https_required"
    if is_drm_indicator(raw):
        return False, "drm_or_protected_stream"
    return True, "ok"


async def _probe_episode_stream(episode_url: str) -> dict[str, Any]:
    ok, reason = validate_clear_stream_url(episode_url)
    if not ok:
        return {"downloadable": False, "reason": reason, "content_type": "", "content_length": 0}
    if not await assert_safe_public_url(episode_url):
        return {"downloadable": False, "reason": "unsafe_url", "content_type": "", "content_length": 0}

    try:
        current_url = validate_outbound_url(episode_url, allow_private=False, allowed_schemes=("https",))
    except ValueError:
        return {"downloadable": False, "reason": "unsafe_url", "content_type": "", "content_length": 0}
    async with httpx.AsyncClient(timeout=8.0, follow_redirects=False) as client:
        for _ in range(_MAX_REDIRECTS + 1):
            try:
                safe_url = validate_outbound_url(current_url, allow_private=False, allowed_schemes=("https",))
            except ValueError:
                return {"downloadable": False, "reason": "unsafe_redirect", "content_type": "", "content_length": 0}
            resp = await client.get(safe_url, headers={"Range": "bytes=0-63"})
            if resp.status_code in (301, 302, 303, 307, 308):
                loc = (resp.headers.get("location") or "").strip()
                if not loc:
                    return {"downloadable": False, "reason": "broken_redirect", "content_type": "", "content_length": 0}
                next_url = urljoin(safe_url, loc)
                ok_next, reason_next = validate_clear_stream_url(next_url)
                if not ok_next or not await assert_safe_public_url(next_url):
                    return {
                        "downloadable": False,
                        "reason": reason_next if not ok_next else "unsafe_redirect",
                        "content_type": "",
                        "content_length": 0,
                    }
                current_url = next_url
                continue

            if resp.status_code not in (200, 206):
                return {
                    "downloadable": False,
                    "reason": f"http_{resp.status_code}",
                    "content_type": resp.headers.get("content-type", ""),
                    "content_length": 0,
                }
            ct = resp.headers.get("content-type", "")
            if is_drm_indicator(current_url, ct):
                return {"downloadable": False, "reason": "drm_or_protected_stream", "content_type": ct, "content_length": 0}
            if not is_clear_audio_content_type(ct):
                return {"downloadable": False, "reason": "unsupported_content_type", "content_type": ct, "content_length": 0}
            total_len = 0
            cr = resp.headers.get("content-range", "")
            if "/" in cr:
                tail = cr.rsplit("/", 1)[-1].strip()
                if tail.isdigit():
                    total_len = int(tail)
            elif resp.headers.get("content-length", "").isdigit():
                total_len = int(resp.headers["content-length"])
            if total_len and total_len < MIN_EPISODE_BYTES:
                return {"downloadable": False, "reason": "file_too_small", "content_type": ct, "content_length": total_len}
            head = resp.content[:64]
            if not matches_audio_magic(head):
                return {"downloadable": False, "reason": "invalid_audio_magic", "content_type": ct, "content_length": total_len}
            accept_ranges = "bytes" in (resp.headers.get("accept-ranges") or "").lower() or resp.status_code == 206
            return {
                "downloadable": True,
                "reason": "ok",
                "content_type": ct,
                "content_length": total_len,
                "supports_range": accept_ranges,
                "resolved_url": current_url,
                "min_bytes": MIN_EPISODE_BYTES,
            }
    return {"downloadable": False, "reason": "too_many_redirects", "content_type": "", "content_length": 0}


def build_podcast_download_policy_router(get_user: Any) -> APIRouter:
    """Expose clear-stream podcast download preflight endpoint."""
    router = APIRouter()
    user_auth = [Depends(get_user)]

    @router.get("/api/v1/podcasts/download-info", dependencies=user_auth)
    async def get_podcast_download_info(episode_url: str = Query(..., min_length=1, max_length=2048)) -> dict[str, Any]:
        try:
            return await _probe_episode_stream(episode_url)
        except httpx.HTTPError as exc:
            _LOGGER.debug("Podcast download probe failed: %s", exc)
            return {"downloadable": False, "reason": "network_error", "content_type": "", "content_length": 0}

    return router
