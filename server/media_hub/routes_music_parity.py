# SPDX-License-Identifier: GPL-3.0-only
"""Music 1:1 parity REST endpoints: samples feed, dynamic radio tuner, video counterpart, related/credits."""

from __future__ import annotations

import logging
from typing import Any

from fastapi import APIRouter, Depends, Query

_LOGGER = logging.getLogger("media_hub.music_parity")

_VARIETY_PROFILES = {
    "familiar": (0.85, 0.15),
    "blend": (0.55, 0.45),
    "discover": (0.25, 0.75),
    "deep_cuts": (0.20, 0.80),
    "popular": (0.65, 0.35),
}


def _track_artist(track: dict[str, Any]) -> str:
    artist = track.get("artist") or track.get("artists") or ""
    if isinstance(artist, list):
        return ", ".join(str(a.get("name") if isinstance(a, dict) else a) for a in artist if a)
    return str(artist)


def _track_key(track: dict[str, Any]) -> str:
    return str(track.get("id") or track.get("track_id") or f"{_track_artist(track)}:{track.get('title', '')}").lower()


def _dedupe_tracks(tracks: list[dict[str, Any]]) -> list[dict[str, Any]]:
    seen: set[str] = set()
    out: list[dict[str, Any]] = []
    for t in tracks:
        if not isinstance(t, dict) or not str(t.get("title") or "").strip():
            continue
        k = _track_key(t)
        if k in seen:
            continue
        seen.add(k)
        out.append(t)
    return out


async def _gather_catalog_pool(state: Any) -> list[dict[str, Any]]:
    pool: list[dict[str, Any]] = []
    try:
        cached = await state.cache.get_liked_and_frequent()
        if isinstance(cached, dict):
            pool.extend(cached.get("liked") or [])
            pool.extend(cached.get("frequent") or [])
    except (AttributeError, KeyError, TypeError, ValueError) as exc:
        _LOGGER.debug("Cache pool read skipped: %s", exc)
    try:
        stats = state.listening_stats.summary("30d")
        if isinstance(stats, dict):
            pool.extend(stats.get("top_tracks") or [])
    except (AttributeError, KeyError, TypeError, ValueError) as exc:
        _LOGGER.debug("Stats pool read skipped: %s", exc)
    return _dedupe_tracks(pool)


def _rank_radio_tracks(
    candidates: list[dict[str, Any]],
    seeds: list[str],
    variety: str,
    mood: str,
    limit: int,
) -> list[dict[str, Any]]:
    seed_l = [s.lower() for s in seeds if s.strip()]
    mood_l = mood.strip().lower()
    mode = variety.strip().lower()
    if mode not in _VARIETY_PROFILES:
        mode = "blend"

    scored: list[tuple[float, dict[str, Any]]] = []
    for idx, t in enumerate(candidates):
        artist_l = _track_artist(t).lower()
        title_l = str(t.get("title") or "").lower()
        tags_raw = str(t.get("tags") or t.get("genre") or "").lower()
        is_seed = any(s in artist_l for s in seed_l) if seed_l else False
        pop = float(t.get("popularity") or t.get("play_count") or 0.5)
        if pop > 1.0:
            pop = min(1.0, pop / 100.0)

        if mode == "familiar":
            score = 1.0 if is_seed else 0.25
        elif mode == "discover":
            score = 0.25 if is_seed else 0.9
        elif mode == "deep_cuts":
            score = (1.0 - pop) * 0.85 + (0.25 if is_seed else 0.1)
        elif mode == "popular":
            score = pop * 0.85 + (0.25 if is_seed else 0.1)
        else:
            score = 0.7 if is_seed else 0.5

        if mood_l and mood_l != "any" and (mood_l in tags_raw or mood_l in title_l):
            score += 0.35
        score += ((idx * 17) % 13) * 0.003
        scored.append((score, t))

    scored.sort(key=lambda pair: pair[0], reverse=True)
    return [pair[1] for pair in scored[: max(1, min(limit, 100))]]


