# SPDX-License-Identifier: GPL-3.0-only
"""Universal Spotify & YouTube Music deep-link resolver and hybrid Jam <-> Together bridge."""

from __future__ import annotations

import json
import logging
import re
from typing import Any
from urllib.parse import parse_qs, urlparse

import httpx
from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, Field
from server.security_utils import validate_outbound_url

from .auth import AuthPrincipal

_LOGGER = logging.getLogger("media_hub.routes_deeplinks")
_SPOTIFY_SHORT_HOSTS = {"spotify.link", "spoti.fi", "spotify.app.link", "link.tospotify.com"}
_SPOTIFY_SHORT_ALLOWLIST = _SPOTIFY_SHORT_HOSTS | {f"www.{h}" for h in _SPOTIFY_SHORT_HOSTS}
_SPOTIFY_ENTITY_RE = re.compile(
    r"(?:spotify:|open\.spotify\.com/(?:intl-[a-z]{2}(?:-[a-z0-9]{2,4})?/)?|play\.spotify\.com/)"
    r"(track|album|playlist|artist|show|episode|jam|socialsession|blend(?:/(?:taste-match|invitation))?)"
    r"[:/]([A-Za-z0-9_-]+)",
    re.IGNORECASE,
)
_HTML_SPOTIFY_URL_RE = re.compile(
    r"https?://open\.spotify\.com/(?:intl-[a-z]{2}(?:-[a-z0-9]{2,4})?/)?(?:track|album|playlist|artist|show|episode|jam|socialsession|blend/[a-z-]+)/[A-Za-z0-9_-]+[^\s\"'<>\\]*",
    re.IGNORECASE,
)
_YT_ID_RE = re.compile(r"^[A-Za-z0-9_-]{11}$")
_NEXT_DATA_RE = re.compile(r'<script id="__NEXT_DATA__" type="application/json">(.*?)</script>', re.DOTALL)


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
                try:
                    safe_url = validate_outbound_url(
                        current,
                        allowed_hosts=_SPOTIFY_SHORT_ALLOWLIST,
                        allow_private=False,
                        allowed_schemes=("http", "https"),
                    )
                except ValueError:
                    break
                resp = await client.get(safe_url, headers={"User-Agent": "Mozilla/5.0"})
                loc = (resp.headers.get("location") or "").strip()
                if loc:
                    loc_host = (urlparse(loc).hostname or "").lower().removeprefix("www.")
                    if loc.startswith("spotify:") or loc_host == "open.spotify.com":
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


async def _fetch_spotify_embed_entity(norm_kind: str, entity_id: str) -> dict[str, Any]:
    try:
        async with httpx.AsyncClient(timeout=8.0) as client:
            resp = await client.get(
                f"https://open.spotify.com/embed/{norm_kind}/{entity_id}",
                headers={"User-Agent": "Mozilla/5.0"},
            )
            if resp.status_code != 200:
                return {}
            match = _NEXT_DATA_RE.search(resp.text)
            if not match:
                return {}
            data = json.loads(match.group(1))
            ent = ((((data.get("props") or {}).get("pageProps") or {}).get("state") or {}).get("data") or {}).get("entity")
            return ent if isinstance(ent, dict) else {}
    except (httpx.HTTPError, ValueError, TypeError) as exc:
        _LOGGER.debug("Spotify embed entity failed for %s/%s: %s", norm_kind, entity_id, exc)
        return {}


