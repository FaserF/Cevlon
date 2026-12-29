# SPDX-License-Identifier: GPL-3.0-only
"""Unified TV inline preview resolver and HMAC-signed HLS proxy (`/api/v1/media/preview/*`)."""

from __future__ import annotations

import base64
import hashlib
import hmac
import json
import logging
import os
import posixpath
import re
import secrets
import time
from collections.abc import Awaitable, Callable
from typing import Any
from urllib.parse import parse_qsl, quote, unquote, urlencode, urlparse

import httpx
from fastapi import APIRouter, Depends, HTTPException, Query
from fastapi.responses import Response

from .cinema_watch_party import pick_cinema_server, resolve_cinema_user_id, validate_cinema_id
from .jellyfin_auth import jellyfin_auth_headers
from .video_proxy import build_preview_metadata
from .video_proxy_helpers import extract_video_id
from .video_ytdlp_resolver import resolve_video_ytdlp

_LOGGER = logging.getLogger("media_hub.routes_preview")
_PREVIEW_CACHE_TTL_SEC = 180.0
_PREVIEW_TOKEN_TTL_SEC = 300
_PREVIEW_CACHE: dict[str, tuple[float, dict[str, Any]]] = {}
_PREVIEW_EPHEMERAL_SECRET = secrets.token_bytes(32)
_URI_ATTR_RE = re.compile(r'URI="([^"]+)"')
_SAFE_SUBPATH_RE = re.compile(r"^[A-Za-z0-9._/\-]+$")

PreviewResolverFn = Callable[[Any, dict[str, Any]], Awaitable[dict[str, Any]]]
_PREVIEW_RESOLVERS: dict[str, PreviewResolverFn] = {}


def register_preview_resolver(source_plugin: str, resolver: PreviewResolverFn) -> None:
    """Register a plugin-provided inline preview resolver by normalized plugin slug."""
    key = source_plugin.strip().lower()
    if key:
        _PREVIEW_RESOLVERS[key] = resolver


def unregister_preview_resolver(source_plugin: str) -> None:
    _PREVIEW_RESOLVERS.pop(source_plugin.strip().lower(), None)


def clear_preview_cache() -> None:
    _PREVIEW_CACHE.clear()


def _ms_to_ticks(ms: int) -> int:
    return max(0, int(ms)) * 10_000


def _mint_handoff_token(source_plugin: str, target_id: str) -> str:
    return f"prev_{source_plugin}_{target_id}_{secrets.token_urlsafe(12)}"


def _get_signing_secret(state: Any) -> bytes:
    raw = getattr(state, "jwt_secret", None)
    if isinstance(raw, bytes) and raw:
        return raw
    if isinstance(raw, str) and raw.strip():
        return raw.strip().encode("utf-8")
    env_secret = os.environ.get("PREVIEW_SIGNING_SECRET", "").strip()
    if env_secret:
        return env_secret.encode("utf-8")
    return _PREVIEW_EPHEMERAL_SECRET


def _mint_preview_token(state: Any, claims: dict[str, Any], ttl_sec: int = _PREVIEW_TOKEN_TTL_SEC) -> str:
    body = {**claims, "report_progress": False, "exp": int(time.time()) + ttl_sec}
    raw = json.dumps(body, separators=(",", ":"), sort_keys=True).encode("utf-8")
    b64 = base64.urlsafe_b64encode(raw).decode("ascii").rstrip("=")
    sig = hmac.new(_get_signing_secret(state), b64.encode("ascii"), hashlib.sha256).hexdigest()
    return f"{b64}.{sig}"


def _verify_preview_token(state: Any, token: str) -> dict[str, Any]:
    if not token or "." not in token:
        raise HTTPException(status_code=403, detail="Invalid preview token")
    b64, sig = token.rsplit(".", 1)
    expected = hmac.new(_get_signing_secret(state), b64.encode("ascii"), hashlib.sha256).hexdigest()
    if not hmac.compare_digest(sig, expected):
        raise HTTPException(status_code=403, detail="Invalid preview token")
    padded = b64 + "=" * (-len(b64) % 4)
    try:
        data = json.loads(base64.urlsafe_b64decode(padded).decode("utf-8"))
    except (ValueError, UnicodeDecodeError) as exc:
        raise HTTPException(status_code=403, detail="Invalid preview token") from exc
    if not isinstance(data, dict) or int(data.get("exp") or 0) <= int(time.time()):
        raise HTTPException(status_code=403, detail="Preview token expired")
    if data.get("report_progress") is not False:
        raise HTTPException(status_code=403, detail="Invalid preview token claims")
    return data


