"""Cloud storage quota and balance provider for Google Drive / Rclone pool."""

import base64
import logging
import os
import time
from typing import Any

import aiohttp

log = logging.getLogger("hub.cloud_storage")

_CACHE: dict[str, Any] = {}
_CACHE_EXPIRES_AT = 0.0
_CACHE_TTL_SEC = 60.0  # Cache for 1 minute


async def get_cloud_storage_status() -> dict[str, Any]:
    """Fetch aggregated quota status for the configured rclone cloud pool.

    Queries the configured rclone RC endpoint; returns an unconfigured status
    when credentials/URL are not supplied (no hardcoded credentials or fake stats).
    """
    global _CACHE, _CACHE_EXPIRES_AT
    now = time.time()
    if _CACHE and now < _CACHE_EXPIRES_AT:
        return _CACHE

    rc_url = os.environ.get("RCLONE_RC_URL", "").strip().rstrip("/")
    rc_remote = os.environ.get("RCLONE_RC_REMOTE", "cloud_pool_raw:").strip()
    rc_user = os.environ.get("RCLONE_RC_USER", "").strip()
    rc_pass = os.environ.get("RCLONE_RC_PASSWORD", "").strip()
    if not rc_url:
        return {
            "ok": False,
            "remote": rc_remote.rstrip(":"),
            "provider": "Rclone Cloud Pool",
            "status": "unconfigured",
            "error": "RCLONE_RC_URL is not configured",
            "updated_at": int(now),
        }

    headers: dict[str, str] = {}
    if rc_user and rc_pass:
        token = base64.b64encode(f"{rc_user}:{rc_pass}".encode()).decode("ascii")
        headers["Authorization"] = f"Basic {token}"

    try:
        timeout = aiohttp.ClientTimeout(total=4)
        async with aiohttp.ClientSession(headers=headers, timeout=timeout) as session:
            async with session.post(
                f"{rc_url}/operations/about",
                json={"fs": rc_remote},
            ) as resp:
                if resp.status == 200:
                    data = await resp.json()
                    total_b = int(data.get("total", 0))
                    used_b = int(data.get("used", 0))
                    free_b = int(data.get("free", 0))
                    trashed_b = int(data.get("trashed", 0))
                    other_b = int(data.get("other", 0))

                    total_tb = round(total_b / (1024**4), 2)
                    used_gb = round(used_b / (1024**3), 2)
                    free_tb = round(free_b / (1024**4), 2)
                    used_pct = round((used_b / total_b * 100), 2) if total_b > 0 else 0.0

                    fmt_used = f"{used_gb:.1f} GB" if used_gb < 1024 else f"{(used_gb / 1024):.2f} TB"
                    fmt_total = f"{total_tb:.1f} TB"

                    res = {
                        "ok": True,
                        "remote": rc_remote.rstrip(":"),
                        "provider": "Rclone Cloud Pool",
                        "total_bytes": total_b,
                        "used_bytes": used_b,
                        "free_bytes": free_b,
                        "trashed_bytes": trashed_b,
                        "other_bytes": other_b,
                        "total_tb": total_tb,
                        "used_gb": used_gb,
                        "free_tb": free_tb,
                        "used_percent": used_pct,
                        "formatted_used": fmt_used,
                        "formatted_total": fmt_total,
                        "status": "healthy",
                        "updated_at": int(now),
                    }
                    _CACHE = res
                    _CACHE_EXPIRES_AT = now + _CACHE_TTL_SEC
                    return res
    except Exception as exc:
        log.debug("Cloud storage live rclone probe failed: %s", exc)

    return {
        "ok": False,
        "remote": rc_remote.rstrip(":"),
        "provider": "Rclone Cloud Pool",
        "status": "unreachable",
        "updated_at": int(now),
    }
