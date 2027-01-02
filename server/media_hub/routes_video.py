# SPDX-License-Identifier: GPL-3.0-only
"""Video feed, search, stream resolution, proxy, DASH manifest, preview, enhancements, and sync routes."""

from __future__ import annotations

import asyncio
import json
import logging
import re
from typing import Any
from urllib.parse import quote

import httpx
from fastapi import APIRouter, Depends, HTTPException, Query, Request
from fastapi.responses import Response

from .routes_video_sync import build_video_sync_router
from .sponsorblock import ALL_SPONSORBLOCK_CATEGORIES
from .video_enhancement_routes import attach_video_enhancement_routes
from .video_enhancements import (
    fetch_dearrow,
    fetch_ryd,
    fetch_sponsor_segments,
    load_signed_runtime_config,
)
from .video_feed_routes import attach_video_feed_routes
from .video_innertube_fallback import resolve_video_innertube
from .video_proxy_helpers import (
    build_synthetic_dash_mpd,
    extract_piped_tracks,
    extract_video_id,
    filter_video_streams,
    is_allowed_video_proxy_url,
    pick_best_piped_stream,
    proxy_video_stream,
)
from .video_ytdlp_resolver import (
    get_pot_base_url,
    is_ytdlp_available,
    resolve_video_ytdlp,
)
from .youtube_jellyfin_adapter import (
    resolve_youtube_backend,
    try_plugin_resolve,
)

_LOGGER = logging.getLogger("media_hub.routes_video")
_DEFAULT_PIPED_BASES: tuple[str, ...] = ("https://pipedapi.kavin.rocks",)
_QUALITY_MAP = {
    "480p": 480,
    "720p": 720,
    "1080p": 1080,
    "1440p": 1440,
    "2160p": 2160,
    "4k": 2160,
    "4320p": 4320,
    "8k": 4320,
}


def _piped_bases(state: Any) -> list[str]:
    custom = str(state.options.get("piped_api_url") or "").strip().rstrip("/")
    bases = [custom] if custom.startswith(("http://", "https://")) else []
    for base in _DEFAULT_PIPED_BASES:
        if base not in bases:
            bases.append(base)
    return bases


def _effective_max_height(max_height: int, quality: str) -> int:
    q = quality.strip().lower()
    if q in _QUALITY_MAP:
        return min(max_height, _QUALITY_MAP[q]) if max_height != 2160 else _QUALITY_MAP[q]
    m = re.match(r"^(\d{3,4})p?$", q)
    return max(144, min(4320, int(m.group(1)))) if m else max_height


