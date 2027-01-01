# SPDX-License-Identifier: GPL-3.0-only
"""Jellyfin/Emby PlaybackInfo DeviceProfile builder and URL normalization helpers."""

from __future__ import annotations

from typing import Any
from urllib.parse import quote, urlencode

DEFAULT_MAX_STREAMING_BITRATE = 120_000_000

DEFAULT_DEVICE_PROFILE: dict[str, Any] = {
    "Name": "Cevlon Hub",
    "MaxStreamingBitrate": DEFAULT_MAX_STREAMING_BITRATE,
    "DirectPlayProfiles": [
        {"Container": "mp4,m4v,mkv,webm,mov", "Type": "Video"},
        {"Container": "mp3,flac,aac,m4a,opus,ogg,wav", "Type": "Audio"},
    ],
    "TranscodingProfiles": [
        {
            "Container": "ts",
            "Type": "Video",
            "VideoCodec": "h264,hevc,vp9",
            "AudioCodec": "aac,mp3,ac3,eac3,opus",
            "Protocol": "hls",
            "Context": "Streaming",
            "MaxAudioChannels": "6",
        },
        {
            "Container": "aac",
            "Type": "Audio",
            "AudioCodec": "aac",
            "Protocol": "hls",
            "Context": "Streaming",
        },
    ],
}


def build_playback_info_payload() -> dict[str, Any]:
    """Return Jellyfin/Emby PlaybackInfo POST JSON with a full DeviceProfile."""
    return {
        "DeviceProfile": DEFAULT_DEVICE_PROFILE,
        "MaxStreamingBitrate": DEFAULT_MAX_STREAMING_BITRATE,
    }


def format_cinema_playback_response(
    srv: dict[str, Any],
    clean_id: str,
    data: dict[str, Any],
) -> dict[str, Any]:
    """Normalize Jellyfin/Emby PlaybackInfo JSON into direct & HLS playback URLs."""
    sources = data.get("MediaSources") if isinstance(data.get("MediaSources"), list) else []
    primary = sources[0] if sources and isinstance(sources[0], dict) else {}
    streams = primary.get("MediaStreams") if isinstance(primary.get("MediaStreams"), list) else []
    play_session_id = str(data.get("PlaySessionId") or "")
    media_source_id = str(primary.get("Id") or clean_id)
    static_params: dict[str, str] = {
        "api_key": srv["api_key"],
        "Static": "true",
        "MediaSourceId": media_source_id,
    }
    hls_params: dict[str, str] = {
        "api_key": srv["api_key"],
        "MediaSourceId": media_source_id,
        "DeviceId": "cevlon-hub",
    }
    if play_session_id:
        hls_params["PlaySessionId"] = play_session_id
    transcoding_url = str(primary.get("TranscodingUrl") or "").strip()
    from .cinema_watch_party import _is_internal_cinema_url

    if _is_internal_cinema_url(srv["url"]):
        proxy_base = f"/api/v1/cinema/stream/{quote(clean_id, safe='')}"
        q_direct: dict[str, str] = {"MediaSourceId": media_source_id}
        q_hls: dict[str, str] = {"hls": "true", "MediaSourceId": media_source_id}
        if play_session_id:
            q_hls["PlaySessionId"] = play_session_id
        if srv.get("id"):
            q_direct["server_id"] = str(srv["id"])
            q_hls["server_id"] = str(srv["id"])
        direct_stream_url = f"{proxy_base}?{urlencode(q_direct)}"
        hls_url = f"{proxy_base}?{urlencode(q_hls)}"
    else:
        if transcoding_url.startswith("/"):
            hls_url = f"{srv['url']}{transcoding_url}"
        elif transcoding_url.startswith(("http://", "https://")):
            hls_url = transcoding_url
        else:
            hls_url = f"{srv['url']}/Videos/{clean_id}/master.m3u8?{urlencode(hls_params)}"
        direct_stream_url = f"{srv['url']}/Videos/{clean_id}/stream?{urlencode(static_params)}"
    return {
        "configured": True,
        "server_id": srv["id"],
        "item_id": clean_id,
        "media_source_id": media_source_id,
        "play_session_id": play_session_id,
        "direct_stream_url": direct_stream_url,
        "hls_url": hls_url,
        "supports_direct_play": bool(primary.get("SupportsDirectPlay", True)),
        "supports_transcoding": bool(primary.get("SupportsTranscoding", True)),
        "media_sources": sources,
        "audio_streams": [s for s in streams if isinstance(s, dict) and s.get("Type") == "Audio"],
        "subtitle_streams": [s for s in streams if isinstance(s, dict) and s.get("Type") == "Subtitle"],
    }