def _sanitize_query_pairs(query: str) -> list[tuple[str, str]]:
    pairs = [(k, v) for k, v in parse_qsl(query, keep_blank_values=False) if k.lower() != "api_key"]
    pairs = [(k, v) for k, v in pairs if k.lower() != "reportprogress"]
    pairs.append(("ReportProgress", "false"))
    return pairs


def _validate_preview_subpath(raw_path: str) -> tuple[str, str]:
    cleaned = raw_path.strip()
    if not cleaned:
        return "", ""
    if any(ch in cleaned for ch in ("\x00", "\\", "@")) or cleaned.startswith("//"):
        raise HTTPException(status_code=400, detail="Invalid preview path")
    parsed = urlparse(cleaned)
    if parsed.scheme or parsed.netloc:
        raise HTTPException(status_code=400, detail="External preview paths are not allowed")
    decoded_path = unquote(parsed.path)
    if any(ch in decoded_path for ch in ("\x00", "\\", ":")):
        raise HTTPException(status_code=400, detail="Invalid preview path")
    segments = [seg for seg in decoded_path.split("/") if seg != ""]
    if not segments or any(seg in {".", ".."} for seg in segments):
        raise HTTPException(status_code=400, detail="Invalid preview path")
    norm_path = posixpath.normpath("/".join(segments))
    if norm_path.startswith(("/", "..")) or not _SAFE_SUBPATH_RE.match(norm_path):
        raise HTTPException(status_code=400, detail="Invalid preview path")
    return norm_path, parsed.query


def _to_proxy_rel_path(uri: str, *, base_dir: str, item_id: str, srv_url: str) -> str | None:
    stripped = uri.strip()
    if not stripped:
        return None
    parsed = urlparse(stripped)
    if parsed.scheme or parsed.netloc:
        srv_parsed = urlparse(srv_url)
        if parsed.scheme != srv_parsed.scheme or parsed.netloc != srv_parsed.netloc:
            return None
        path_part = parsed.path
    else:
        path_part = parsed.path

    videos_prefix = f"/Videos/{item_id}/"
    videos_prefix_lower = videos_prefix.lower()
    if path_part.startswith("/"):
        if path_part.lower().startswith(videos_prefix_lower):
            rel = path_part[len(videos_prefix) :]
        else:
            return None
    else:
        rel = posixpath.join(base_dir, path_part) if base_dir else path_part

    norm = posixpath.normpath(unquote(rel)).lstrip("/")
    if not norm or norm.startswith("..") or "/../" in f"/{norm}" or not _SAFE_SUBPATH_RE.match(norm):
        return None
    query = urlencode(_sanitize_query_pairs(parsed.query))
    return f"{norm}?{query}" if query else norm


def _rewrite_hls_playlist(text: str, *, token: str, item_id: str, srv_url: str, current_path: str) -> str:
    base_dir = posixpath.dirname(current_path) if current_path else ""
    proxy_base = f"/api/v1/media/preview/stream/{quote(token, safe='')}"

    def _wrap(uri: str) -> str | None:
        rel = _to_proxy_rel_path(uri, base_dir=base_dir, item_id=item_id, srv_url=srv_url)
        if rel is None:
            return None
        return f"{proxy_base}?path={quote(rel, safe='')}"

    out_lines: list[str] = []
    for line in text.splitlines():
        stripped = line.strip()
        if not stripped:
            out_lines.append(line)
        elif stripped.startswith("#"):
            def _sub_attr(match: re.Match[str]) -> str:
                rewritten = _wrap(match.group(1))
                return f'URI="{rewritten}"' if rewritten else match.group(0)

            out_lines.append(_URI_ATTR_RE.sub(_sub_attr, line))
        else:
            rewritten = _wrap(stripped)
            if rewritten is not None:
                out_lines.append(rewritten)
    return "\n".join(out_lines) + ("\n" if text.endswith("\n") else "")


