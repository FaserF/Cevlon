# SPDX-License-Identifier: GPL-3.0-only
"""Cevlon Hub endpoints for Nintendo Switch CFW clients (bootstrap + lightweight audio proxy)."""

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


def build_switch_router(state: Any, resolve_user: Callable[[Request], Any]) -> APIRouter:
    """Build `/api/v1/switch/*` routes consumed by the Switch TV app and audio sysmodule."""
    router = APIRouter(prefix="/api/v1/switch", tags=["switch"])
    user_auth = [Depends(resolve_user)]

    @router.get("/bootstrap", dependencies=user_auth)
    async def switch_bootstrap() -> dict[str, Any]:
        """Return non-secret Switch discovery config (MQTT endpoint + enabled capabilities)."""
        options = getattr(state, "options", {}) or {}
        caps = ["ha_mqtt", "music"]
        if str(options.get("jellyfin_url") or "").strip():
            caps.append("jellyfin")
        caps.append("youtube")
        return {
            "hub_version": str(getattr(state, "version", "0.0.0")),
            "mqtt": _resolve_mqtt_public_config(state),
            "capabilities": caps,
            "endpoints": {
                "jellyfin_continue_watching": "/api/v1/cinema/continue-watching",
                "jellyfin_libraries": "/api/v1/cinema/libraries",
                "jellyfin_playback": "/api/v1/cinema/playback/{item_id}",
                "youtube_search": "/api/v1/video/resolve",
                "youtube_playback": "/api/v1/video/playback/{video_id}",
                "music_playlists": "/api/v1/music/smart-playlists",
                "music_radio": "/api/v1/music/radio-tuner",
                "audio_stream": "/api/v1/switch/audio-stream",
            },
        }

    @router.get("/audio-stream", dependencies=user_auth)
    async def switch_audio_stream(
        url: str = Query(default="", description="Direct HTTP(S) audio source URL"),
        track_id: str = Query(default="", description="Optional Hub music track identifier"),
        fmt: str = Query(default="pcm", pattern="^(pcm|mp3)$"),
    ) -> StreamingResponse:
        """Proxy audio as lightweight S16LE PCM (or MP3) for the 2 MB Switch audio sysmodule."""
        target_url = url.strip()
        if not target_url and track_id.strip():
            resolver = getattr(state, "resolve_audio_url", None)
            if callable(resolver):
                resolved = await resolver(track_id.strip())
                target_url = str(resolved or "").strip()
        if not target_url:
            raise HTTPException(status_code=400, detail="Provide 'url' or resolvable 'track_id'.")

        allow_private = str(os.getenv("SWITCH_PROXY_ALLOW_PRIVATE", "")).lower() in ("1", "true", "yes")
        if not _is_safe_audio_url(target_url, allow_private=allow_private):
            raise HTTPException(status_code=400, detail="Audio stream URL is not allowed.")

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
                target_url,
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
            async with aiohttp.ClientSession(timeout=timeout) as session:
                async with session.get(target_url) as resp:
                    if resp.status >= 400:
                        raise HTTPException(status_code=502, detail=f"Upstream audio HTTP {resp.status}")
                    async for chunk in resp.content.iter_chunked(16384):
                        yield chunk

        return StreamingResponse(_passthrough_chunks(), media_type="audio/mpeg")

    return router
