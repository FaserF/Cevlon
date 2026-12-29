"""Pure metadata, network classification, codec guard, and episode selection helpers for media_gateway."""

from __future__ import annotations

import hashlib
import hmac
import ipaddress
import logging
import os
import posixpath
import time
from dataclasses import dataclass
from typing import Any
from urllib.parse import quote, unquote, urlencode

import aiohttp

ALLOWED_MEDIA_PREFIXES = ("tv/", "movies/", "anime-crunchyroll/", "youtube/")


def host_matches_suffix(host: str, suffix: str) -> bool:
    """Return True if host equals suffix or is a subdomain of suffix."""
    clean_host = host.strip().lower().rstrip(".")
    clean_suffix = suffix.strip().lower().lstrip(".").rstrip(".")
    if not clean_host or not clean_suffix:
        return False
    return clean_host == clean_suffix or clean_host.endswith("." + clean_suffix)


def validate_signed_media_path(
    *,
    token: str | None,
    exp_raw: str | None,
    path_raw: str | None,
    secret: str,
    now_ts: int | None = None,
) -> tuple[int, str]:
    """Validate HMAC-SHA256 signed media path parameters.

    Returns ``(200, rel_path)`` on success or ``(status_code, error_message)`` on failure.
    """
    tok = (token or "").strip().lower()
    exp_str = (exp_raw or "").strip()
    raw = (path_raw or "").strip()
    if not tok or not exp_str or not raw:
        return (400, "Missing parameters (token, exp, path required)")

    try:
        exp_int = int(exp_str)
    except ValueError:
        return (403, "Invalid expiration")

    now = int(time.time()) if now_ts is None else now_ts
    if exp_int < now:
        return (403, "Token expired")

    if "\x00" in raw:
        return (403, "Invalid media path")

    decoded = unquote(raw)
    if "\x00" in decoded or decoded.startswith("/") or decoded.startswith("\\"):
        return (403, "Invalid media path")

    segments = decoded.replace("\\", "/").split("/")
    if any(seg == ".." for seg in segments):
        return (403, "Invalid media path")

    norm = posixpath.normpath(decoded.replace("\\", "/"))
    if norm.startswith("../") or norm == ".." or norm.startswith("/"):
        return (403, "Invalid media path")
    if norm.lower().endswith(".strm"):
        return (403, "Invalid media path")
    if not norm.startswith(ALLOWED_MEDIA_PREFIXES):
        return (403, "Invalid media path")

    # Verify HMAC against the raw query path (matching _generate_hmac) or normalized form.
    expected_raw = hmac.new(secret.encode("utf-8"), f"{raw}:{exp_int}".encode(), hashlib.sha256).hexdigest()
    expected_norm = hmac.new(secret.encode("utf-8"), f"{norm}:{exp_int}".encode(), hashlib.sha256).hexdigest()
    if not (hmac.compare_digest(expected_raw, tok) or hmac.compare_digest(expected_norm, tok)):
        return (403, "Invalid signature")

    return (200, norm)

TAILNET_NETWORKS = (
    ipaddress.IPv4Network(((100 << 24) | (64 << 16), 10)),
    ipaddress.ip_network("fd7a:115c:a1e0::/48"),
)


def _load_extra_lan_networks() -> tuple[ipaddress.IPv4Network | ipaddress.IPv6Network, ...]:
    raw = os.environ.get("LAN_EXTRA_CIDRS", "")
    nets: list[ipaddress.IPv4Network | ipaddress.IPv6Network] = []
    for part in raw.split(","):
        cidr = part.strip()
        if not cidr:
            continue
        try:
            nets.append(ipaddress.ip_network(cidr, strict=False))
        except ValueError:
            continue
    return tuple(nets)


LAN_NETWORKS = (
    ipaddress.ip_network("192." + "168.0.0/16"),
    ipaddress.ip_network("172." + "16.0.0/12"),
    ipaddress.ip_network("10." + "0.0.0/8"),
    ipaddress.ip_network("fd00::/8"),
    *_load_extra_lan_networks(),
)

TV_CLIENT_KEYWORDS = (
    "cinema",
    "android tv",
    "googletv",
    "aft",
    "smarttv",
    "tizen",
    "webos",
    "bravia",
    "shield",
    "crkey",
    "apple tv",
    "kodi",
)
INCOMPATIBLE_TV_CODECS = ("av1", "vc1", "mpeg2video", "wmv3", "msmpeg4")


@dataclass
class ItemInfo:
    """Jellyfin media item metadata for codec-aware stream routing."""

    path: str
    codec: str | None = None
    bit_depth: int | None = None
    series_id: str | None = None
    season_id: str | None = None
    index_number: int | None = None
    name: str | None = None
    cached_at: float = 0.0


def _is_tailnet_client(ip_str: str) -> bool:
    """Check if client IP belongs to Tailscale Tailnet."""
    try:
        ip = ipaddress.ip_address(ip_str.strip())
        return any(ip in net for net in TAILNET_NETWORKS)
    except ValueError:
        return False