async def _inspect_spotify_jam_session(state: Any, session_id: str, raw_url: str) -> dict[str, Any]:
    """Inspect external Spotify Jam / SocialSession without Premium or official app (Free-safe)."""
    import os

    result: dict[str, Any] = {"account_tier": "free", "tracks": [], "title": "", "artist": "", "bridge_status": "fallback_together"}
    vault = getattr(state, "vault", None)
    sp_dc = os.getenv("SPOTIFY_SP_DC", "").strip()
    if vault is not None and hasattr(vault, "get_provider"):
        try:
            meta = vault.get_provider("spotify") or {}
            result["account_tier"] = "premium" if str(meta.get("account_tier") or meta.get("product") or "").lower() == "premium" else "free"
            sp_dc = str(meta.get("sp_dc") or sp_dc).strip()
        except (KeyError, ValueError, OSError) as exc:
            _LOGGER.debug("Spotify vault lookup skipped: %s", exc)
    if sp_dc and len(sp_dc) >= 16:
        try:
            async with httpx.AsyncClient(timeout=6.0) as client:
                tok_r = await client.get(
                    "https://open.spotify.com/get_access_token?reason=transport&productType=web_player",
                    headers={"Cookie": f"sp_dc={sp_dc}", "User-Agent": "Mozilla/5.0"},
                )
                if tok_r.status_code == 200:
                    tok = str((tok_r.json() or {}).get("accessToken") or "").strip()
                    if tok:
                        jr = await client.get(
                            f"https://spclient.wg.spotify.com/social-connect/v2/sessions/join/{session_id}",
                            headers={"Authorization": f"Bearer {tok}", "Accept": "application/json"},
                        )
                        if jr.status_code == 200:
                            jd = jr.json() if jr.content else {}
                            result["bridge_status"] = "spotify_web_session_read"
                            host = str(((jd.get("session_owner") or {}).get("display_name")) or "")
                            if host:
                                result["title"] = f"{host}'s Spotify Jam"
                                result["artist"] = host
                            cur = jd.get("track") or jd.get("currently_playing") or {}
                            if isinstance(cur, dict) and cur.get("name"):
                                dur_ms = int(cur.get("duration_ms") or 0)
                                result["tracks"].append(
                                    {
                                        "id": str(cur.get("uri") or cur.get("id") or f"spotify:jam:{session_id}"),
                                        "uri": str(cur.get("uri") or ""),
                                        "title": str(cur.get("name") or ""),
                                        "artist": ", ".join(str(a.get("name") or "") for a in (cur.get("artists") or []) if isinstance(a, dict)),
                                        "duration_ms": dur_ms,
                                        "duration_s": round(dur_ms / 1000.0, 3),
                                        "source": "spotify",
                                    }
                                )
        except (httpx.HTTPError, ValueError, TypeError) as exc:
            _LOGGER.debug("Free Spotify Jam web read skipped for %s: %s", session_id, exc)
    return result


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
            if norm_kind in ("track", "album", "playlist", "artist", "show", "episode") and (not artist or not tracks):
                ent = await _fetch_spotify_embed_entity(norm_kind, entity_id)
                if ent:
                    if not bridge_meta.get("title") and not oembed.get("title"):
                        title = str(ent.get("title") or ent.get("name") or title)
                    if not artist:
                        arr = ent.get("artists") or []
                        names = [str(a.get("name") or "").strip() for a in arr if isinstance(a, dict) and a.get("name")]
                        artist = ", ".join(names) or str(ent.get("subtitle") or "").replace("\u00a0", " ").strip()
                    if not tracks and isinstance(ent.get("trackList"), list):
                        for idx, item in enumerate(ent["trackList"][:50]):
                            if not isinstance(item, dict) or not str(item.get("title") or "").strip():
                                continue
                            t_uri = str(item.get("uri") or "").strip()
                            dur_ms = int(item.get("duration") or 0)
                            tracks.append(
                                {
                                    "id": t_uri or f"spotify:track:{entity_id}:{idx}",
                                    "uri": t_uri,
                                    "title": str(item.get("title") or "").strip(),
                                    "artist": str(item.get("subtitle") or "").replace("\u00a0", " ").strip(),
                                    "duration_ms": dur_ms,
                                    "duration_s": round(dur_ms / 1000.0, 3),
                                    "artwork_url": artwork,
                                    "source": "spotify",
                                }
                            )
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
        inspected = await _inspect_spotify_jam_session(state, req.session_id, req.raw_url)
        room_code = f"JAM-{re.sub(r'[^A-Za-z0-9_-]', '', req.session_id)[:24].upper() or 'SESSION'}"
        room_name = req.title.strip() or inspected.get("title") or f"Spotify {req.kind.title()} ({req.session_id[:8]})"
        rooms = getattr(state, "together_rooms", None)
        room_dict: dict[str, Any] = {"id": room_code, "room_id": room_code, "name": room_name}
        if rooms is not None:
            room_obj = rooms.join_room(room_code, principal.user_id)
            if room_obj is None:
                room_obj = rooms.create_room(
                    host_user_id=principal.user_id,
                    name=room_name,
                    queue_mode="open_guest",
                    media_kind="music",
                    item_id=req.raw_url or f"spotify:{req.kind}:{req.session_id}",
                    room_id=room_code,
                )
            if inspected.get("tracks") and not room_obj.queue:
                room_obj.queue = list(inspected["tracks"])[:50]
                t0 = room_obj.queue[0]
                room_obj.track_id = str(t0.get("id") or "")
                room_obj.track_title = str(t0.get("title") or "")
                room_obj.track_artist = str(t0.get("artist") or "")
            room_dict = room_obj.to_dict()

        bridge_status = str(inspected.get("bridge_status") or "fallback_together")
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
            "account_tier": inspected.get("account_tier", "free"),
            "requires_premium": False,
            "requires_spotify_app": False,
            "session_id": req.session_id,
            "room_code": str(room_dict.get("id") or room_dict.get("room_id") or room_code),
            "room": room_dict,
            "tracks": inspected.get("tracks") or [],
        }

    return router
