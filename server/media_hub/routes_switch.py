# SPDX-License-Identifier: GPL-3.0-only
"""Cevlon Hub endpoints for Nintendo Switch CFW clients (bootstrap, registry, audio proxy)."""

from __future__ import annotations

import asyncio
import ipaddress
import os
import shutil
from collections.abc import AsyncIterator, Callable
from typing import Any
from urllib.parse import urlparse

import aiohttp
from fastapi import APIRouter, Depends, HTTPException, Query, Request
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, Field
from server.security_utils import validate_outbound_url

from .music_spotify_bridge import resolve_music_fallback_async
from .source_waterfall import SourceCandidate, resolve_waterfall_async
from .switch_device_store import SwitchDeviceStore


class SwitchRegisterRequest(BaseModel):
    device_id: str = Field(..., min_length=1, max_length=128)
    device_name: str = Field(default="Nintendo Switch", max_length=255)
    app_version: str = Field(default="", max_length=64)
    ulaunch_active: bool = False
    bg_music_active: bool = False
    bg_music_title: str = Field(default="", max_length=255)
    capabilities: list[str] = Field(default_factory=list)


def _configured_private_audio_hosts(state: Any) -> list[str]:
    hosts = [h.strip().lower() for h in os.getenv("SWITCH_PROXY_ALLOWED_HOSTS", "").split(",") if h.strip()]
    opts = getattr(state, "options", None)
    for raw_u in (
        opts.get("jellyfin_url") if isinstance(opts, dict) else None,
        os.getenv("JELLYFIN_URL"),
        os.getenv("JELLYFIN_INTERNAL_URL"),
    ):
        host = (urlparse(str(raw_u or "").strip()).hostname or "").lower()
        if host and host not in hosts:
            hosts.append(host)
    return hosts


def _validate_switch_audio_url(target_url: str, *, allow_private: bool, state: Any) -> str:
    try:
        return validate_outbound_url(target_url, allow_private=False)
    except ValueError:
        if not allow_private:
            raise
        return validate_outbound_url(
            target_url,
            allowed_hosts=_configured_private_audio_hosts(state),
            allow_private=True,
        )


def _is_safe_audio_url(raw_url: str, *, allow_private: bool = False) -> bool:
    """Validate audio proxy URLs against non-HTTP schemes and cloud metadata endpoints."""
    parsed = urlparse(raw_url.strip())
    if parsed.scheme not in ("http", "https") or not parsed.hostname:
        return False
    host = parsed.hostname.strip().lower()
    if host in ("localhost", "metadata.google.internal", "metadata"):
        return False
    try:
        ip = ipaddress.ip_address(host)
    except ValueError:
        return True
    if ip.is_link_local or ip.is_loopback or ip.is_multicast or ip.is_unspecified:
        return False
    if ip.is_private and not allow_private:
        return False
    return True


def _resolve_mqtt_public_config(state: Any) -> dict[str, Any]:
    broker = getattr(getattr(getattr(state, "mqtt_companion", None), "bus", None), "_broker_info", {}) or {}
    host = str(broker.get("host") or os.getenv("MQTT_HOST", "")).strip()
    port = int(broker.get("port") or os.getenv("MQTT_PORT", "1883"))
    enabled = bool(getattr(getattr(state, "mqtt_companion", None), "enabled", False)) and bool(host)
    return {
        "enabled": enabled,
        "host": host,
        "port": port,
        "topic_prefix": "cevlon/device",
    }


async def resolve_track_audio_url(state: Any, track_id: str) -> str:
    """Resolve a track ID to a stream URL via explicit hook, DB cache, or Hub waterfall."""
    clean_id = track_id.strip()
    if not clean_id:
        return ""
    resolver = getattr(state, "resolve_audio_url", None)
    if callable(resolver):
        return str(await resolver(clean_id) or "").strip()

    db = getattr(state, "db", None)
    if db is not None and hasattr(db, "fetch_one"):
        row = await db.fetch_one(
            "SELECT best_url FROM track_stats WHERE canonical_key = ? OR isrc = ?",
            (clean_id, clean_id),
        )
        if row and str(row.get("best_url") or "").strip():
            return str(row["best_url"]).strip()

    track = {"id": clean_id, "track_id": clean_id, "title": clean_id}
    ext_cand: SourceCandidate | None = None
    extensions = getattr(state, "extensions", None)
    if extensions is not None and hasattr(extensions, "call_ordered"):
        ans = await asyncio.to_thread(extensions.call_ordered, "audio-source", track)
        if ans and isinstance(ans.get("result"), dict):
            res = ans["result"]
            ext_cand = SourceCandidate(
                tier="mediahub_extension",
                provider=str(ans.get("extension_id") or "extension"),
                stream_url=str(res.get("url") or ""),
                codec=str(res.get("codec") or "opus"),
                bitrate_kbps=int(res.get("bitrate") or res.get("bitrate_kbps") or 160),
                lossless=str(res.get("quality") or "").lower() in ("flac", "lossless"),
            )
    best = await resolve_waterfall_async(track, extension_candidate=ext_cand)
    if best and best.stream_url:
        return str(best.stream_url).strip()
    if ext_cand and ext_cand.stream_url:
        return str(ext_cand.stream_url).strip()
    fallback = await resolve_music_fallback_async(state, track)
    if fallback and isinstance(fallback.get("result"), dict):
        return str(fallback["result"].get("url") or "").strip()
    return ""