def build_video_router(state: Any, get_user: Any) -> APIRouter:
    """Create `/api/v1/video/*` routes for stream resolution, feeds, proxy, manifest, enhancements, and sync."""
    router = APIRouter(prefix="/api/v1/video")
    user_auth = [Depends(get_user)]
    current_user = Depends(get_user)

    async def _resolve_core(
        raw_id: str,
        *,
        audio_only: bool = False,
        max_height: int = 2160,
        quality: str = "",
        codec: str = "",
        original_audio: bool = True,
        with_enhancements: bool = True,
    ) -> dict[str, Any]:
        video_id = extract_video_id(raw_id)
        if not video_id:
            raise HTTPException(status_code=400, detail="Invalid video identifier")
        eff_height = _effective_max_height(max_height, quality)
        if resolve_youtube_backend(state) == "jellyfin_plugin":
            delegated = await try_plugin_resolve(
                state,
                video_id,
                audio_only=audio_only,
                max_height=eff_height,
                with_enhancements=with_enhancements,
            )
            if delegated is not None:
                return delegated
        ext_ans = await asyncio.to_thread(
            state.extensions.call_ordered, "video-source", {"id": video_id, "url": raw_id}
        )

        async with httpx.AsyncClient(timeout=10.0, follow_redirects=True) as client:
            sponsor_task = asyncio.create_task(fetch_sponsor_segments(client, video_id)) if with_enhancements else None
            dearrow_task = asyncio.create_task(fetch_dearrow(client, video_id)) if with_enhancements else None
            ryd_task = asyncio.create_task(fetch_ryd(client, video_id)) if with_enhancements else None
            try:
                stream_url, mime_type, title, channel, channel_id = "", "", "", "", ""
                headers: dict[str, str] = {}
                duration_ms, is_live, source_tier = 0, False, "none"
                thumbnail = f"https://i.ytimg.com/vi/{video_id}/hqdefault.jpg"
                formats, audio_tracks, subtitles, chapters = [], [], [], []

                tried_tiers: list[str] = []
                if ext_ans and isinstance(ext_ans.get("result"), dict):
                    tried_tiers.append("extension")
                    res = ext_ans["result"]
                    stream_url = str(res.get("url") or "").strip()
                    if stream_url:
                        source_tier = "extension"
                        mime_type = str(res.get("mime_type") or "")
                        if isinstance(res.get("headers"), dict):
                            headers = {str(k): str(v) for k, v in res["headers"].items() if k and v is not None}
                        title, channel, channel_id = (
                            str(res.get("title") or ""),
                            str(res.get("channel_name") or ""),
                            str(res.get("channel_id") or ""),
                        )
                        duration_ms, thumbnail, is_live = (
                            int(res.get("duration_ms") or 0),
                            str(res.get("thumbnail_url") or thumbnail),
                            bool(res.get("is_live", False)),
                        )
                        formats = list(res.get("formats") or []) if isinstance(res.get("formats"), list) else []
                        audio_tracks = (
                            list(res.get("audio_tracks") or []) if isinstance(res.get("audio_tracks"), list) else []
                        )
                        subtitles = list(res.get("subtitles") or []) if isinstance(res.get("subtitles"), list) else []
                        chapters = list(res.get("chapters") or []) if isinstance(res.get("chapters"), list) else []

                if not stream_url:
                    tried_tiers.append("ytdlp")
                    ytdlp_res = await resolve_video_ytdlp(
                        video_id,
                        audio_only=audio_only,
                        max_height=eff_height,
                        pot_base_url=str(state.options.get("bgutil_pot_base_url") or ""),
                    )
                    if ytdlp_res and str(ytdlp_res.get("url") or "").strip():
                        source_tier = "ytdlp"
                        stream_url = str(ytdlp_res["url"]).strip()
                        mime_type = str(ytdlp_res.get("mime_type") or "")
                        headers = dict(ytdlp_res.get("headers") or {})
                        title = str(ytdlp_res.get("title") or title)
                        channel = str(ytdlp_res.get("channel_name") or channel)
                        channel_id = str(ytdlp_res.get("channel_id") or channel_id)
                        duration_ms = int(ytdlp_res.get("duration_ms") or 0)
                        thumbnail = str(ytdlp_res.get("thumbnail_url") or thumbnail)
                        is_live = bool(ytdlp_res.get("is_live", False))
                        formats = list(ytdlp_res.get("formats") or [])
                        audio_tracks = list(ytdlp_res.get("audio_tracks") or [])
                        subtitles = list(ytdlp_res.get("subtitles") or [])
                        chapters = list(ytdlp_res.get("chapters") or [])

                if not stream_url:
                    tried_tiers.append("innertube")
                    it_res = await resolve_video_innertube(
                        video_id, audio_only=audio_only, max_height=eff_height, client=client
                    )
                    if it_res and str(it_res.get("url") or "").strip():
                        source_tier, stream_url = str(it_res.get("source") or "innertube"), str(it_res["url"]).strip()
                        mime_type, headers = str(it_res.get("mime_type") or ""), dict(it_res.get("headers") or {})
                        title, channel = str(it_res.get("title") or title), str(it_res.get("channel_name") or channel)
                        channel_id, duration_ms = (
                            str(it_res.get("channel_id") or channel_id),
                            int(it_res.get("duration_ms") or 0),
                        )
                        thumbnail, is_live = (
                            str(it_res.get("thumbnail_url") or thumbnail),
                            bool(it_res.get("is_live", False)),
                        )
                        formats, audio_tracks = list(it_res.get("formats") or []), list(it_res.get("audio_tracks") or [])

                if not stream_url:
                    tried_tiers.append("piped")
                    for base in _piped_bases(state):
                        try:
                            resp = await client.get(f"{base}/streams/{quote(video_id)}", timeout=4.0)
                            if resp.status_code != 200:
                                continue
                            data = resp.json()
                            if not isinstance(data, dict):
                                continue
                            stream_url, mime_type = pick_best_piped_stream(data)
                            if stream_url:
                                source_tier = "piped"
                                title, channel = str(data.get("title") or title), str(data.get("uploader") or channel)
                                duration_ms = max(0, int(data.get("duration") or 0)) * 1000
                                thumbnail = str(data.get("thumbnailUrl") or thumbnail)
                                is_live = bool(data.get("livestream", False))
                                formats, audio_tracks = extract_piped_tracks(data)
                                break
                        except (httpx.HTTPError, ValueError, TypeError) as exc:
                            _LOGGER.debug("Piped stream resolve failed via %s for %s: %s", base, video_id, exc)

                segments, dearrow, ryd = (
                    await asyncio.gather(sponsor_task, dearrow_task, ryd_task)
                    if (sponsor_task and dearrow_task and ryd_task)
                    else ([], {}, {})
                )
            finally:
                pending = [t for t in (sponsor_task, dearrow_task, ryd_task) if t is not None and not t.done()]
                for t in pending:
                    t.cancel()
                if pending:
                    await asyncio.gather(*pending, return_exceptions=True)

        if original_audio and audio_tracks:
            audio_tracks = sorted(
                audio_tracks,
                key=lambda t: (
                    not bool(t.get("is_original")),
                    not bool(t.get("is_default")),
                    -int(t.get("bitrate_kbps") or 0),
                ),
            )
        video_streams = filter_video_streams(formats, eff_height, codec)
        hls_url = (
            stream_url
            if mime_type == "application/x-mpegURL" or ".m3u8" in stream_url
            else next(
                (
                    str(f.get("url"))
                    for f in formats
                    if isinstance(f, dict) and str(f.get("mime_type") or "") == "application/x-mpegURL"
                ),
                "",
            )
        )
        dash_url = (
            f"/api/v1/video/manifest/{video_id}.mpd"
            if (video_streams and audio_tracks)
            else next(
                (
                    str(f.get("url"))
                    for f in formats
                    if isinstance(f, dict) and str(f.get("mime_type") or "") == "application/dash+xml"
                ),
                "",
            )
        )
        proxy_url = (
            f"/api/v1/video/proxy?url={quote(stream_url, safe='')}"
            if stream_url and is_allowed_video_proxy_url(stream_url)
            else ""
        )
        low_stream = stream_url.lower()
        is_ip_bound = "googlevideo.com" in low_stream and ("&ip=" in low_stream or "?ip=" in low_stream)
        recommended_url = proxy_url if (is_ip_bound and proxy_url) else stream_url
        watch_url = f"https://www.youtube.com/watch?v={video_id}"
        return {
            "resolved": bool(stream_url),
            "source_tier": source_tier,
            "sourceTier": source_tier,
            "tried_tiers": tried_tiers,
            "error_detail": ""
            if stream_url
            else f"Unable to resolve stream across tiers: {', '.join(tried_tiers) or 'none'}",
            "video_id": video_id,
            "videoId": video_id,
            "stream_url": stream_url,
            "streamUrl": stream_url,
            "proxy_stream_url": proxy_url,
            "recommended_stream_url": recommended_url,
            "is_ip_bound": is_ip_bound,
            "mime_type": mime_type,
            "mimeType": mime_type,
            "headers": headers,
            "title": title,
            "channel_name": channel,
            "channelName": channel,
            "channel_id": channel_id,
            "channelId": channel_id,
            "thumbnail_url": thumbnail,
            "thumbnailUrl": thumbnail,
            "duration_ms": duration_ms,
            "durationSec": duration_ms // 1000,
            "is_live": is_live,
            "isLive": is_live,
            "watch_url": watch_url,
            "watchUrl": watch_url,
            "max_height": eff_height,
            "codec": codec.strip().lower() or "auto",
            "original_audio": original_audio,
            "audio_only": audio_only,
            "audio_language": str(audio_tracks[0].get("language") or "") if audio_tracks else "",
            "formats": formats,
            "video_streams": video_streams,
            "videoStreams": video_streams,
            "audio_tracks": audio_tracks,
            "audioTracks": audio_tracks,
            "subtitles": subtitles,
            "chapters": chapters,
            "dash_manifest_url": dash_url,
            "dashManifestUrl": dash_url,
            "hls_manifest_url": hls_url,
            "hlsManifestUrl": hls_url,
            "hls_url": hls_url,
            "sponsor_segments": segments,
            "dearrow": dearrow,
            "dearrow_title": str(dearrow.get("title") or "") if isinstance(dearrow, dict) else "",
            "dearrow_thumbnail_url": str(dearrow.get("thumbnail_url") or "") if isinstance(dearrow, dict) else "",
            "ryd": ryd,
        }

    @router.get("/resolve", dependencies=user_auth)
    async def resolve_video(
        id: str = Query(..., min_length=1),
        audio_only: bool = Query(False),
        max_height: int = Query(2160, ge=144, le=4320),
        quality: str = Query(""),
        codec: str = Query(""),
        original_audio: bool = Query(True),
    ) -> dict[str, Any]:
        return await _resolve_core(
            id,
            audio_only=audio_only,
            max_height=max_height,
            quality=quality,
            codec=codec,
            original_audio=original_audio,
        )

    @router.get("/playback/{video_id}", dependencies=user_auth)
    async def playback_video(
        video_id: str,
        audio_only: bool = Query(False),
        max_height: int = Query(2160, ge=144, le=4320),
        quality: str = Query(""),
        codec: str = Query(""),
        original_audio: bool = Query(True),
    ) -> dict[str, Any]:
        return await _resolve_core(
            video_id,
            audio_only=audio_only,
            max_height=max_height,
            quality=quality,
            codec=codec,
            original_audio=original_audio,
        )

    @router.get("/manifest/{video_id}.mpd", dependencies=user_auth)
    async def video_dash_manifest(
        video_id: str,
        max_height: int = Query(2160, ge=144, le=4320),
        codec: str = Query(""),
        original_audio: bool = Query(True),
    ) -> Response:
        resolved = await _resolve_core(
            video_id, max_height=max_height, codec=codec, original_audio=original_audio, with_enhancements=False
        )
        mpd = build_synthetic_dash_mpd(
            resolved["video_id"],
            resolved["video_streams"] or resolved["formats"],
            resolved["audio_tracks"],
            duration_ms=int(resolved["duration_ms"] or 0),
            subtitles=resolved["subtitles"],
        )
        if not mpd:
            raise HTTPException(status_code=404, detail="No adaptive streams available for DASH manifest.")
        return Response(
            content=mpd,
            media_type="application/dash+xml",
            headers={"Cache-Control": "private, max-age=120", "Access-Control-Allow-Origin": "*"},
        )

    @router.get("/proxy", dependencies=user_auth)
    @router.head("/proxy", dependencies=user_auth, include_in_schema=False)
    async def video_stream_proxy(request: Request, url: str = Query(..., min_length=1)) -> Response:
        return await proxy_video_stream(request, url)

    attach_video_feed_routes(router, state, user_auth, current_user, _piped_bases)

    @router.get("/config", dependencies=user_auth)
    async def video_config() -> dict[str, Any]:
        import hashlib

        from .routes_accounts_helpers import get_oauth_config_store

        cfg, sha256 = load_signed_runtime_config()
        oauth_cfg = get_oauth_config_store(state).get()
        if oauth_cfg.get("google_oauth_client_id") and not cfg.get("oauthClientId"):
            cfg = {**cfg, "oauthClientId": oauth_cfg["google_oauth_client_id"]}
            canonical = json.dumps(cfg, sort_keys=True, separators=(",", ":")).encode("utf-8")
            sha256 = hashlib.sha256(canonical).hexdigest()
        pot_url = get_pot_base_url(str(state.options.get("bgutil_pot_base_url") or ""))
        sidecar_ok = is_ytdlp_available()
        return {
            "config": cfg,
            "payload": json.dumps(cfg, sort_keys=True, separators=(",", ":")),
            "profiles": cfg.get("profiles") or [],
            "version": str(cfg.get("version") or ""),
            "updated_at": str(cfg.get("updated_at") or ""),
            "updatedAt": str(cfg.get("updatedAt") or cfg.get("updated_at") or ""),
            "innertubeBaseUrl": str(cfg.get("innertubeBaseUrl") or "https://www.youtube.com/youtubei/v1"),
            "pipedFallbackInstances": list(cfg.get("pipedFallbackInstances") or _piped_bases(state)),
            "sha256": sha256,
            "sidecar_available": sidecar_ok,
            "sidecar_ok": sidecar_ok,
            "engine": "ytdlp" if sidecar_ok else "piped",
            "pot_provider_configured": bool(pot_url),
            "sponsor_rules_count": len(ALL_SPONSORBLOCK_CATEGORIES),
        }

    @router.post("/potoken", dependencies=user_auth)
    async def video_potoken(payload: dict[str, Any] | None = None) -> dict[str, Any]:
        import os

        body = payload if isinstance(payload, dict) else {}
        po_token = os.environ.get("INNERTUBE_PO_TOKEN", "").strip()
        visitor_data = str(body.get("visitor_data") or os.environ.get("INNERTUBE_VISITOR_DATA", "")).strip()
        ttl_sec = int(os.environ.get("INNERTUBE_PO_TOKEN_TTL_SEC", "21600") or 21600)
        return {
            "configured": bool(po_token),
            "poToken": po_token,
            "po_token": po_token,
            "visitorData": visitor_data,
            "visitor_data": visitor_data,
            "expiresIn": ttl_sec,
            "expires_in": ttl_sec,
        }

    @router.get("/suggest", dependencies=user_auth)
    async def video_suggest(q: str = Query(..., min_length=1, max_length=120)) -> dict[str, Any]:
        from .video_innertube_fallback import fetch_youtube_suggestions

        suggestions = await fetch_youtube_suggestions(q)
        return {"query": q, "suggestions": suggestions}

    attach_video_enhancement_routes(router, state, user_auth, _piped_bases)
    router.include_router(build_video_sync_router(state, get_user))
    return router
