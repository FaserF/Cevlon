"""Media Stream Gateway & Failover Redirect Router for Jellyfin.

Redirect streaming requests to:
1. Tier 1: Home Assistant Gateway (127.0.0.1:8098) for Tailnet/LAN clients.
2. Tier 2: Cloudflare Edge Worker (hub.example.com) for external clients.
3. Tier 3: Falls back (404/502) so Nginx routes directly to local Jellyfin.
"""

import asyncio
import hmac
import logging
import os
import secrets
import time
from urllib.parse import quote

import aiohttp
from aiohttp import web

from .auth import request_user
from .media_gateway_helpers import (  # noqa: F401
    ALLOWED_MEDIA_PREFIXES,
    INCOMPATIBLE_TV_CODECS,
    LAN_NETWORKS,
    TAILNET_NETWORKS,
    ItemInfo,
    TokenValidationCache,
    _is_lan_client,
    _is_tailnet_client,
    build_tv_transcode_redirect,
    check_remote_media_available,
    choose_ha_redirect_url,
    extract_jellyfin_token,
    generate_stream_hmac,
    host_matches_suffix,
    is_tv_client_request,
    normalize_media_rel_path,
    read_initial_chunk,
    resolve_client_ip,
    resolve_physical_path,
    select_next_episode,
    trusted_proxy_networks,
    validate_signed_media_path,
)

log = logging.getLogger("hub.media_gateway")
media_gateway_routes = web.RouteTableDef()

_ITEM_CACHE: dict[str, ItemInfo] = {}
_ITEM_CACHE_TTL = 3600.0  # 1 hour RAM cache
_USER_TOKEN_CACHE = TokenValidationCache()
_CF_AVAILABILITY_CACHE = TokenValidationCache(pos_ttl=300.0, neg_ttl=30.0, max_entries=2048)

JELLYFIN_INTERNAL_URL = os.environ.get("JELLYFIN_INTERNAL_URL") or os.environ.get("JELLYFIN_URL") or "http://jellyfin:8096"
JELLYFIN_API_KEY = os.environ.get("JELLYFIN_API_KEY", "")
HA_GATEWAY_TAILNET_URL = os.environ.get("HA_MEDIA_GATEWAY_URL", "http://127.0.0.1:8098")
HA_GATEWAY_LAN_URL = os.environ.get("HA_MEDIA_GATEWAY_LAN_URL", "http://127.0.0.1:8198")
HA_GATEWAY_HTTPS_URL = os.environ.get("HA_GATEWAY_HTTPS_URL", "http://127.0.0.1:8090").rstrip("/")
HA_OFFLOAD_ENABLED = os.environ.get("HA_OFFLOAD_ENABLED", "true").lower() in ("true", "1")
CF_WORKER_URL = os.environ.get("CF_STREAM_WORKER_URL", "https://hub.example.com")
CF_WORKER_ENABLED = os.environ.get("CF_WORKER_ENABLED", "true").lower() in ("true", "1")
TAILNET_HOST_SUFFIX = os.environ.get("TAILNET_HOST_SUFFIX", "").strip().lower().lstrip(".")
PUBLIC_HOST_SUFFIX = os.environ.get("PUBLIC_HOST_SUFFIX", "").strip().lower().lstrip(".")
STREAM_SECRET = (
    os.environ.get("STREAM_REDIRECT_SECRET")
    or os.environ.get("HUB_SESSION_SECRET")
    or secrets.token_hex(32)
)


def _generate_hmac(path: str, exp: int) -> str:
    """Generate HMAC-SHA256 token for Cloudflare Edge Worker."""
    return generate_stream_hmac(path, exp, STREAM_SECRET)


async def _can_serve_from_cf_worker(rel_path: str, cf_url: str) -> bool:
    """Check if Tier 2 stream endpoint can serve rel_path with bounded TTL caching."""
    cached = _CF_AVAILABILITY_CACHE.get(rel_path)
    if cached is not None:
        return cached
    avail = await check_remote_media_available(cf_url)
    if avail is not None:
        _CF_AVAILABILITY_CACHE.set(rel_path, avail)
        return avail
    return False


_last_ha_check_time = 0.0
_ha_is_alive = False
_HA_AVAILABILITY_CACHE: dict[str, tuple[bool, float]] = {}
_HA_AVAIL_POS_TTL = 300.0
_HA_AVAIL_NEG_TTL = 45.0
_PREWARMED_CACHE: set[str] = set()


