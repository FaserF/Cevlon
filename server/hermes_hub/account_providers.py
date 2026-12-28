"""Supported central service account provider definitions for Hermes Hub."""

from __future__ import annotations

from typing import Any

SUPPORTED_PROVIDERS: dict[str, dict[str, Any]] = {
    "github": {
        "id": "github",
        "name": "GitHub",
        "auth_modes": ["device_flow", "token"],
        "description": "GitHub Device Login, open issues viewer, and redacted error reporting synced via HA SSO",
    },
    "spotify": {
        "id": "spotify",
        "name": "Spotify",
        "auth_modes": ["oauth", "sp_dc"],
        "description": "Spotify catalog, library, collaborative playlists, and Connect routing",
    },
    "youtube": {
        "id": "youtube",
        "name": "YouTube",
        "auth_modes": ["oauth", "cookie"],
        "description": "YouTube subscriptions, Watch Next, and playback synced via HA SSO",
    },
    "ytmusic": {
        "id": "ytmusic",
        "name": "YouTube Music",
        "auth_modes": ["cookie", "oauth"],
        "description": "YouTube Music Home shelves, Speed Dial, Library, and playback",
    },
    "soundcloud": {
        "id": "soundcloud",
        "name": "SoundCloud",
        "auth_modes": ["token", "username"],
        "description": "SoundCloud Free streaming, public Likes/Playlists, and optional oauth_token",
    },
}
