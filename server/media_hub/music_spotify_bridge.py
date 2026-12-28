# SPDX-License-Identifier: GPL-3.0-only
"""Spotify track normalization (API + zero-auth oEmbed) and built-in Music fallback waterfall."""

from __future__ import annotations

import logging
import os
import re
from typing import Any
from urllib.parse import quote, urlencode

import httpx

from .cinema_watch_party import configured_cinema_servers, resolve_cinema_user_id
from .jellyfin_auth import jellyfin_auth_headers
from .video_innertube_fallback import resolve_video_innertube, search_audio_innertube
from .video_ytdlp_resolver import resolve_video_ytdlp

_LOGGER = logging.getLogger("media_hub.music_spotify_bridge")
_SPOTIFY_ID_RE = re.compile(r"(?:spotify:track:|open\.spotify\.com/(?:intl-[a-z]{2}/)?track/)([A-Za-z0-9]{22})")
_BARE_SPOTIFY_ID_RE = re.compile(r"^[A-Za-z0-9]{22}$")
_YT_VIDEO_ID_RE = re.compile(r"^[A-Za-z0-9_-]{11}$")


def extract_spotify_track_id(raw: str, *, allow_bare: bool = False) -> str:
    """Return 22-char Spotify track ID when input is a Spotify URI, URL, or (if allow_bare) raw ID."""
    clean = raw.strip()
    match = _SPOTIFY_ID_RE.search(clean)
    if match:
        return match.group(1)
    if allow_bare and _BARE_SPOTIFY_ID_RE.match(clean):
        return clean
    return ""


def is_spotify_ref(track: dict[str, Any]) -> bool:
    """Return True if track metadata points at a Spotify URI, URL, or provider."""
    if str(track.get("source") or track.get("provider") or "").strip().lower() == "spotify":
        return True
    for key in ("uri", "url", "id", "track_id", "spotify_url"):
        val = str(track.get(key) or "")
        if extract_spotify_track_id(val):
            return True
    return False


async def normalize_spotify_track(
    track: dict[str, Any],
    *,
    client: httpx.AsyncClient | None = None,
) -> dict[str, Any]:
    """Enrich Spotify track refs with title/artist via Spotify oEmbed fallback when missing."""
    title = str(track.get("title") or "").strip()
    artist = str(track.get("artist") or "").strip()
    if title and artist:
        return track
    sp_id = ""
    allow_bare = str(track.get("source") or track.get("provider") or "").strip().lower() == "spotify"
    for key in ("uri", "url", "id", "track_id", "spotify_url"):
        sp_id = extract_spotify_track_id(str(track.get(key) or ""), allow_bare=allow_bare)
        if sp_id:
            break
    if not sp_id:
        return track
    owns_client = client is None
    http = client or httpx.AsyncClient(timeout=6.0, follow_redirects=True)
    try:
        oembed_url = f"https://open.spotify.com/oembed?url={quote(f'https://open.spotify.com/track/{sp_id}', safe='')}"
        resp = await http.get(oembed_url)
        if resp.status_code == 200:
            data = resp.json()
            if isinstance(data, dict):
                raw_title = str(data.get("title") or "").strip()
                author = str(data.get("author_name") or "").strip()
                enriched = dict(track)
                if raw_title and not title:
                    if " - " in raw_title and not author:
                        parts = raw_title.split(" - ", 1)
                        enriched["title"] = parts[0].strip()
                        enriched.setdefault("artist", parts[1].strip())
                    else:
                        enriched["title"] = raw_title
                if author and not artist:
                    enriched["artist"] = author
                if data.get("thumbnail_url") and not enriched.get("artwork_url"):
                    enriched["artwork_url"] = str(data["thumbnail_url"])
                enriched.setdefault("spotify_id", sp_id)
                return enriched
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("Spotify oEmbed normalization failed for %s: %s", sp_id, exc)
    finally:
        if owns_client:
            await http.aclose()
    return track


async def _resolve_from_jellyfin_music(
    state: Any,
    title: str,
    artist: str,
    *,
    client: httpx.AsyncClient,
) -> dict[str, Any] | None:
    servers = configured_cinema_servers(state)
    if not servers or not title:
        return None
    srv = servers[0]
    try:
        uid = await resolve_cinema_user_id(client, srv)
        params: dict[str, Any] = {
            "SearchTerm": title,
            "IncludeItemTypes": "Audio",
            "Recursive": "true",
            "Limit": 5,
            "Fields": "Artists",
        }
        if uid:
            params["UserId"] = uid
        resp = await client.get(f"{srv['url']}/Items", headers=jellyfin_auth_headers(srv["api_key"]), params=params)
        if resp.status_code != 200:
            return None
        items = (resp.json() or {}).get("Items") or []
        artist_l = artist.lower()
        picked = None
        for item in items:
            if not isinstance(item, dict) or not item.get("Id"):
                continue
            item_artists = " ".join(str(a) for a in (item.get("Artists") or [])).lower()
            if not artist_l or artist_l in item_artists or str(item.get("Name") or "").strip().lower() == title.lower():
                picked = item
                break
        if not picked:
            return None
        iid = str(picked["Id"])
        qs = urlencode({"api_key": srv["api_key"], "Static": "true"})
        return {
            "extension_id": f"{srv['type']}_music",
            "result": {
                "url": f"{srv['url']}/Audio/{iid}/stream?{qs}",
                "quality": "lossless",
                "codec": str(picked.get("Container") or "flac").lower(),
                "bitrate": 960,
                "lossless": True,
                "headers": {},
            },
        }
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("Jellyfin music fallback failed for '%s': %s", title, exc)
        return None


async def resolve_music_fallback_async(state: Any, track: dict[str, Any]) -> dict[str, Any] | None:
    """Zero-extension fallback chain: Jellyfin Music -> yt-dlp/InnerTube YouTube Music audio."""
    title = str(track.get("title") or "").strip()
    artist = str(track.get("artist") or "").strip()
    raw_id = str(track.get("video_id") or track.get("id") or track.get("track_id") or "").strip()
    async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
        jf = await _resolve_from_jellyfin_music(state, title, artist, client=client)
        if jf:
            return jf
        if _YT_VIDEO_ID_RE.match(raw_id):
            yt_res = await resolve_video_ytdlp(raw_id, audio_only=True)
            if not (yt_res and yt_res.get("url")):
                yt_res = await resolve_video_innertube(raw_id, audio_only=True, client=client)
            if yt_res and yt_res.get("url"):
                return {
                    "extension_id": str(yt_res.get("source") or "youtube_music"),
                    "result": {
                        "url": str(yt_res["url"]),
                        "quality": "256k",
                        "codec": "opus",
                        "bitrate": 256,
                        "lossless": False,
                        "headers": dict(yt_res.get("headers") or {}),
                    },
                }
        query = f"{artist} - {title}".strip(" -")
        if query and os.getenv("MEDIA_HUB_ENABLE_YT_MUSIC_FALLBACK", "true").lower() != "false":
            it_res = await search_audio_innertube(query, client=client)
            if it_res and it_res.get("url"):
                return {
                    "extension_id": str(it_res.get("source") or "youtube_music"),
                    "result": {
                        "url": str(it_res["url"]),
                        "quality": "160k",
                        "codec": "opus",
                        "bitrate": 160,
                        "lossless": False,
                        "headers": dict(it_res.get("headers") or {}),
                    },
                }
    return None