async def _resolve_jellyfin_preview(state: Any, req: dict[str, Any]) -> dict[str, Any]:
    raw_id = str(req.get("episode_id") or req.get("item_id") or "").strip()
    if not raw_id:
        raise HTTPException(status_code=400, detail="item_id or episode_id required for jellyfin preview")
    target_id = validate_cinema_id(raw_id, "item_id")
    srv = pick_cinema_server(state, str(req.get("server_id") or ""))
    if srv is None:
        raise HTTPException(status_code=503, detail="No Jellyfin cinema server configured")

    resume_ms = max(0, int(req.get("resume_position_ms") or 0))
    start_ticks = _ms_to_ticks(resume_ms)
    max_height = max(144, min(1080, int(req.get("max_height") or 720)))

    media_source_id = target_id
    play_session_id = ""
    try:
        async with httpx.AsyncClient(timeout=8.0) as client:
            uid = await resolve_cinema_user_id(client, srv)
            resp = await client.post(
                f"{srv['url']}/Items/{quote(target_id)}/PlaybackInfo",
                headers=jellyfin_auth_headers(srv["api_key"]),
                params={"UserId": uid} if uid else {},
                json={"MaxStreamingBitrate": 4_000_000},
            )
            if resp.status_code < 400 and isinstance(resp.json(), dict):
                data = resp.json()
                play_session_id = str(data.get("PlaySessionId") or "")
                sources = data.get("MediaSources") if isinstance(data.get("MediaSources"), list) else []
                if sources and isinstance(sources[0], dict):
                    media_source_id = str(sources[0].get("Id") or target_id)
    except (httpx.HTTPError, ValueError) as exc:
        _LOGGER.debug("Jellyfin PlaybackInfo probe fell back to direct HLS proxy: %s", exc)

    token = _mint_preview_token(
        state,
        {
            "server_id": str(srv.get("id") or req.get("server_id") or ""),
            "item_id": target_id,
            "media_source_id": media_source_id,
            "play_session_id": play_session_id,
            "start_ticks": start_ticks,
            "max_height": max_height,
        },
    )
    proxy_url = f"/api/v1/media/preview/stream/{quote(token, safe='')}"
    deep_link = f"faserf-app://cinema/play?id={quote(target_id)}&startMs={resume_ms}"
    return {
        "ok": True,
        "source_plugin": "jellyfin",
        "item_id": str(req.get("item_id") or target_id),
        "episode_id": str(req.get("episode_id") or ""),
        "resolved_item_id": target_id,
        "media_kind": str(req.get("media_kind") or "video"),
        "preview_available": True,
        "preview_kind": "hls",
        "preview_stream_url": proxy_url,
        "stream_url": proxy_url,
        "is_trailer": False,
        "muted": True,
        "suppress_progress_reporting": True,
        "start_position_ms": resume_ms,
        "start_time_ticks": start_ticks,
        "max_height": max_height,
        "storyboard": None,
        "handoff_token": _mint_handoff_token("jellyfin", target_id),
        "fullscreen_deep_link": deep_link,
    }


async def _resolve_video_preview_cached(
    vid: str,
    *,
    source_plugin: str,
    item_id: str,
    media_kind: str,
    resume_ms: int,
    max_height: int,
    pot_base_url: str = "",
    is_trailer: bool = False,
    deep_link_override: str | None = None,
) -> dict[str, Any]:
    cache_key = f"{source_plugin}:{vid}:{max_height}"
    now = time.monotonic()
    cached = _PREVIEW_CACHE.get(cache_key)
    if cached and (now - cached[0]) < _PREVIEW_CACHE_TTL_SEC:
        meta = dict(cached[1])
    else:
        resolved = await resolve_video_ytdlp(
            vid,
            audio_only=False,
            max_height=max_height,
            pot_base_url=pot_base_url,
        )
        meta = build_preview_metadata(
            vid,
            title=str((resolved or {}).get("title") or ""),
            channel_name=str((resolved or {}).get("channel_name") or ""),
            duration_ms=int((resolved or {}).get("duration_ms") or 0),
            stream_url=str((resolved or {}).get("url") or ""),
            formats=(resolved or {}).get("formats"),
        )
        _PREVIEW_CACHE[cache_key] = (now, meta)

    stream_url = str(meta.get("preview_stream_url") or "")
    has_stream = bool(stream_url)
    deep_link = deep_link_override or f"faserf-app://video/play?id={quote(vid)}&startMs={resume_ms}"
    return {
        "ok": True,
        "source_plugin": source_plugin,
        "item_id": item_id or vid,
        "episode_id": "",
        "resolved_item_id": vid,
        "media_kind": media_kind,
        "preview_available": bool(meta.get("preview_available")),
        "preview_kind": "stream" if has_stream else "storyboard",
        "preview_stream_url": stream_url,
        "stream_url": stream_url,
        "is_trailer": is_trailer,
        "thumbnail_url": meta.get("thumbnail_url", ""),
        "muted": True,
        "suppress_progress_reporting": True,
        "start_position_ms": resume_ms,
        "start_time_ticks": _ms_to_ticks(resume_ms),
        "max_height": max_height,
        "storyboard": meta.get("storyboard"),
        "handoff_token": _mint_handoff_token(source_plugin, vid),
        "fullscreen_deep_link": deep_link,
    }