async def _is_ha_gateway_healthy() -> bool:
    """Check if Home Assistant Gateway is responsive (cached for 15s)."""
    global _last_ha_check_time, _ha_is_alive
    now = time.time()
    if now - _last_ha_check_time < 15.0:
        return _ha_is_alive

    try:
        connector = aiohttp.TCPConnector(ssl=False)
        async with aiohttp.ClientSession(connector=connector) as session:
            async with session.get(
                f"{HA_GATEWAY_TAILNET_URL}/health", timeout=aiohttp.ClientTimeout(total=1.2)
            ) as resp:
                _ha_is_alive = resp.status in (200, 302, 404)
                _last_ha_check_time = now
                return _ha_is_alive
    except Exception:
        _ha_is_alive = False
        _last_ha_check_time = now
        return False


async def _can_serve_from_ha(rel_path: str) -> bool:
    """Check if Home Assistant Gateway is healthy AND actually has the file in cloud_pool."""
    if not await _is_ha_gateway_healthy():
        return False

    now = time.time()
    cached = _HA_AVAILABILITY_CACHE.get(rel_path)
    if cached is not None:
        exists, cached_at = cached
        if (now - cached_at) < (_HA_AVAIL_POS_TTL if exists else _HA_AVAIL_NEG_TTL):
            return exists

    ha_url = f"{HA_GATEWAY_TAILNET_URL}/stream/{quote(rel_path)}"
    try:
        connector = aiohttp.TCPConnector(ssl=False)
        async with aiohttp.ClientSession(connector=connector) as session:
            async with session.head(ha_url, timeout=aiohttp.ClientTimeout(total=2.5)) as resp:
                exists = resp.status in (200, 206)
                if len(_HA_AVAILABILITY_CACHE) > 2000:
                    _HA_AVAILABILITY_CACHE.clear()
                _HA_AVAILABILITY_CACHE[rel_path] = (exists, now)
                if not exists:
                    log.debug("HA Gateway HEAD returned %d for %s", resp.status, rel_path)
                return exists
    except Exception as exc:
        log.debug("HA Gateway HEAD check failed for %s: %s", rel_path, exc)
        return False


async def _get_jellyfin_item_info(item_id: str) -> ItemInfo | None:
    """Get item physical path, codec, and series metadata via Jellyfin REST API with RAM cache."""
    clean_id = item_id.replace("-", "").strip().lower()
    now = time.time()

    cached = _ITEM_CACHE.get(clean_id)
    if cached and (now - cached.cached_at) < _ITEM_CACHE_TTL:
        return cached

    token = JELLYFIN_API_KEY
    if not token:
        log.debug("JELLYFIN_API_KEY not configured; skipping item lookup")
        return None
    headers = {
        "X-Emby-Token": token,
        "Authorization": f'MediaBrowser Client="JarvisGateway", Device="JarvisGateway", DeviceId="gateway", Version="1.0.0", Token="{token}"',
    }
    url = f"{JELLYFIN_INTERNAL_URL}/Items?Ids={clean_id}&Fields=Path,MediaSources,SeriesId,SeasonId,IndexNumber"
    try:
        async with aiohttp.ClientSession() as session:
            async with session.get(url, headers=headers, timeout=aiohttp.ClientTimeout(total=5.0)) as resp:
                if resp.status == 200:
                    items = (await resp.json()).get("Items", [])
                    if items and items[0].get("Path"):
                        first = items[0]
                        codec, bit_depth = None, None
                        for stream in (first.get("MediaSources") or [{}])[0].get("MediaStreams", []):
                            if stream.get("Type") == "Video":
                                codec = (stream.get("Codec") or "").lower()
                                bit_depth = stream.get("BitDepth")
                                break
                        info = ItemInfo(
                            path=str(first["Path"]),
                            codec=codec,
                            bit_depth=bit_depth,
                            series_id=first.get("SeriesId"),
                            season_id=first.get("SeasonId"),
                            index_number=first.get("IndexNumber"),
                            name=first.get("Name"),
                            cached_at=now,
                        )
                        _ITEM_CACHE[clean_id] = info
                        return info
    except Exception as exc:
        log.warning("Failed to query Jellyfin HTTP item %s: %s", item_id, exc)
    return None


async def _get_jellyfin_item_path(item_id: str) -> str | None:
    """Compatibility wrapper returning item physical path."""
    info = await _get_jellyfin_item_info(item_id)
    return info.path if info else None


