"""Shared Jellyfin 12.x authentication header helper.

Jellyfin 12.4+ rejects bare `X-Emby-Token` requests with HTTP 401 and requires
`Authorization: MediaBrowser Client=..., Device=..., DeviceId=..., Version=..., Token="..."`.
We send both headers for compatibility with Emby and Jellyfin 10.x–12.x.
"""

from __future__ import annotations


def jellyfin_auth_headers(
    api_key: str,
    *,
    client: str = "Cevlon Hub",
    device: str = "Hub",
    device_id: str = "cevlon-hub",
    version: str = "1.0",
    extra: dict[str, str] | None = None,
) -> dict[str, str]:
    """Return HTTP headers accepted by Jellyfin 12.4+, Jellyfin 10.x, and Emby."""
    token = (api_key or "").strip()
    headers: dict[str, str] = {}
    if token:
        headers["Authorization"] = (
            f'MediaBrowser Client="{client}", Device="{device}", '
            f'DeviceId="{device_id}", Version="{version}", Token="{token}"'
        )
        headers["X-Emby-Token"] = token
    if extra:
        headers.update(extra)
    return headers