async def _resolve_video_hub_preview(state: Any, req: dict[str, Any]) -> dict[str, Any]:
    raw_ref = str(req.get("item_id") or req.get("trailer_url") or "").strip()
    vid = extract_video_id(raw_ref)
    if not vid:
        raise HTTPException(status_code=400, detail="Valid YouTube video identifier required")
    opts = getattr(state, "options", None) or {}
    return await _resolve_video_preview_cached(
        vid,
        source_plugin="video-hub",
        item_id=str(req.get("item_id") or vid),
        media_kind=str(req.get("media_kind") or "video"),
        resume_ms=max(0, int(req.get("resume_position_ms") or 0)),
        max_height=max(144, min(1080, int(req.get("max_height") or 720))),
        pot_base_url=str(opts.get("bgutil_pot_base_url") or ""),
        is_trailer=False,
    )


async def _resolve_seerr_preview(state: Any, req: dict[str, Any]) -> dict[str, Any]:
    trailer_url = str(req.get("trailer_url") or "").strip()
    item_id = str(req.get("item_id") or "").strip()
    resume_ms = max(0, int(req.get("resume_position_ms") or 0))
    max_height = max(144, min(1080, int(req.get("max_height") or 720)))
    deep_link = f"faserf-app://cinema/play?id={quote(item_id)}"
    vid = extract_video_id(trailer_url) if trailer_url else None
    if vid:
        opts = getattr(state, "options", None) or {}
        return await _resolve_video_preview_cached(
            vid,
            source_plugin="seerr",
            item_id=item_id or vid,
            media_kind=str(req.get("media_kind") or "trailer"),
            resume_ms=resume_ms,
            max_height=max_height,
            pot_base_url=str(opts.get("bgutil_pot_base_url") or ""),
            is_trailer=True,
            deep_link_override=f"faserf-app://cinema/play?id={quote(item_id or vid)}",
        )
    has_http = trailer_url.startswith(("http://", "https://"))
    return {
        "ok": True,
        "source_plugin": "seerr",
        "item_id": item_id,
        "episode_id": str(req.get("episode_id") or ""),
        "resolved_item_id": item_id,
        "media_kind": str(req.get("media_kind") or "trailer"),
        "preview_available": has_http,
        "preview_kind": "stream" if has_http else "none",
        "preview_stream_url": trailer_url if has_http else "",
        "stream_url": trailer_url if has_http else "",
        "is_trailer": True,
        "muted": True,
        "suppress_progress_reporting": True,
        "start_position_ms": resume_ms,
        "start_time_ticks": _ms_to_ticks(resume_ms),
        "max_height": max_height,
        "storyboard": None,
        "handoff_token": _mint_handoff_token("seerr", item_id or "trailer") if has_http else "",
        "fullscreen_deep_link": deep_link,
    }


def _register_builtin_resolvers() -> None:
    register_preview_resolver("jellyfin", _resolve_jellyfin_preview)
    register_preview_resolver("video-hub", _resolve_video_hub_preview)
    register_preview_resolver("youtube", _resolve_video_hub_preview)
    register_preview_resolver("seerr", _resolve_seerr_preview)