async def _find_next_media_item(item_id: str) -> tuple[str, str, str] | None:
    """Find next episode in TV series using official Jellyfin REST API (zero SQLite)."""
    info = await _get_jellyfin_item_info(item_id)
    if not info or not info.series_id or info.index_number is None:
        return None

    clean_series_id = info.series_id.replace("-", "").strip()
    token = JELLYFIN_API_KEY
    if not token:
        log.debug("JELLYFIN_API_KEY not configured; skipping item lookup")
        return None
    headers = {
        "X-Emby-Token": token,
        "Authorization": f'MediaBrowser Client="JarvisGateway", Device="JarvisGateway", DeviceId="gateway", Version="1.0.0", Token="{token}"',
    }
    url = f"{JELLYFIN_INTERNAL_URL}/Shows/{clean_series_id}/Episodes"
    params = {"Fields": "Path,IndexNumber,ParentIndexNumber,SeasonId"}
    try:
        async with aiohttp.ClientSession() as session:
            async with session.get(
                url, params=params, headers=headers, timeout=aiohttp.ClientTimeout(total=2.0)
            ) as resp:
                if resp.status == 200:
                    episodes = (await resp.json()).get("Items", [])
                    return select_next_episode(episodes, item_id, info.season_id, info.index_number or 0)
    except Exception as exc:
        log.warning("Failed to query next episode via Jellyfin REST API for %s: %s", item_id, exc)
    return None


async def _validate_jellyfin_user_token(token: str) -> bool:
    """Validate a Jellyfin user session token against /Users/Me with bounded TTL caching."""
    cached = _USER_TOKEN_CACHE.get(token)
    if cached is not None:
        return cached
    headers = {"Authorization": f'MediaBrowser Token="{token}"'}
    try:
        async with aiohttp.ClientSession() as session:
            async with session.get(
                f"{JELLYFIN_INTERNAL_URL}/Users/Me",
                headers=headers,
                timeout=aiohttp.ClientTimeout(total=2.0),
            ) as resp:
                if resp.status == 200:
                    _USER_TOKEN_CACHE.set(token, True)
                    return True
                if resp.status in (401, 403):
                    _USER_TOKEN_CACHE.set(token, False)
                    return False
                log.debug("Unexpected Jellyfin /Users/Me status %d during token check", resp.status)
    except Exception as exc:
        log.debug("Jellyfin /Users/Me token validation failed: %s", exc)
    return False


def _read_initial_chunk(file_path: str, chunk_size: int = 16 * 1024 * 1024) -> int:
    """Compatibility wrapper reading initial chunk into host VFS/page cache."""
    return read_initial_chunk(file_path, chunk_size, log)


