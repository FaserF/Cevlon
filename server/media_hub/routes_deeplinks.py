# SPDX-License-Identifier: GPL-3.0-only
"""Universal Spotify & YouTube Music deep-link resolver and hybrid Jam <-> Together bridge."""

from __future__ import annotations

import logging
import re
from typing import Any
from urllib.parse import parse_qs, urlparse

import httpx
from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, Field

from .auth import AuthPrincipal

_LOGGER = logging.getLogger("media_hub.routes_deeplinks")
_SPOTIFY_SHORT_HOSTS = {"spotify.link", "spoti.fi", "spotify.app.link", "link.tospotify.com"}
_SPOTIFY_ENTITY_RE = re.compile(
    r"(?:spotify:|open\.spotify\.com/(?:intl-[a-z]{2}/)?|play\.spotify\.com/)"
    r"(track|album|playlist|artist|show|episode|jam|socialsession|blend(?:/(?:taste-match|invitation))?)"
    r"[:/]([A-Za-z0-9_-]+)",
    re.IGNORECASE,
)
_HTML_SPOTIFY_URL_RE = re.compile(
    r"https?://open\.spotify\.com/(?:intl-[a-z]{2}/)?(?:track|album|playlist|artist|show|episode|jam|socialsession|blend/[a-z-]+)/[A-Za-z0-9_-]+[^\s\"'<>\\]*",
    re.IGNORECASE,
)
_YT_ID_RE = re.compile(r"^[A-Za-z0-9_-]{11}$")


class ResolveDeepLinkRequest(BaseModel):
    url: str = Field(min_length=1, max_length=2048)


class SpotifyJamJoinRequest(BaseModel):
    session_id: str = Field(min_length=1, max_length=128)
    raw_url: str = Field(default="", max_length=2048)
    title: str = Field(default="", max_length=256)
    kind: str = Field(default="jam", max_length=32)


async def _unshorten_spotify_url(raw_url: str) -> str:
    current = raw_url.strip()
    try:
        async with httpx.AsyncClient(timeout=6.0, follow_redirects=False) as client:
            for _ in range(6):
                parsed = urlparse(current)
                host = (parsed.hostname or "").lower().removeprefix("www.")
                if host not in _SPOTIFY_SHORT_HOSTS:
                    break
                resp = await client.get(current, headers={"User-Agent": "Mozilla/5.0"})
                loc = (resp.headers.get("location") or "").strip()
                if loc:
                    if loc.startswith("spotify:") or "open.spotify.com" in loc:
                        return loc
                    current = loc
                    continue
                body = resp.text[:32768]
                match = _HTML_SPOTIFY_URL_RE.search(body)
                if match:
                    return match.group(0)
                break
    except httpx.HTTPError as exc:
        _LOGGER.debug("Short-link unshorten failed for %s: %s", raw_url, exc)
    return current


async def _fetch_spotify_oembed(canonical_url: str) -> dict[str, Any]:
    try:
        async with httpx.AsyncClient(timeout=6.0) as client:
            resp = await client.get("https://open.spotify.com/oembed", params={"url": canonical_url})
            if resp.status_code == 200:
                data = resp.json()
                if isinstance(data, dict):
                    return data
    except (httpx.HTTPError, ValueError) as exc:
        _LOGGER.debug("Spotify oEmbed failed for %s: %s", canonical_url, exc)
    return {}