def build_switch_router(state: Any, resolve_user: Callable[[Request], Any]) -> APIRouter:
    """Build `/api/v1/switch/*` routes consumed by the Switch TV app and audio sysmodule."""
    router = APIRouter(prefix="/api/v1/switch", tags=["switch"])
    user_auth = [Depends(resolve_user)]

    def _store() -> SwitchDeviceStore:
        store = getattr(state, "switch_device_store", None)
        if store is None:
            store = SwitchDeviceStore(getattr(state, "db", None))
            state.switch_device_store = store
        return store

    @router.get("/bootstrap", dependencies=user_auth)
    async def switch_bootstrap() -> dict[str, Any]:
        """Return non-secret Switch discovery config (MQTT endpoint + enabled capabilities)."""
        options = getattr(state, "options", {}) or {}
        caps = ["ha_mqtt", "music", "libtesla_hud"]
        if str(options.get("jellyfin_url") or "").strip():
            caps.append("jellyfin")
        caps.append("youtube")
        return {
            "hub_version": str(getattr(state, "version", "0.0.0")),
            "mqtt": _resolve_mqtt_public_config(state),
            "capabilities": caps,
            "endpoints": {
                "switch_register": "/api/v1/switch/register",
                "switch_devices": "/api/v1/switch/devices",
                "jellyfin_continue_watching": "/api/v1/cinema/continue-watching",
                "cinema_search": "/api/v1/cinema/search",
                "jellyfin_playback": "/api/v1/cinema/playback/{item_id}",
                "youtube_search": "/api/v1/video/search",
                "youtube_playback": "/api/v1/video/playback/{video_id}",
                "music_library": "/api/v1/library",
                "music_radio": "/api/v1/music/radio-tuner",
                "music_resolve": "/api/v1/resolve/audio",
                "audio_stream": "/api/v1/switch/audio-stream",
            },
        }

    @router.post("/register", dependencies=user_auth)
    async def switch_register(req: SwitchRegisterRequest) -> dict[str, Any]:
        """Persist or refresh a paired Nintendo Switch device record in the Hub DB."""
        if getattr(state, "db", None) is None:
            raise HTTPException(status_code=503, detail="Database backend unavailable.")
        record = await _store().upsert_device(
            device_id=req.device_id,
            device_name=req.device_name,
            app_version=req.app_version,
            ulaunch_active=req.ulaunch_active,
            bg_music_active=req.bg_music_active,
            bg_music_title=req.bg_music_title,
            capabilities=req.capabilities,
        )
        return {"ok": True, "device": record}

    @router.get("/devices", dependencies=user_auth)
    async def switch_devices() -> dict[str, Any]:
        """List registered Nintendo Switch devices from the Hub DB."""
        if getattr(state, "db", None) is None:
            return {"devices": []}
        return {"devices": await _store().list_devices()}

    @router.get("/audio-stream", dependencies=user_auth)
    async def switch_audio_stream(
        url: str = Query(default="", description="Direct HTTP(S) audio source URL"),
        track_id: str = Query(default="", description="Optional Hub music track identifier"),
        fmt: str = Query(default="pcm", pattern="^(pcm|mp3)$"),
    ) -> StreamingResponse:
        """Proxy audio as lightweight S16LE PCM (or MP3) for the 2 MB Switch audio sysmodule."""
        target_url = url.strip()
        if not target_url and track_id.strip():
            target_url = await resolve_track_audio_url(state, track_id)
        if not target_url:
            raise HTTPException(status_code=400, detail="Provide 'url' or resolvable 'track_id'.")

        allow_private = str(os.getenv("SWITCH_PROXY_ALLOW_PRIVATE", "")).lower() in ("1", "true", "yes")
        if not _is_safe_audio_url(target_url, allow_private=allow_private):
            raise HTTPException(status_code=400, detail="Audio stream URL is not allowed.")
        try:
            safe_target_url = _validate_switch_audio_url(target_url, allow_private=allow_private, state=state)
        except ValueError as exc:
            raise HTTPException(status_code=400, detail="Audio stream URL is not allowed.") from exc

        ffmpeg_bin = shutil.which("ffmpeg")
        if ffmpeg_bin:
            out_args = (
                ["-f", "s16le", "-acodec", "pcm_s16le", "-ar", "48000", "-ac", "2", "pipe:1"]
                if fmt == "pcm"
                else ["-f", "mp3", "-b:a", "128k", "pipe:1"]
            )
            media_type = "audio/L16" if fmt == "pcm" else "audio/mpeg"
            proc = await asyncio.create_subprocess_exec(
                ffmpeg_bin,
                "-hide_banner",
                "-loglevel",
                "error",
                "-i",
                safe_target_url,
                *out_args,
                stdout=asyncio.subprocess.PIPE,
                stderr=asyncio.subprocess.DEVNULL,
            )

            async def _ffmpeg_chunks() -> AsyncIterator[bytes]:
                assert proc.stdout is not None
                try:
                    while True:
                        chunk = await proc.stdout.read(16384)
                        if not chunk:
                            break
                        yield chunk
                finally:
                    if proc.returncode is None:
                        proc.kill()
                        await proc.wait()

            return StreamingResponse(_ffmpeg_chunks(), media_type=media_type)

        async def _passthrough_chunks() -> AsyncIterator[bytes]:
            timeout = aiohttp.ClientTimeout(total=None, sock_connect=10, sock_read=30)
            req_url = _validate_switch_audio_url(safe_target_url, allow_private=allow_private, state=state)
            async with aiohttp.ClientSession(timeout=timeout) as session:
                async with session.get(req_url, allow_redirects=False) as resp:
                    if resp.status >= 400:
                        raise HTTPException(status_code=502, detail=f"Upstream audio HTTP {resp.status}")
                    async for chunk in resp.content.iter_chunked(16384):
                        yield chunk

        return StreamingResponse(_passthrough_chunks(), media_type="audio/mpeg")

    return router