async def _search_provider(state: Any, query: str, limit: int = 12) -> list[dict[str, Any]]:
    search_fn = getattr(getattr(state, "catalog", None), "search", None) or getattr(state, "search_tracks", None)
    if callable(search_fn):
        try:
            res = await search_fn(query)
            if isinstance(res, list):
                return [x for x in res if isinstance(x, dict)][:limit]
            if isinstance(res, dict):
                items = res.get("tracks") or res.get("results") or res.get("items") or []
                return [x for x in items if isinstance(x, dict)][:limit]
        except Exception as exc:  # noqa: BLE001
            _LOGGER.debug("Provider search fallback for '%s': %s", query, exc)
    clean_q = query.strip()
    if not clean_q:
        return []
    out: list[dict[str, Any]] = []
    # Fallback 1: Jellyfin audio library search (if configured)
    try:
        import httpx

        from .cinema_watch_party import configured_cinema_servers, resolve_cinema_user_id
        from .jellyfin_auth import jellyfin_auth_headers

        servers = configured_cinema_servers(state)
        if servers:
            srv = servers[0]
            async with httpx.AsyncClient(timeout=5.0) as client:
                uid = await resolve_cinema_user_id(client, srv)
                params: dict[str, Any] = {
                    "SearchTerm": clean_q,
                    "IncludeItemTypes": "Audio",
                    "Recursive": "true",
                    "Limit": min(limit, 12),
                    "Fields": "Artists,Album,RunTimeTicks",
                }
                if uid:
                    params["UserId"] = uid
                resp = await client.get(f"{srv['url']}/Items", headers=jellyfin_auth_headers(srv["api_key"]), params=params)
                if resp.status_code == 200:
                    for it in (resp.json() or {}).get("Items") or []:
                        if not isinstance(it, dict) or not it.get("Id"):
                            continue
                        iid = str(it["Id"])
                        artists = [str(a) for a in (it.get("Artists") or []) if a]
                        out.append(
                            {
                                "id": iid,
                                "title": str(it.get("Name") or iid),
                                "artist": ", ".join(artists),
                                "album": str(it.get("Album") or ""),
                                "duration_s": float(it.get("RunTimeTicks") or 0) / 10_000_000.0,
                                "source": str(srv.get("type") or "jellyfin"),
                                "artwork_url": f"{srv['url']}/Items/{iid}/Images/Primary?maxWidth=400",
                            }
                        )
    except Exception as exc:  # noqa: BLE001
        _LOGGER.debug("Jellyfin parity search skipped for '%s': %s", clean_q, exc)
    # Fallback 2: YouTube Music InnerTube audio search (if still short)
    if len(out) < limit:
        try:
            from .video_innertube_fallback import search_audio_innertube

            hit = await search_audio_innertube(clean_q)
            if isinstance(hit, dict) and hit.get("video_id"):
                out.append(
                    {
                        "id": str(hit["video_id"]),
                        "video_id": str(hit["video_id"]),
                        "title": str(hit.get("title") or clean_q),
                        "artist": str(hit.get("artist") or hit.get("channel") or hit.get("channel_name") or ""),
                        "duration_s": float(
                            hit.get("duration_s")
                            if hit.get("duration_s") is not None
                            else (float(hit.get("duration_ms") or 0.0) / 1000.0)
                        ),
                        "source": "youtube_music",
                        "stream_url": str(hit.get("url") or ""),
                        "artwork_url": str(hit.get("thumbnail") or ""),
                    }
                )
        except Exception as exc:  # noqa: BLE001
            _LOGGER.debug("InnerTube parity search skipped for '%s': %s", clean_q, exc)
    return out[:limit]


