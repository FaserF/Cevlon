# SPDX-License-Identifier: GPL-3.0-only
"""StreamHub cached EveningFeed loader for personalized TV launcher & screensaver wallpapers."""

from __future__ import annotations

import logging
from typing import Any

import aiohttp

log = logging.getLogger("hub.tv_launcher_wallpaper.streamhub")

_CACHED_USER_ID: str | None = None


def reset_streamhub_wallpaper_user_cache() -> None:
    """Clear cached Jellyfin user ID (useful in tests)."""
    global _CACHED_USER_ID
    _CACHED_USER_ID = None


async def _resolve_user_id(session: aiohttp.ClientSession, jf_url: str, headers: dict[str, str]) -> str | None:
    global _CACHED_USER_ID
    if _CACHED_USER_ID:
        return _CACHED_USER_ID
    try:
        async with session.get(
            f"{jf_url}/Users",
            headers=headers,
            timeout=aiohttp.ClientTimeout(total=5),
        ) as resp:
            if resp.status != 200:
                return None
            users = await resp.json()
    except Exception as exc:
        log.debug("StreamHub wallpaper user lookup failed: %s", exc)
        return None
    if not isinstance(users, list):
        return None
    for user in users:
        if not isinstance(user, dict):
            continue
        policy = user.get("Policy") or {}
        if policy.get("IsDisabled") or policy.get("IsHidden"):
            continue
        uid = str(user.get("Id") or "").strip()
        if uid:
            _CACHED_USER_ID = uid
            return uid
    return None


def _pick_val(obj: dict[str, Any], *keys: str) -> Any:
    for key in keys:
        if key in obj and obj[key] is not None:
            return obj[key]
    return None


async def fetch_streamhub_wallpaper_items(
    session: aiohttp.ClientSession,
    jf_url: str,
    jf_api_key: str,
) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    """Return ``(jellyfin_items, seerr_items)`` from warm cached StreamHub EveningFeed (0 tokens)."""
    base = str(jf_url or "").rstrip("/")
    token = str(jf_api_key or "").strip()
    if not base or not token:
        return [], []
    headers = {"X-Emby-Token": token, "Accept": "application/json"}
    uid = await _resolve_user_id(session, base, headers)
    if not uid:
        return [], []
    params = {"userId": uid, "preset": "all", "count": "24", "useCache": "true"}
    try:
        async with session.get(
            f"{base}/StreamHub/Recommendations/EveningFeed",
            headers=headers,
            params=params,
            timeout=aiohttp.ClientTimeout(total=5),
        ) as resp:
            if resp.status != 200:
                return [], []
            data = await resp.json()
    except Exception as exc:
        log.debug("StreamHub wallpaper EveningFeed fetch failed: %s", exc)
        return [], []
    if not isinstance(data, dict):
        return [], []

    local_raw = _pick_val(data, "LocalLibraryPicks", "localLibraryPicks") or []
    seerr_raw = _pick_val(data, "SeerrDiscoveryPicks", "seerrDiscoveryPicks") or []

    jf_out: list[dict[str, Any]] = []
    for item in local_raw if isinstance(local_raw, list) else []:
        if not isinstance(item, dict):
            continue
        item_id = str(_pick_val(item, "ItemId", "itemId", "Id", "id") or "").strip()
        title = str(_pick_val(item, "Title", "title") or "").strip()
        if not item_id or not title:
            continue
        match_pct = _pick_val(item, "MatchPercent", "matchPercent")
        rating = _pick_val(item, "Rating", "rating")
        genres_list = _pick_val(item, "Genres", "genres") or []
        providers = _pick_val(item, "StreamingProviders", "streamingProviders") or []
        badge = f"FÜR DICH • {int(match_pct)}%" if isinstance(match_pct, (int, float)) else "FÜR DICH • JELLYFIN"
        jf_out.append(
            {
                "id": f"jf_sh_{item_id}",
                "source": "jellyfin",
                "badge": badge,
                "accent": "#10B981",
                "title": title,
                "year": str(_pick_val(item, "Year", "year") or ""),
                "rating": f"{float(rating):.1f}" if isinstance(rating, (int, float)) else "",
                "genres": ", ".join(str(g) for g in genres_list[:3]),
                "overview": str(_pick_val(item, "Reason", "reason") or "").strip(),
                "backdrop_url": f"{base}/Items/{item_id}/Images/Backdrop/0?maxWidth=1920&quality=90",
                "needs_jf_auth": True,
                "match_percent": int(match_pct) if isinstance(match_pct, (int, float)) else None,
                "streaming_providers": [str(p) for p in providers if p],
            }
        )

    seerr_out: list[dict[str, Any]] = []
    for item in seerr_raw if isinstance(seerr_raw, list) else []:
        if not isinstance(item, dict):
            continue
        title = str(_pick_val(item, "Title", "title") or "").strip()
        poster = str(_pick_val(item, "PosterUrl", "posterUrl") or "").strip()
        tmdb_id = _pick_val(item, "TmdbId", "tmdbId")
        if not title or (not poster and not tmdb_id):
            continue
        media_type = str(_pick_val(item, "MediaType", "mediaType") or "movie").lower()
        match_pct = _pick_val(item, "MatchPercent", "matchPercent")
        rating = _pick_val(item, "Rating", "rating")
        genres_list = _pick_val(item, "Genres", "genres") or []
        providers = _pick_val(item, "StreamingProviders", "streamingProviders") or []
        badge = f"SEERR FÜR DICH • {int(match_pct)}%" if isinstance(match_pct, (int, float)) else "SEERR FÜR DICH"
        seerr_out.append(
            {
                "id": f"seerr_sh_{media_type}_{tmdb_id or title}",
                "source": "seerr",
                "badge": badge,
                "accent": "#38BDF8",
                "title": title,
                "year": str(_pick_val(item, "Year", "year") or ""),
                "rating": f"{float(rating):.1f}" if isinstance(rating, (int, float)) else "",
                "genres": ", ".join(str(g) for g in genres_list[:3]) or "Für dich • TMDB",
                "overview": str(_pick_val(item, "Reason", "reason") or "").strip(),
                "backdrop_url": poster,
                "needs_jf_auth": False,
                "match_percent": int(match_pct) if isinstance(match_pct, (int, float)) else None,
                "streaming_providers": [str(p) for p in providers if p],
            }
        )
    return jf_out[:24], seerr_out[:18]