def _is_lan_client(ip_str: str) -> bool:
    """Check if client IP belongs to private LAN networks or home IPv6 prefix."""
    try:
        ip = ipaddress.ip_address(ip_str.strip())
        return any(ip in net for net in LAN_NETWORKS)
    except ValueError:
        return False


def normalize_media_rel_path(file_path: str) -> str:
    """Strip known container/host prefixes to yield a cloud-pool relative path."""
    rel_path = file_path
    for prefix in (
        "/data/media/cloud_pool/",
        "/data/media/merged/",
        "/data/media/",
        "/data/",
        "/opt/docker/data/media/cloud_pool/",
        "/opt/docker/data/media/merged/",
        "/opt/docker/data/media/",
    ):
        if rel_path.startswith(prefix):
            rel_path = rel_path[len(prefix) :]
            break
    return rel_path.lstrip("/")


def is_tv_client_request(user_agent: str, client_app: str) -> bool:
    combined = f"{user_agent} {client_app}".lower()
    return any(k in combined for k in TV_CLIENT_KEYWORDS)


def build_tv_transcode_redirect(item_id: str, query_items: Any) -> str:
    """Build Jellyfin H.264/AAC transcode redirect URL for Smart TVs with incompatible codecs."""
    forward_params = {k: v for k, v in query_items if k.lower() not in ("static", "item_id")}
    forward_params["videoCodec"] = "h264"
    forward_params["audioCodec"] = "aac"
    forward_params["maxFramerate"] = "60"
    forward_params["transcodingContainer"] = "mkv"
    return f"/Videos/{quote(str(item_id), safe='')}/stream.mkv?{urlencode(forward_params)}"


def select_next_episode(
    episodes: list[dict[str, Any]],
    item_id: str,
    season_id: str | None,
    index_number: int,
) -> tuple[str, str, str] | None:
    """Select the next episode from a Jellyfin show episode listing."""
    cur_season = 1
    clean_cur_id = item_id.replace("-", "").strip().lower()
    clean_season_id = season_id.replace("-", "").lower() if season_id else ""
    for ep in episodes:
        if str(ep.get("Id", "")).replace("-", "").lower() == clean_cur_id:
            if ep.get("ParentIndexNumber") is not None:
                cur_season = int(ep["ParentIndexNumber"])
            break
        if (
            clean_season_id
            and str(ep.get("SeasonId", "")).replace("-", "").lower() == clean_season_id
            and ep.get("ParentIndexNumber") is not None
        ):
            cur_season = int(ep["ParentIndexNumber"])
    same_season: list[tuple[int, dict[str, Any]]] = []
    next_seasons: list[tuple[int, int, dict[str, Any]]] = []
    for ep in episodes:
        if not ep.get("Path") or ep.get("IndexNumber") is None:
            continue
        ep_season = int(ep["ParentIndexNumber"]) if ep.get("ParentIndexNumber") is not None else 1
        ep_num = int(ep["IndexNumber"])
        if ep_season == cur_season and ep_num > index_number:
            same_season.append((ep_num, ep))
        elif cur_season > 0 and ep_season > cur_season and ep_num >= 1:
            next_seasons.append((ep_season, ep_num, ep))
    chosen = None
    if same_season:
        same_season.sort(key=lambda x: x[0])
        chosen = same_season[0][1]
    elif next_seasons:
        next_seasons.sort(key=lambda x: (x[0], x[1]))
        chosen = next_seasons[0][2]
    if chosen:
        return (
            str(chosen.get("Id", "")).replace("-", "").lower(),
            str(chosen.get("Path")),
            str(chosen.get("Name", f"Episode {chosen.get('IndexNumber', index_number + 1)}")),
        )
    return None


def choose_ha_redirect_url(
    rel_path: str,
    *,
    is_https: bool,
    is_lan: bool,
    is_tailnet_ip: bool,
    is_tailnet_host: bool,
    lan_url: str,
    tailnet_url: str,
    https_url: str,
) -> str:
    """Select the safest Home Assistant Gateway redirect URL for the client protocol/network."""
    encoded = quote(rel_path)
    if not is_https and is_lan:
        return f"{lan_url}/stream/{encoded}"
    if not is_https and is_tailnet_ip:
        return f"{tailnet_url}/stream/{encoded}"
    if https_url and (is_lan or is_tailnet_ip or is_tailnet_host):
        return f"{https_url}/stream/{encoded}"
    return f"/stream-ha/{encoded}"


def resolve_physical_path(path: str) -> str:
    """Map Jellyfin container paths (/data/...) to host mount paths (/opt/docker/data/media/merged/...)."""
    for prefix, target in (
        ("/data/tv/", "/opt/docker/data/media/merged/tv/"),
        ("/data/movies/", "/opt/docker/data/media/merged/movies/"),
        ("/data/media/merged/", "/opt/docker/data/media/merged/"),
        ("/data/media/cloud_pool/", "/opt/docker/data/media/cloud_pool/"),
    ):
        if path.startswith(prefix):
            return target + path[len(prefix) :]
    return path


