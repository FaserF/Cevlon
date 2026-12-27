# SPDX-License-Identifier: GPL-3.0-only
"""Lightweight InnerTube fallback resolver for YouTube video and YouTube Music audio."""

from __future__ import annotations

import logging
import re
from typing import Any

import httpx

_LOGGER = logging.getLogger("media_hub.video_innertube")
_PLAYER_URL = "https://www.youtube.com/youtubei/v1/player"
_SEARCH_URL = "https://www.youtube.com/youtubei/v1/search"
_VIDEO_ID_RE = re.compile(r"^[A-Za-z0-9_-]{11}$")

_CLIENT_PROFILES: tuple[dict[str, Any], ...] = (
    {
        "name": "ANDROID_VR",
        "context": {
            "client": {
                "clientName": "ANDROID_VR",
                "clientVersion": "1.60.19",
                "hl": "en",
                "gl": "US",
            }
        },
        "ua": "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
    },
    {
        "name": "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
        "context": {
            "client": {
                "clientName": "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
                "clientVersion": "2.0",
                "hl": "en",
                "gl": "US",
            },
            "thirdParty": {"embedUrl": "https://www.youtube.com/"},
        },
        "ua": "Mozilla/5.0 (SmartHub; SMART-TV; U; Linux/SmartTV) AppleWebKit/531.2+ (KHTML, like Gecko) Safari/531.2+",
    },
)


def _mime_from_raw(raw_mime: str) -> str:
    return raw_mime.split(";", 1)[0].strip() if raw_mime else ""


def _parse_formats(
    streaming: dict[str, Any], *, audio_only: bool, max_height: int
) -> tuple[str, str, list[dict[str, Any]], list[dict[str, Any]]]:
    muxed = streaming.get("formats") or []
    adaptive = streaming.get("adaptiveFormats") or []
    videos: list[dict[str, Any]] = []
    audios: list[dict[str, Any]] = []
    for fmt in [*muxed, *adaptive]:
        if not isinstance(fmt, dict):
            continue
        url = str(fmt.get("url") or "").strip()
        if not url.startswith(("http://", "https://")):
            continue
        mime = _mime_from_raw(str(fmt.get("mimeType") or ""))
        height = int(fmt.get("height") or 0)
        bitrate_kbps = max(0, int(fmt.get("bitrate") or 0) // 1000)
        entry = {
            "url": url,
            "mime_type": mime,
            "height": height,
            "bitrate_kbps": bitrate_kbps,
            "itag": int(fmt.get("itag") or 0),
            "is_muxed": bool(fmt.get("width") and fmt.get("audioQuality")),
            "is_audio_only": mime.startswith("audio/"),
        }
        if entry["is_audio_only"]:
            audios.append(entry)
        else:
            videos.append(entry)
    audios.sort(key=lambda f: f["bitrate_kbps"], reverse=True)
    if audio_only:
        if audios:
            return str(audios[0]["url"]), str(audios[0]["mime_type"]), videos, audios
        return "", "", videos, audios
    hls_url = str(streaming.get("hlsManifestUrl") or "").strip()
    if hls_url.startswith(("http://", "https://")):
        return hls_url, "application/x-mpegURL", videos, audios
    muxed_ok = [v for v in videos if v["is_muxed"] and (v["height"] == 0 or v["height"] <= max_height)]
    if muxed_ok:
        muxed_ok.sort(key=lambda f: (f["height"], f["bitrate_kbps"]), reverse=True)
        return str(muxed_ok[0]["url"]), str(muxed_ok[0]["mime_type"]), videos, audios
    vid_ok = [v for v in videos if v["height"] == 0 or v["height"] <= max_height]
    if vid_ok:
        vid_ok.sort(key=lambda f: (f["height"], f["bitrate_kbps"]), reverse=True)
        return str(vid_ok[0]["url"]), str(vid_ok[0]["mime_type"]), videos, audios
    return "", "", videos, audios


async def resolve_video_innertube(
    video_id: str,
    *,
    audio_only: bool = False,
    max_height: int = 2160,
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any] | None:
    """Resolve YouTube playback URL directly via InnerTube player API without external Piped."""
    clean_id = video_id.strip()
    if not _VIDEO_ID_RE.match(clean_id):
        return None
    owns_client = client is None
    http = client or httpx.AsyncClient(timeout=8.0, follow_redirects=True)
    try:
        for profile in _CLIENT_PROFILES:
            payload = {"videoId": clean_id, "context": profile["context"], "contentCheckOk": True, "racyCheckOk": True}
            try:
                resp = await http.post(_PLAYER_URL, json=payload, headers={"User-Agent": str(profile["ua"])})
                if resp.status_code != 200:
                    continue
                data = resp.json()
                if not isinstance(data, dict):
                    continue
                status = str((data.get("playabilityStatus") or {}).get("status") or "").upper()
                if status and status != "OK":
                    continue
                streaming = data.get("streamingData") or {}
                if not isinstance(streaming, dict):
                    continue
                url, mime, videos, audios = _parse_formats(streaming, audio_only=audio_only, max_height=max_height)
                if not url:
                    continue
                details = data.get("videoDetails") or {}
                length_s = int(details.get("lengthSeconds") or 0)
                return {
                    "video_id": clean_id,
                    "url": url,
                    "mime_type": mime,
                    "headers": {"User-Agent": str(profile["ua"])},
                    "formats": videos,
                    "audio_tracks": audios,
                    "subtitles": [],
                    "chapters": [],
                    "title": str(details.get("title") or "").strip(),
                    "channel_name": str(details.get("author") or "").strip(),
                    "channel_id": str(details.get("channelId") or "").strip(),
                    "duration_ms": max(0, length_s * 1000),
                    "thumbnail_url": f"https://i.ytimg.com/vi/{clean_id}/hqdefault.jpg",
                    "is_live": bool(details.get("isLive", False)),
                    "source": f"innertube_{profile['name'].lower()}",
                }
            except (httpx.HTTPError, ValueError, TypeError) as exc:
                _LOGGER.debug("InnerTube %s failed for %s: %s", profile["name"], clean_id, exc)
    finally:
        if owns_client:
            await http.aclose()
    return None


def _extract_first_video_id(node: Any) -> str:
    if isinstance(node, dict):
        vid = node.get("videoId")
        if isinstance(vid, str) and _VIDEO_ID_RE.match(vid):
            return vid
        for value in node.values():
            found = _extract_first_video_id(value)
            if found:
                return found
    elif isinstance(node, list):
        for item in node:
            found = _extract_first_video_id(item)
            if found:
                return found
    return ""


async def search_audio_innertube(
    query: str,
    *,
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any] | None:
    """Search YouTube via InnerTube and resolve the top matching audio-only stream."""
    q = query.strip()
    if not q:
        return None
    owns_client = client is None
    http = client or httpx.AsyncClient(timeout=8.0, follow_redirects=True)
    try:
        payload = {
            "query": q,
            "context": {"client": {"clientName": "WEB", "clientVersion": "2.20250101.00.00", "hl": "en", "gl": "US"}},
        }
        resp = await http.post(_SEARCH_URL, json=payload)
        if resp.status_code != 200:
            return None
        vid = _extract_first_video_id(resp.json())
        if not vid:
            return None
        return await resolve_video_innertube(vid, audio_only=True, client=http)
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("InnerTube audio search failed for '%s': %s", q, exc)
        return None
    finally:
        if owns_client:
            await http.aclose()
