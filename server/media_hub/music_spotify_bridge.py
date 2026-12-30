# SPDX-License-Identifier: GPL-3.0-only
"""Spotify track normalization (API + zero-auth oEmbed) and built-in Music fallback waterfall."""

from __future__ import annotations

import json
import logging
import os
import re
from typing import Any
from urllib.parse import parse_qs, quote, urlencode, urlparse

import httpx

from .cinema_watch_party import configured_cinema_servers, resolve_cinema_user_id
from .jellyfin_auth import jellyfin_auth_headers
from .video_innertube_fallback import resolve_video_innertube, search_audio_innertube
from .video_ytdlp_resolver import resolve_video_ytdlp

_LOGGER = logging.getLogger("media_hub.music_spotify_bridge")
_SPOTIFY_ID_RE = re.compile(r"(?:spotify:track:|open\.spotify\.com/(?:intl-[a-z]{2}(?:-[a-z0-9]{2,4})?/)?track/)([A-Za-z0-9]{22})", re.IGNORECASE)
_BARE_SPOTIFY_ID_RE = re.compile(r"^[A-Za-z0-9]{22}$")
_YT_VIDEO_ID_RE = re.compile(r"^[A-Za-z0-9_-]{11}$")
_YT_PREFIX_RE = re.compile(r"^(?:yt|ytm|youtube|youtube_music):", re.IGNORECASE)
_NEXT_DATA_RE = re.compile(r'<script id="__NEXT_DATA__" type="application/json">(.*?)</script>', re.DOTALL)


def _extract_yt_video_id(track: dict[str, Any]) -> str:
    for key in ("video_id", "id", "track_id"):
        raw = _YT_PREFIX_RE.sub("", str(track.get(key) or "").strip())
        if _YT_VIDEO_ID_RE.match(raw):
            return raw
    for key in ("uri", "url"):
        raw = str(track.get(key) or "").strip()
        if not raw:
            continue
        parsed = urlparse(raw)
        v = (parse_qs(parsed.query).get("v") or [""])[0]
        if _YT_VIDEO_ID_RE.match(v):
            return v
        if (parsed.hostname or "").lower().removeprefix("www.") == "youtu.be":
            seg = parsed.path.strip("/").split("/")[0]
            if _YT_VIDEO_ID_RE.match(seg):
                return seg
    return ""


async def _fetch_spotify_embed_meta(http: httpx.AsyncClient, sp_id: str) -> dict[str, str]:
    try:
        resp = await http.get(f"https://open.spotify.com/embed/track/{sp_id}", headers={"User-Agent": "Mozilla/5.0"})
        if resp.status_code != 200:
            return {}
        match = _NEXT_DATA_RE.search(resp.text)
        if not match:
            return {}
        ent = ((((json.loads(match.group(1)).get("props") or {}).get("pageProps") or {}).get("state") or {}).get("data") or {}).get("entity") or {}
        artists = ent.get("artists") or []
        names = [str(a.get("name") or "").strip() for a in artists if isinstance(a, dict) and a.get("name")]
        artist = ", ".join(names) or str(ent.get("subtitle") or "").replace("\u00a0", " ").strip()
        title = str(ent.get("name") or ent.get("title") or "").strip()
        cover_sources = ((ent.get("visualIdentity") or {}).get("image") or [])
        artwork = str(cover_sources[0].get("url") or "").strip() if cover_sources and isinstance(cover_sources[0], dict) else ""
        return {"title": title, "artist": artist, "artwork_url": artwork}
    except (httpx.HTTPError, ValueError, TypeError):
        return {}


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
        enriched = dict(track)
        enriched.setdefault("spotify_id", sp_id)
        try:
            oembed_url = f"https://open.spotify.com/oembed?url={quote(f'https://open.spotify.com/track/{sp_id}', safe='')}"
            resp = await http.get(oembed_url)
            if resp.status_code == 200:
                data = resp.json()
                if isinstance(data, dict):
                    raw_title = str(data.get("title") or "").strip()
                    author = str(data.get("author_name") or "").strip()
                    if raw_title and not str(enriched.get("title") or "").strip():
                        if " - " in raw_title and not author:
                            parts = raw_title.split(" - ", 1)
                            enriched["title"] = parts[0].strip()
                            enriched.setdefault("artist", parts[1].strip())
                        else:
                            enriched["title"] = raw_title
                    if author and not str(enriched.get("artist") or "").strip():
                        enriched["artist"] = author
                    if data.get("thumbnail_url") and not enriched.get("artwork_url"):
                        enriched["artwork_url"] = str(data["thumbnail_url"])
        except (httpx.HTTPError, ValueError, TypeError) as exc:
            _LOGGER.debug("Spotify oEmbed normalization failed for %s: %s", sp_id, exc)
        if not str(enriched.get("title") or "").strip() or not str(enriched.get("artist") or "").strip():
            emb = await _fetch_spotify_embed_meta(http, sp_id)
            if emb.get("title") and not str(enriched.get("title") or "").strip():
                enriched["title"] = emb["title"]
            if emb.get("artist") and not str(enriched.get("artist") or "").strip():
                enriched["artist"] = emb["artist"]
            if emb.get("artwork_url") and not enriched.get("artwork_url"):
                enriched["artwork_url"] = emb["artwork_url"]
        if str(enriched.get("title") or "").strip() or str(enriched.get("artist") or "").strip():
            return enriched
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
        qs = urlencode({"Static": "true"})
        return {
            "extension_id": f"{srv['type']}_music",
            "result": {
                "url": f"{srv['url']}/Audio/{iid}/stream?{qs}",
                "quality": "lossless",
                "codec": str(picked.get("Container") or "flac").lower(),
                "bitrate": 960,
                "lossless": True,
                "headers": jellyfin_auth_headers(srv["api_key"]),
            },
        }
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("Jellyfin music fallback failed for '%s': %s", title, exc)
        return None


async def resolve_music_fallback_async(state: Any, track: dict[str, Any]) -> dict[str, Any] | None:
    """Zero-extension fallback chain: Jellyfin Music -> yt-dlp/InnerTube YouTube Music audio."""
    title = str(track.get("title") or "").strip()
    artist = str(track.get("artist") or "").strip()
    clean_yt_id = _extract_yt_video_id(track)
    async with httpx.AsyncClient(timeout=8.0, follow_redirects=True) as client:
        jf = await _resolve_from_jellyfin_music(state, title, artist, client=client)
        if jf:
            return jf
        if clean_yt_id:
            yt_res = await resolve_video_innertube(clean_yt_id, audio_only=True, client=client)
            if not (yt_res and yt_res.get("url")):
                yt_res = await resolve_video_ytdlp(clean_yt_id, audio_only=True)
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