def build_music_parity_router(state: Any, get_user: Any) -> APIRouter:
    router = APIRouter(prefix="/api/v1/music", tags=["music_parity"])
    user_auth = [Depends(get_user)]

    @router.get("/samples", dependencies=user_auth)
    async def get_music_samples(
        limit: int = Query(default=15, ge=1, le=50),
        mood: str = "",
    ) -> dict[str, Any]:
        pool = await _gather_catalog_pool(state)
        if mood.strip():
            m = mood.strip().lower()
            filtered = [t for t in pool if m in str(t.get("tags") or t.get("genre") or "").lower() or m in str(t.get("title") or "").lower()]
            if filtered:
                pool = filtered
        samples = []
        for t in pool[:limit]:
            dur = int(float(t.get("duration_s") or t.get("duration") or 180))
            start_s = max(0, min(int(dur * 0.28), max(0, dur - 25)))
            samples.append(
                {
                    **t,
                    "sample_start_s": start_s,
                    "sample_duration_s": min(25, max(10, dur - start_s)),
                }
            )
        return {"samples": samples, "count": len(samples)}

    @router.get("/radio-tuner", dependencies=user_auth)
    async def get_radio_tuner(
        seeds: str = "",
        variety: str = "blend",
        mood: str = "any",
        limit: int = Query(default=25, ge=5, le=100),
    ) -> dict[str, Any]:
        seed_list = [s.strip() for s in seeds.split(",") if s.strip()][:5]
        pool = await _gather_catalog_pool(state)
        for seed in seed_list[:3]:
            pool.extend(await _search_provider(state, seed, limit=12))
        if mood.strip() and mood.strip().lower() != "any":
            pool.extend(await _search_provider(state, f"{mood.strip()} music", limit=10))
        deduped = _dedupe_tracks(pool)
        ranked = _rank_radio_tracks(deduped, seed_list, variety, mood, limit)
        filter_obj = getattr(state, "content_filter", None)
        if filter_obj and hasattr(filter_obj, "filter_tracks"):
            ranked = filter_obj.filter_tracks(ranked)
        return {
            "seeds": seed_list,
            "variety": variety.lower() if variety.lower() in _VARIETY_PROFILES else "blend",
            "mood": mood.lower() or "any",
            "tracks": ranked,
            "count": len(ranked),
        }

    @router.get("/video-counterpart", dependencies=user_auth)
    async def get_video_counterpart(
        title: str = "",
        artist: str = "",
        duration_s: float = 0.0,
        track_id: str = "",
    ) -> dict[str, Any]:
        q = f"{artist} {title} official video".strip()
        candidates = await _search_provider(state, q, limit=5) if q else []
        match = None
        title_l = title.strip().lower()
        artist_l = artist.strip().lower()
        for c in candidates:
            ct = str(c.get("title") or "").lower()
            ca = _track_artist(c).lower()
            if (title_l and title_l in ct) or (artist_l and artist_l in ca):
                match = c
                break
        if match is None and candidates:
            match = candidates[0]
        if match is None:
            return {
                "found": False,
                "track_id": track_id,
                "video_id": "",
                "stream_url": "",
                "offset_ms": 0,
                "title": title,
                "artist": artist,
            }
        v_dur = float(match.get("duration_s") or match.get("duration") or duration_s or 0.0)
        offset_ms = int(round((v_dur - duration_s) * 1000)) if (duration_s > 0 and v_dur > 0 and abs(v_dur - duration_s) < 60) else 0
        return {
            "found": True,
            "track_id": track_id,
            "video_id": str(match.get("video_id") or match.get("id") or ""),
            "stream_url": str(match.get("stream_url") or match.get("video_url") or ""),
            "artwork_url": str(match.get("artwork") or match.get("artwork_url") or ""),
            "title": str(match.get("title") or title),
            "artist": _track_artist(match) or artist,
            "duration_s": v_dur,
            "offset_ms": offset_ms,
        }

    @router.get("/related", dependencies=user_auth)
    async def get_related_tracks(
        title: str = "",
        artist: str = "",
        album: str = "",
        track_id: str = "",
        limit: int = Query(default=15, ge=1, le=50),
    ) -> dict[str, Any]:
        pool = await _gather_catalog_pool(state)
        if artist.strip():
            pool.extend(await _search_provider(state, artist.strip(), limit=10))
        deduped = _dedupe_tracks(pool)
        artist_l = artist.strip().lower()
        title_l = title.strip().lower()
        similar = [
            t
            for t in deduped
            if str(t.get("id") or "") != track_id
            and str(t.get("title") or "").strip().lower() != title_l
        ]
        # Prioritize same-artist tracks first, then broader pool
        similar.sort(key=lambda t: 0 if (artist_l and artist_l in _track_artist(t).lower()) else 1)
        credits = {
            "title": title,
            "primary_artist": artist,
            "album": album,
            "track_id": track_id,
            "contributors": [a.strip() for a in artist.split(",") if a.strip()],
        }
        return {
            "track_id": track_id,
            "similar_tracks": similar[:limit],
            "albums": [
                {"title": album, "artist": artist}
            ] if album.strip() else [],
            "credits": credits,
            "comments": [],
        }

    def _get_bookmarks_store() -> Any:
        from pathlib import Path

        from media_hub.music_bookmarks_store import MusicBookmarksStore

        existing = getattr(state, "music_bookmarks_store", None)
        if existing is None:
            data_dir = Path(getattr(state, "data_dir", "/tmp"))
            existing = MusicBookmarksStore(path=data_dir / "music_bookmarks.json", db=getattr(state, "db", None))
            state.music_bookmarks_store = existing
        return existing

    @router.get("/bookmarks", dependencies=user_auth)
    async def list_bookmarks(track_id: str = "") -> dict[str, Any]:
        return {"ok": True, "bookmarks": await _get_bookmarks_store().alist_bookmarks(track_id)}

    @router.post("/bookmarks", dependencies=user_auth)
    async def add_bookmark(payload: dict[str, Any]) -> dict[str, Any]:
        bm = await _get_bookmarks_store().aadd_bookmark(
            track_id=str(payload.get("track_id", "")),
            title=str(payload.get("title", "")),
            position_ms=int(payload.get("position_ms", 0)),
            note=str(payload.get("note", "")),
        )
        return {"ok": True, "bookmark": bm}

    @router.delete("/bookmarks/{bookmark_id}", dependencies=user_auth)
    async def delete_bookmark(bookmark_id: str) -> dict[str, Any]:
        return {"ok": await _get_bookmarks_store().adelete_bookmark(bookmark_id)}

    @router.get("/lyrics/offset", dependencies=user_auth)
    async def get_lyrics_offset(track_id: str = "") -> dict[str, Any]:
        val = await _get_bookmarks_store().aget_lyrics_offset(track_id)
        return {"ok": True, "track_id": track_id, "offset_ms": val}

    @router.put("/lyrics/offset", dependencies=user_auth)
    async def set_lyrics_offset(payload: dict[str, Any]) -> dict[str, Any]:
        val = await _get_bookmarks_store().aset_lyrics_offset(
            str(payload.get("track_id", "")),
            int(payload.get("offset_ms", 0)),
        )
        return {"ok": True, "offset_ms": val}

    @router.get("/smart-playlists", dependencies=user_auth)
    async def get_smart_playlists() -> dict[str, Any]:
        return {"ok": True, "playlists": await _get_bookmarks_store().aget_smart_playlists()}

    @router.put("/smart-playlists", dependencies=user_auth)
    async def put_smart_playlists(payload: dict[str, Any]) -> dict[str, Any]:
        items = payload.get("playlists") if isinstance(payload.get("playlists"), list) else []
        return {"ok": True, "playlists": await _get_bookmarks_store().aset_smart_playlists(items)}

    @router.get("/backup/export", dependencies=user_auth)
    async def export_music_backup() -> dict[str, Any]:
        return {"ok": True, "backup": await _get_bookmarks_store().aexport_state()}

    @router.post("/backup/import", dependencies=user_auth)
    async def import_music_backup(payload: dict[str, Any]) -> dict[str, Any]:
        result = await _get_bookmarks_store().aimport_state(payload)
        return {"ok": True, **result}

    @router.post("/stats/sync", dependencies=user_auth)
    async def sync_offline_stats(payload: dict[str, Any]) -> dict[str, Any]:
        import time as _time

        from media_hub.scrobbler import ScrobbleTrack

        events = payload.get("events") if isinstance(payload.get("events"), list) else []
        store = _get_bookmarks_store()
        stats_svc = getattr(state, "listening_stats", None)
        cache_svc = getattr(state, "cache", None)
        scrobble_q = getattr(state, "scrobble_queue", None)
        accepted = 0
        deduplicated = 0
        scrobbled = 0
        for ev in events:
            if not isinstance(ev, dict):
                continue
            eid = str(ev.get("event_id") or "").strip()
            if eid and await store.ais_event_synced(eid):
                deduplicated += 1
                continue
            track_id = str(ev.get("track_id") or "").strip()
            title = str(ev.get("title") or "").strip()
            artist = str(ev.get("artist") or "").strip()
            album = str(ev.get("album") or "").strip()
            listened_sec = max(0.0, float(ev.get("listened_sec") or 0.0))
            played_at = float(ev.get("timestamp") or ev.get("played_at") or _time.time())
            if eid:
                await store.amark_event_synced(
                    eid, track_id=track_id, title=title, artist=artist,
                    listened_sec=listened_sec, played_at=played_at,
                )
            if stats_svc is not None and (title or track_id):
                stats_svc.record(
                    track_id=track_id, title=title, artist=artist, album=album,
                    listened_sec=listened_sec, played_at=played_at,
                )
            if cache_svc is not None and callable(getattr(cache_svc, "record_play", None)) and (title or artist):
                try:
                    await cache_svc.record_play(
                        {"title": title or track_id, "artist": artist or "Unknown", "duration_s": listened_sec},
                        provider=str(ev.get("source") or "local"),
                    )
                except Exception as exc:  # noqa: BLE001
                    _LOGGER.debug("cache.record_play skipped during stats/sync: %s", exc)
            if scrobble_q is not None and listened_sec >= 30.0 and title and artist:
                try:
                    scrobble_q.enqueue(
                        ScrobbleTrack(
                            title=title, artist=artist, album=album,
                            duration_sec=int(listened_sec), started_at=int(played_at),
                        ),
                        target="lastfm",
                    )
                    scrobbled += 1
                except Exception as exc:  # noqa: BLE001
                    _LOGGER.debug("scrobble_queue.enqueue skipped during stats/sync: %s", exc)
            accepted += 1
        return {"ok": True, "accepted": accepted, "deduplicated": deduplicated, "scrobbled": scrobbled}

    return router