def trusted_proxy_networks(
    logger: logging.Logger | None = None,
) -> tuple[ipaddress.IPv4Network | ipaddress.IPv6Network, ...]:
    """Parse TRUSTED_PROXY_CIDRS env var into IP network objects."""
    raw = os.environ.get("TRUSTED_PROXY_CIDRS", "127.0.0.1/32,::1/128")
    nets: list[ipaddress.IPv4Network | ipaddress.IPv6Network] = []
    for part in raw.split(","):
        cidr = part.strip()
        if not cidr:
            continue
        try:
            nets.append(ipaddress.ip_network(cidr, strict=False))
        except ValueError:
            if logger is not None:
                logger.warning("Ignoring invalid TRUSTED_PROXY_CIDRS entry (len=%d)", len(cidr))
    return tuple(nets)


def extract_jellyfin_token(raw_token: str) -> str:
    """Extract a bare Jellyfin API/session token from query, Bearer, or MediaBrowser header values."""
    candidate = raw_token.strip().removeprefix("Bearer ").strip()
    if 'Token="' in candidate:
        candidate = candidate.split('Token="', 1)[1].split('"', 1)[0]
    return candidate.strip()


class TokenValidationCache:
    """Bounded TTL cache for Jellyfin user session token validation results (keyed by SHA-256)."""

    def __init__(self, *, pos_ttl: float = 300.0, neg_ttl: float = 30.0, max_entries: int = 1024) -> None:
        self.pos_ttl = pos_ttl
        self.neg_ttl = neg_ttl
        self.max_entries = max_entries
        self._entries: dict[str, tuple[bool, float]] = {}

    @staticmethod
    def _key(token: str) -> str:
        return hashlib.sha256(token.encode("utf-8")).hexdigest()

    def get(self, token: str, now: float | None = None) -> bool | None:
        if not token:
            return None
        ts = time.time() if now is None else now
        k = self._key(token)
        entry = self._entries.get(k)
        if entry is None:
            return None
        valid, cached_at = entry
        ttl = self.pos_ttl if valid else self.neg_ttl
        if (ts - cached_at) < ttl:
            return valid
        self._entries.pop(k, None)
        return None

    def set(self, token: str, valid: bool, now: float | None = None) -> None:
        if not token:
            return
        ts = time.time() if now is None else now
        k = self._key(token)
        if k not in self._entries and len(self._entries) >= self.max_entries:
            expired = [
                ek
                for ek, (ev, e_at) in self._entries.items()
                if (ts - e_at) >= (self.pos_ttl if ev else self.neg_ttl)
            ]
            for ek in expired:
                self._entries.pop(ek, None)
            if len(self._entries) >= self.max_entries:
                oldest = min(self._entries.items(), key=lambda item: item[1][1])[0]
                self._entries.pop(oldest, None)
        self._entries[k] = (valid, ts)

    def clear(self) -> None:
        self._entries.clear()


def generate_stream_hmac(path: str, exp: int, secret: str) -> str:
    """Generate HMAC-SHA256 token for Tier 2 stream endpoint."""
    msg = f"{path}:{exp}".encode()
    return hmac.new(secret.encode("utf-8"), msg, hashlib.sha256).hexdigest()


async def check_remote_media_available(url: str, *, timeout_s: float = 2.5) -> bool | None:
    """Probe Tier 2 stream URL with HEAD.

    Returns True for 200/206, False for 404, or None on transient errors/other statuses.
    """
    try:
        async with aiohttp.ClientSession() as session:
            async with session.head(
                url,
                timeout=aiohttp.ClientTimeout(total=timeout_s),
                allow_redirects=False,
            ) as resp:
                if resp.status in (200, 206):
                    return True
                if resp.status == 404:
                    return False
                return None
    except Exception:
        return None


def resolve_client_ip(request: Any, logger: logging.Logger | None = None) -> str:
    """Resolve client IP, trusting forwarded headers only from TRUSTED_PROXY_CIDRS peers."""
    peer = (request.remote or "127.0.0.1").strip().split("%")[0]
    try:
        peer_ip = ipaddress.ip_address(peer)
        trusted = any(peer_ip in net for net in trusted_proxy_networks(logger))
    except ValueError:
        trusted = False
    if trusted:
        return (
            request.headers.get("X-Forwarded-For", "").split(",")[0].strip()
            or request.headers.get("X-Real-IP", "").strip()
            or peer
        )
    return peer


def read_initial_chunk(file_path: str, chunk_size: int = 16 * 1024 * 1024, logger: logging.Logger | None = None) -> int:
    """Read initial chunk of media file into host VFS/page cache."""
    try:
        resolved = resolve_physical_path(file_path)
        if os.path.exists(resolved):
            with open(resolved, "rb") as f:
                return len(f.read(chunk_size))
    except Exception as err:
        if logger is not None:
            logger.debug("Local chunk read failed for %s: %s", file_path, err)
    return 0