_register_builtin_resolvers()


def build_preview_router(state: Any, get_user: Any) -> APIRouter:
    """Create the unified TV inline preview resolver and signed HLS proxy router."""
    router = APIRouter(tags=["media-preview"])
    user_auth = [Depends(get_user)]

    @router.get("/api/v1/media/preview/resolve", dependencies=user_auth)
    async def resolve_inline_preview(
        item_id: str = Query(""),
        source_plugin: str = Query(""),
        media_kind: str = Query("video"),
        episode_id: str = Query(""),
        trailer_url: str = Query(""),
        resume_position_ms: int = Query(0, ge=0),
        max_height: int = Query(720, ge=144, le=1080),
        server_id: str = Query(""),
    ) -> dict[str, Any]:
        plugin_key = source_plugin.strip().lower()
        resolver = _PREVIEW_RESOLVERS.get(plugin_key)
        if resolver is None:
            raise HTTPException(status_code=404, detail=f"No preview resolver registered for '{plugin_key}'")
        req = {
            "item_id": item_id.strip(),
            "source_plugin": plugin_key,
            "media_kind": media_kind.strip().lower() or "video",
            "episode_id": episode_id.strip(),
            "trailer_url": trailer_url.strip(),
            "resume_position_ms": resume_position_ms,
            "max_height": max_height,
            "server_id": server_id.strip(),
        }
        return await resolver(state, req)

    @router.get("/api/v1/media/preview/stream/{token}")
    async def proxy_preview_stream(token: str, path: str = Query("")) -> Response:
        claims = _verify_preview_token(state, token)
        item_id = validate_cinema_id(str(claims.get("item_id") or ""), "item_id")
        srv = pick_cinema_server(state, str(claims.get("server_id") or ""))
        if srv is None:
            raise HTTPException(status_code=503, detail="No Jellyfin cinema server configured")

        sub_path, sub_query = _validate_preview_subpath(path)
        srv_url = str(srv["url"]).rstrip("/")
        if not sub_path:
            upstream_url = f"{srv_url}/Videos/{quote(item_id)}/master.m3u8"
            params: list[tuple[str, str]] = [
                ("MediaSourceId", str(claims.get("media_source_id") or item_id)),
                ("DeviceId", "cevlon-tv-preview"),
                ("MaxHeight", str(int(claims.get("max_height") or 720))),
                ("StartTimeTicks", str(int(claims.get("start_ticks") or 0))),
                ("ReportProgress", "false"),
            ]
            psid = str(claims.get("play_session_id") or "")
            if psid:
                params.append(("PlaySessionId", psid))
        else:
            upstream_url = f"{srv_url}/Videos/{quote(item_id)}/{sub_path}"
            params = _sanitize_query_pairs(sub_query)

        try:
            async with httpx.AsyncClient(timeout=15.0, follow_redirects=False) as client:
                resp = await client.get(
                    upstream_url,
                    params=params,
                    headers=jellyfin_auth_headers(srv["api_key"]),
                )
        except httpx.HTTPError as exc:
            _LOGGER.warning("Preview stream proxy error for %s: %s", item_id, exc)
            raise HTTPException(status_code=502, detail="Upstream preview stream failed") from exc

        if resp.status_code >= 300:
            raise HTTPException(status_code=resp.status_code if resp.status_code < 500 else 502, detail="Preview stream unavailable")

        content_type = resp.headers.get("content-type", "application/octet-stream")
        is_playlist = "mpegurl" in content_type.lower() or (sub_path or "master.m3u8").lower().endswith(".m3u8")
        if is_playlist:
            rewritten = _rewrite_hls_playlist(
                resp.text,
                token=token,
                item_id=item_id,
                srv_url=srv_url,
                current_path=sub_path,
            )
            return Response(
                content=rewritten,
                media_type="application/vnd.apple.mpegurl",
                headers={"Cache-Control": "no-store"},
            )
        return Response(
            content=resp.content,
            media_type=content_type,
            headers={"Cache-Control": "no-store"},
        )

    return router


__all__ = [
    "PreviewResolverFn",
    "build_preview_router",
    "clear_preview_cache",
    "register_preview_resolver",
    "unregister_preview_resolver",
]