async def prewarm_media(item_id: str, file_path: str, title: str = "") -> None:
    """Asynchronously pre-warm metadata, Jellyfin PlaybackInfo, and initial media chunk."""
    clean_id = item_id.replace("-", "").strip().lower()
    if clean_id in _PREWARMED_CACHE:
        return
    _PREWARMED_CACHE.add(clean_id)
    if len(_PREWARMED_CACHE) > 500:
        _PREWARMED_CACHE.clear()

    log.info("Prefetching upcoming media: %s (%s, ID: %s)", title, file_path, clean_id)
    _ITEM_CACHE[clean_id] = ItemInfo(path=file_path, cached_at=time.time())

    headers = (
        {
            "X-Emby-Token": JELLYFIN_API_KEY,
            "Authorization": (
                f'MediaBrowser Client="Cevlon Hub", Device="Server", '
                f'DeviceId="cevlon-hub", Version="1.0", Token="{JELLYFIN_API_KEY}"'
            ),
        }
        if JELLYFIN_API_KEY
        else {}
    )
    try:
        async with aiohttp.ClientSession() as session:
            async with session.get(
                f"{JELLYFIN_INTERNAL_URL}/Items/{clean_id}/PlaybackInfo",
                headers=headers,
                timeout=aiohttp.ClientTimeout(total=2.0),
            ) as resp:
                if resp.status == 200:
                    log.debug("Jellyfin PlaybackInfo pre-warmed for %s", clean_id)
    except Exception as exc:
        log.debug("Jellyfin PlaybackInfo pre-warm skipped for %s: %s", clean_id, exc)

    if file_path.lower().endswith(".strm"):
        return

    loop = asyncio.get_running_loop()
    bytes_read = await loop.run_in_executor(None, _read_initial_chunk, file_path, 16 * 1024 * 1024)
    if bytes_read > 0:
        log.info("Pre-warmed %d MB into VFS cache for upcoming %s", bytes_read // (1024 * 1024), title or clean_id)

    if HA_OFFLOAD_ENABLED:
        rel_path = normalize_media_rel_path(file_path)
        if rel_path:
            try:
                connector = aiohttp.TCPConnector(ssl=False)
                async with aiohttp.ClientSession(connector=connector) as session:
                    async with session.get(
                        f"{HA_GATEWAY_TAILNET_URL}/stream/{quote(rel_path)}",
                        headers={"Range": "bytes=0-33554431"},
                        timeout=aiohttp.ClientTimeout(total=15.0),
                    ) as resp:
                        if resp.status in (200, 206):
                            _HA_AVAILABILITY_CACHE[rel_path] = (True, time.time())
                            async for _ in resp.content.iter_chunked(65536):
                                pass
                        elif resp.status == 404:
                            _HA_AVAILABILITY_CACHE[rel_path] = (False, time.time())
                        log.debug("HA Gateway pre-warm status for %s: %d", rel_path, resp.status)
            except Exception as exc:
                log.debug("HA Gateway pre-warm skipped: %s", exc)


async def _trigger_smart_prefetch(current_item_id: str) -> None:
    """Background task to trigger smart prefetch without delaying streaming response."""
    try:
        next_item = await _find_next_media_item(current_item_id)
        if next_item:
            await prewarm_media(*next_item)
    except Exception as err:
        log.debug("Smart prefetch error for %s: %s", current_item_id, err)


def _resolve_client_ip(request: web.Request) -> str:
    """Resolve client IP, trusting forwarded headers only from TRUSTED_PROXY_CIDRS peers."""
    return resolve_client_ip(request, log)


@media_gateway_routes.post("/api/media/prefetch")
@media_gateway_routes.get("/api/media/prefetch")
async def media_prefetch_endpoint(request: web.Request) -> web.Response:
    """Manually trigger prefetching of upcoming media or next episode."""
    if not request_user(request):
        return web.json_response({"error": "unauthorized"}, status=401)
    item_id = None
    if request.method == "POST":
        try:
            item_id = (await request.json()).get("item_id")
        except Exception:
            item_id = request.query.get("item_id")
    else:
        item_id = request.query.get("item_id")

    if not item_id:
        raise web.HTTPBadRequest(text="Missing item_id parameter")

    next_item = await _find_next_media_item(item_id)
    if not next_item:
        return web.json_response({"status": "no_next_item", "item_id": item_id})

    next_id, next_path, next_title = next_item
    asyncio.create_task(prewarm_media(next_id, next_path, next_title))
    return web.json_response(
        {
            "status": "prefetching",
            "current_item_id": item_id,
            "next_item": {"id": next_id, "title": next_title},
        }
    )


@media_gateway_routes.get("/api/media/stream_redirect")
async def stream_redirect(request: web.Request) -> web.Response:
    """Route streaming requests with multi-tier failover."""
    item_id = request.query.get("item_id")
    if not item_id:
        raise web.HTTPNotFound()

    asyncio.create_task(_trigger_smart_prefetch(item_id))

    client_ip = _resolve_client_ip(request)
    query_lower = {k.lower(): v for k, v in request.query.items()}
    raw_token = (
        query_lower.get("api_key")
        or query_lower.get("apikey")
        or request.headers.get("X-Emby-Token")
        or request.headers.get("X-MediaBrowser-Token")
        or request.headers.get("Authorization")
        or request.cookies.get("hub_session")
        or request.cookies.get("jellyfin_auth_token")
        or ""
    ).strip()
    is_lan = _is_lan_client(client_ip)
    is_tailnet_ip = _is_tailnet_client(client_ip)
    candidate = extract_jellyfin_token(raw_token) if raw_token else ""
    is_authenticated = False
    if request_user(request):
        is_authenticated = True
    elif candidate and JELLYFIN_API_KEY:
        is_authenticated = (
            hmac.compare_digest(candidate, JELLYFIN_API_KEY)
            or await _validate_jellyfin_user_token(candidate)
        )
    elif candidate:
        is_authenticated = True
    if not is_authenticated and not (is_lan or is_tailnet_ip):
        log.warning("Unauthenticated media stream redirect request from %s for item %s", client_ip, item_id)
        raise web.HTTPUnauthorized(text="Unauthorized: Jellyfin authentication required")

    if (
        any(k in query_lower for k in ("videocodec", "transcodingcontainer", "livestreamid"))
        or query_lower.get("container", "").lower() == "hls"
    ):
        log.info("Client %s requested explicit transcode/HLS parameters -> delegating to Jellyfin", client_ip)
        raise web.HTTPNotFound()

    item_info = await _get_jellyfin_item_info(item_id)
    if not item_info or not item_info.path or item_info.path.lower().endswith(".strm"):
        raise web.HTTPNotFound()

    user_agent = request.headers.get("User-Agent", "").lower()
    is_tv_client = is_tv_client_request(user_agent, request.headers.get("X-Emby-Client", ""))
    if is_tv_client and item_info.codec and any(c in item_info.codec for c in INCOMPATIBLE_TV_CODECS):
        redirect_url = build_tv_transcode_redirect(item_id, request.query.items())
        log.info("TV codec guard: %s (%s) %s -> %s", client_ip, user_agent, item_info.codec, redirect_url)
        raise web.HTTPFound(location=redirect_url)

    rel_path = normalize_media_rel_path(item_info.path)
    if not rel_path.startswith(ALLOWED_MEDIA_PREFIXES):
        raise web.HTTPNotFound()

    host_header = request.headers.get("Host", "").lower()
    host_only = host_header.split(":", 1)[0].strip().rstrip(".")
    is_tailnet_host = host_only == "localhost" or host_matches_suffix(host_only, TAILNET_HOST_SUFFIX)
    proto = request.headers.get("X-Forwarded-Proto", request.scheme).lower()
    is_https = (
        proto == "https"
        or request.headers.get("X-Forwarded-Ssl", "").lower() == "on"
        or request.headers.get("Front-End-Https", "").lower() == "on"
        or request.headers.get("X-Forwarded-Port", "") in ("443", "14443")
        or is_tailnet_host
        or host_matches_suffix(host_only, PUBLIC_HOST_SUFFIX)
        or host_matches_suffix(host_only, "hub.example.com")
    )

    if HA_OFFLOAD_ENABLED and (is_lan or is_tailnet_host or is_tailnet_ip):
        if await _can_serve_from_ha(rel_path):
            redirect_url = choose_ha_redirect_url(
                rel_path, is_https=is_https, is_lan=is_lan, is_tailnet_ip=is_tailnet_ip,
                is_tailnet_host=is_tailnet_host, lan_url=HA_GATEWAY_LAN_URL,
                tailnet_url=HA_GATEWAY_TAILNET_URL, https_url=HA_GATEWAY_HTTPS_URL,
            )
            log.info("Redirecting %s (%s) to HA Gateway: %s", client_ip, host_header, rel_path)
            raise web.HTTPFound(location=redirect_url)
        if await _is_ha_gateway_healthy():
            log.info("File %s not in HA cloud_pool -> origin Jellyfin fallback", rel_path)
            raise web.HTTPNotFound()
        log.info("HA Gateway offline/cannot serve %s -> checking Tier 2", rel_path)

    if CF_WORKER_ENABLED and CF_WORKER_URL:
        exp = int(time.time()) + 7200
        cf_url = f"{CF_WORKER_URL}/play?token={_generate_hmac(rel_path, exp)}&exp={exp}&path={quote(rel_path)}"
        if await _can_serve_from_cf_worker(rel_path, cf_url):
            log.info("Redirecting %s to Tier 2 stream endpoint: %s", client_ip, rel_path)
            raise web.HTTPFound(location=cf_url)
        log.info("File %s unavailable on Tier 2 -> origin Jellyfin fallback", rel_path)

    raise web.HTTPNotFound()


def _accel_response(request: web.Request, internal_prefix: str) -> web.Response:
    status, result = validate_signed_media_path(
        token=request.query.get("token"),
        exp_raw=request.query.get("exp"),
        path_raw=request.query.get("path"),
        secret=STREAM_SECRET,
    )
    if status == 400:
        raise web.HTTPBadRequest(text=result)
    if status != 200:
        raise web.HTTPForbidden(text=result)
    return web.Response(status=200, headers={"X-Accel-Redirect": f"{internal_prefix}{quote(result, safe='/')}", "Content-Type": ""})


@media_gateway_routes.get("/api/media/play_accel", allow_head=False)
@media_gateway_routes.head("/api/media/play_accel")
async def play_accel(request: web.Request) -> web.Response:
    """Verify HMAC token and return nginx X-Accel-Redirect to local rclone backend."""
    return _accel_response(request, "/_oracle_internal/")


@media_gateway_routes.get("/api/media/transcode_accel", allow_head=False)
@media_gateway_routes.head("/api/media/transcode_accel")
async def transcode_accel(request: web.Request) -> web.Response:
    """Verify HMAC token and return nginx X-Accel-Redirect to HA or Oracle transcoder."""
    backend = request.query.get("backend", "oracle").strip().lower()
    prefix = "/_ha_transcode_internal/" if backend == "ha" else "/_oracle_transcode_internal/"
    return _accel_response(request, prefix)