def build_deeplinks_router(state: Any, get_user: Any) -> APIRouter:
    router = APIRouter()
    user_auth = [Depends(get_user)]

    @router.post("/api/v1/resolve/deeplink", dependencies=user_auth)
    async def resolve_deeplink(req: ResolveDeepLinkRequest) -> dict[str, Any]:
        resolved_url = await _unshorten_spotify_url(req.url)
        sp_match = _SPOTIFY_ENTITY_RE.search(resolved_url)
        if sp_match:
            raw_kind = sp_match.group(1).lower()
            entity_id = sp_match.group(2)
            parsed = urlparse(resolved_url)
            qs = parse_qs(parsed.query)
            collab_pt = (qs.get("pt") or [""])[0]
            if raw_kind.startswith("blend"):
                norm_kind = "blend"
            elif raw_kind in ("jam", "socialsession"):
                norm_kind = raw_kind
            else:
                norm_kind = raw_kind
            canonical = (
                resolved_url
                if resolved_url.startswith("https://")
                else f"https://open.spotify.com/{norm_kind}/{entity_id}"
            )
            oembed: dict[str, Any] = {}
            if norm_kind in ("track", "album", "playlist", "artist", "show", "episode"):
                oembed = await _fetch_spotify_oembed(canonical)
            tracks: list[dict[str, Any]] = []
            bridge_meta: dict[str, Any] = {}
            bridge = getattr(state, "query_private_bridge", None)
            if callable(bridge) and norm_kind in ("track", "album", "playlist", "jam", "socialsession", "blend"):
                try:
                    b_res = await bridge("resolve_link", {"kind": norm_kind, "id": entity_id, "url": canonical, "pt": collab_pt})
                    if isinstance(b_res, dict):
                        bridge_meta = b_res
                        if isinstance(b_res.get("tracks"), list):
                            tracks = [t for t in b_res["tracks"] if isinstance(t, dict)][:50]
                except Exception as exc:  # noqa: BLE001
                    _LOGGER.debug("Spotify bridge resolve_link skipped: %s", exc)
            title = str(bridge_meta.get("title") or oembed.get("title") or f"Spotify {norm_kind.title()}")
            artist = str(bridge_meta.get("artist") or oembed.get("author_name") or "")
            artwork = str(bridge_meta.get("artwork_url") or oembed.get("thumbnail_url") or "")
            return {
                "ok": True,
                "provider": "spotify",
                "kind": norm_kind,
                "id": entity_id,
                "collab_pt": collab_pt,
                "canonical_url": canonical,
                "title": title,
                "artist": artist,
                "artwork_url": artwork,
                "is_session_invite": norm_kind in ("jam", "socialsession", "blend"),
                "tracks": tracks,
            }

        parsed = urlparse(resolved_url)
        host = (parsed.hostname or "").lower().removeprefix("www.")
        if host in ("music.youtube.com", "youtube.com", "m.youtube.com", "youtu.be"):
            qs = parse_qs(parsed.query)
            segs = [s for s in parsed.path.split("/") if s]
            vid = segs[0] if host == "youtu.be" and segs else (qs.get("v") or [""])[0]
            list_id = (qs.get("list") or [""])[0]
            if host == "music.youtube.com" and segs and segs[0].lower() in ("browse", "channel", "podcast"):
                col_kind = segs[0].lower()
                col_id = segs[1] if len(segs) > 1 else ""
                return {
                    "ok": True,
                    "provider": "youtube_music",
                    "kind": col_kind,
                    "id": col_id,
                    "canonical_url": resolved_url,
                    "title": f"YouTube Music {col_kind.title()}",
                    "artist": "",
                    "artwork_url": "",
                    "is_session_invite": False,
                    "tracks": [],
                }
            if list_id and not _YT_ID_RE.match(vid):
                return {
                    "ok": True,
                    "provider": "youtube_music",
                    "kind": "playlist",
                    "id": list_id,
                    "canonical_url": resolved_url,
                    "title": "YouTube Music Playlist",
                    "artist": "",
                    "artwork_url": "",
                    "is_session_invite": False,
                    "tracks": [],
                }
            if _YT_ID_RE.match(vid):
                oembed = {}
                try:
                    async with httpx.AsyncClient(timeout=6.0) as client:
                        resp = await client.get(
                            "https://www.youtube.com/oembed",
                            params={"url": f"https://www.youtube.com/watch?v={vid}", "format": "json"},
                        )
                        if resp.status_code == 200:
                            oembed = resp.json()
                except (httpx.HTTPError, ValueError) as exc:
                    _LOGGER.debug("YouTube oEmbed failed for %s: %s", vid, exc)
                return {
                    "ok": True,
                    "provider": "youtube_music",
                    "kind": "track",
                    "id": vid,
                    "playlist_id": list_id,
                    "canonical_url": f"https://music.youtube.com/watch?v={vid}",
                    "title": str(oembed.get("title") or vid),
                    "artist": str(oembed.get("author_name") or ""),
                    "artwork_url": str(oembed.get("thumbnail_url") or f"https://i.ytimg.com/vi/{vid}/hqdefault.jpg"),
                    "is_session_invite": False,
                    "tracks": [],
                }

        raise HTTPException(status_code=400, detail="Unsupported Spotify or YouTube Music URL")

    @router.post("/api/v1/together/spotify-jam", dependencies=user_auth)
    async def join_spotify_jam_hybrid(
        req: SpotifyJamJoinRequest,
        principal: AuthPrincipal = Depends(get_user),
    ) -> dict[str, Any]:
        room_code = f"jam-{re.sub(r'[^A-Za-z0-9_-]', '', req.session_id)[:24] or 'session'}"
        room_name = req.title.strip() or f"Spotify {req.kind.title()} ({req.session_id[:8]})"
        rooms = getattr(state, "together_rooms", None)
        room_dict: dict[str, Any] = {"id": room_code, "room_id": room_code, "name": room_name}
        if rooms is not None:
            existing = rooms.join_room(room_code, principal.user_id)
            if existing is None:
                created = rooms.create_room(
                    host_user_id=principal.user_id,
                    name=room_name,
                    queue_mode="open_guest",
                    media_kind="music",
                    item_id=req.raw_url or f"spotify:{req.kind}:{req.session_id}",
                )
                room_dict = created.to_dict()
            else:
                room_dict = existing.to_dict()

        bridge_status = "fallback_together"
        bridge = getattr(state, "query_private_bridge", None)
        if callable(bridge):
            try:
                ans = await bridge("join_jam", {"session_id": req.session_id, "url": req.raw_url, "kind": req.kind})
                if ans:
                    bridge_status = "hybrid_connected"
            except Exception as exc:  # noqa: BLE001
                _LOGGER.debug("Spotify bridge join_jam unavailable, using Together fallback: %s", exc)

        return {
            "ok": True,
            "mode": bridge_status,
            "session_id": req.session_id,
            "room_code": str(room_dict.get("id") or room_dict.get("room_id") or room_code),
            "room": room_dict,
        }

    return router
