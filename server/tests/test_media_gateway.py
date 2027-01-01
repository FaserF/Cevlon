# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for media_gateway play_accel, transcode_accel, .strm bypass, and tailnet suffix."""

from __future__ import annotations

import asyncio
import hashlib
import hmac
import time
from unittest.mock import AsyncMock, patch
from urllib.parse import quote

from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from server.hermes_hub import media_gateway as mg
from server.hermes_hub.media_gateway_helpers import (
    ItemInfo,
    TokenValidationCache,
    extract_jellyfin_token,
    host_matches_suffix,
    validate_signed_media_path,
)


def _sign(secret: str, rel_path: str, exp: int) -> str:
    return hmac.new(secret.encode("utf-8"), f"{rel_path}:{exp}".encode(), hashlib.sha256).hexdigest()


def test_host_matches_suffix() -> None:
    assert host_matches_suffix("stream.mesh.example.invalid", "mesh.example.invalid") is True
    assert host_matches_suffix("mesh.example.invalid", ".mesh.example.invalid") is True
    assert host_matches_suffix("evil-mesh.example.invalid", "mesh.example.invalid") is False
    assert host_matches_suffix("stream.example.test", "") is False


def test_validate_signed_media_path_cases() -> None:
    secret = "unit-test-secret"
    now = 1_800_000_000
    rel = "tv/Show (2025)/Season 01/Show - S01E01.mkv"
    tok = _sign(secret, rel, now + 300)

    assert validate_signed_media_path(token=tok, exp_raw=str(now + 300), path_raw=rel, secret=secret, now_ts=now) == (
        200,
        rel,
    )
    assert validate_signed_media_path(token="", exp_raw=str(now + 300), path_raw=rel, secret=secret, now_ts=now)[0] == 400
    assert validate_signed_media_path(token=tok, exp_raw=str(now - 1), path_raw=rel, secret=secret, now_ts=now)[0] == 403
    assert (
        validate_signed_media_path(token="0" * 64, exp_raw=str(now + 300), path_raw=rel, secret=secret, now_ts=now)[0]
        == 403
    )

    bad_rel = "tv/../../etc/passwd"
    bad_tok = _sign(secret, bad_rel, now + 300)
    assert (
        validate_signed_media_path(token=bad_tok, exp_raw=str(now + 300), path_raw=bad_rel, secret=secret, now_ts=now)[
            0
        ]
        == 403
    )

    strm_rel = "tv/Show/Season 01/S01E01.strm"
    strm_tok = _sign(secret, strm_rel, now + 300)
    assert (
        validate_signed_media_path(
            token=strm_tok, exp_raw=str(now + 300), path_raw=strm_rel, secret=secret, now_ts=now
        )[0]
        == 403
    )


def test_stream_redirect_skips_strm_and_accel_routes_work() -> None:
    async def run() -> None:
        app = web.Application()
        app.router.add_routes(mg.media_gateway_routes)
        rel = "tv/Demo Show (2025)/Season 01/Demo - S01E01.mkv"
        exp = int(time.time()) + 300
        tok = _sign(mg.STREAM_SECRET, rel, exp)
        encoded = quote(rel, safe="")
        strm_item = ItemInfo(path="/data/tv/Demo Show/Season 01/S01E01.strm", codec="h264")
        mkv_item = ItemInfo(path=f"/data/{rel}", codec="h264")

        async with TestClient(TestServer(app)) as client:
            with (
                patch.object(mg, "JELLYFIN_API_KEY", "k"),
                patch.object(mg, "_get_jellyfin_item_info", new=AsyncMock(return_value=strm_item)),
            ):
                resp = await client.get("/api/media/stream_redirect?item_id=abc&api_key=k", allow_redirects=False)
                assert resp.status == 404

            resp_ok = await client.get(f"/api/media/play_accel?token={tok}&exp={exp}&path={encoded}")
            assert resp_ok.status == 200
            assert resp_ok.headers["X-Accel-Redirect"] == f"/_oracle_internal/{quote(rel, safe='/')}"

            resp_bad = await client.get(f"/api/media/play_accel?token={'0' * 64}&exp={exp}&path={encoded}")
            assert resp_bad.status == 403

            resp_ha = await client.get(f"/api/media/transcode_accel?backend=ha&token={tok}&exp={exp}&path={encoded}")
            assert resp_ha.status == 200
            assert resp_ha.headers["X-Accel-Redirect"] == f"/_ha_transcode_internal/{quote(rel, safe='/')}"

            resp_or = await client.get(
                f"/api/media/transcode_accel?backend=oracle&token={tok}&exp={exp}&path={encoded}"
            )
            assert resp_or.status == 200
            assert resp_or.headers["X-Accel-Redirect"] == f"/_oracle_transcode_internal/{quote(rel, safe='/')}"

            with (
                patch.object(mg, "JELLYFIN_API_KEY", "k"),
                patch.object(mg, "TAILNET_HOST_SUFFIX", "mesh.example.invalid"),
                patch.object(mg, "HA_OFFLOAD_ENABLED", True),
                patch.object(mg, "HA_GATEWAY_HTTPS_URL", "https://stream-ha.mesh.example.invalid:8443"),
                patch.object(mg, "_get_jellyfin_item_info", new=AsyncMock(return_value=mkv_item)),
                patch.object(mg, "_can_serve_from_ha", new=AsyncMock(return_value=True)),
            ):
                resp_tail = await client.get(
                    "/api/media/stream_redirect?item_id=abc&api_key=k",
                    headers={"Host": "stream.mesh.example.invalid", "X-Forwarded-Proto": "https"},
                    allow_redirects=False,
                )
                assert resp_tail.status == 302
                assert resp_tail.headers["Location"].startswith(
                    "https://stream-ha.mesh.example.invalid:8443/stream/"
                )

    asyncio.run(run())


def test_extract_jellyfin_token() -> None:
    assert extract_jellyfin_token("  abc123  ") == "abc123"
    assert extract_jellyfin_token("Bearer tok_xyz") == "tok_xyz"
    assert extract_jellyfin_token('MediaBrowser Client="Cevlon", Token="sess_999"') == "sess_999"
    assert extract_jellyfin_token("") == ""


def test_token_validation_cache_ttl_and_bound() -> None:
    cache = TokenValidationCache(pos_ttl=300.0, neg_ttl=30.0, max_entries=2)
    cache.set("good", True, now=100.0)
    assert cache.get("good", now=399.0) is True
    assert cache.get("good", now=400.0) is None

    cache.set("bad", False, now=100.0)
    assert cache.get("bad", now=129.0) is False
    assert cache.get("bad", now=130.0) is None

    cache.set("t1", True, now=10.0)
    cache.set("t2", True, now=20.0)
    cache.set("t3", True, now=30.0)
    assert cache.get("t1", now=35.0) is None
    assert cache.get("t2", now=35.0) is True
    assert cache.get("t3", now=35.0) is True


def test_validate_jellyfin_user_token_header_and_caching() -> None:
    class _FakeResp:
        def __init__(self, status: int) -> None:
            self.status = status

        async def __aenter__(self) -> _FakeResp:
            return self

        async def __aexit__(self, *args: object) -> None:
            return None

    class _FakeSession:
        calls: list[tuple[str, dict[str, str]]] = []
        next_status: int | Exception = 200

        async def __aenter__(self) -> _FakeSession:
            return self

        async def __aexit__(self, *args: object) -> None:
            return None

        def get(self, url: str, headers: dict[str, str], timeout: object) -> _FakeResp:
            _FakeSession.calls.append((url, headers))
            if isinstance(_FakeSession.next_status, Exception):
                raise _FakeSession.next_status
            return _FakeResp(_FakeSession.next_status)

    async def run() -> None:
        mg._USER_TOKEN_CACHE.clear()
        with (
            patch.object(mg, "JELLYFIN_INTERNAL_URL", "http://jf.local:8096"),
            patch.object(mg.aiohttp, "ClientSession", return_value=_FakeSession()),
        ):
            _FakeSession.calls = []
            _FakeSession.next_status = 200
            assert await mg._validate_jellyfin_user_token("user-tok-ok") is True
            assert await mg._validate_jellyfin_user_token("user-tok-ok") is True
            assert len(_FakeSession.calls) == 1
            assert _FakeSession.calls[0][0] == "http://jf.local:8096/Users/Me"
            assert _FakeSession.calls[0][1]["Authorization"] == 'MediaBrowser Token="user-tok-ok"'

            _FakeSession.next_status = 401
            assert await mg._validate_jellyfin_user_token("user-tok-bad") is False
            assert await mg._validate_jellyfin_user_token("user-tok-bad") is False
            assert len(_FakeSession.calls) == 2

            _FakeSession.next_status = RuntimeError("connection refused")
            assert await mg._validate_jellyfin_user_token("user-tok-err") is False
            assert mg._USER_TOKEN_CACHE.get("user-tok-err") is None
            assert len(_FakeSession.calls) == 3

    asyncio.run(run())


def test_stream_redirect_external_user_session_token() -> None:
    async def run() -> None:
        app = web.Application()
        app.router.add_routes(mg.media_gateway_routes)
        rel = "tv/Failure Frame (2024)/Season 01/Failure Frame - S01E04.mkv"
        mkv_item = ItemInfo(path=f"/data/{rel}", codec="hevc")

        async with TestClient(TestServer(app)) as client:
            with (
                patch.object(mg, "JELLYFIN_API_KEY", "admin-key-only"),
                patch.object(mg, "CF_WORKER_ENABLED", True),
                patch.object(mg, "CF_WORKER_URL", "https://direct.example.test"),
                patch.object(mg, "HA_OFFLOAD_ENABLED", False),
                patch.object(mg, "_get_jellyfin_item_info", new=AsyncMock(return_value=mkv_item)),
                patch.object(mg, "_validate_jellyfin_user_token", new=AsyncMock(return_value=True)) as mock_val,
                patch.object(mg, "_can_serve_from_cf_worker", new=AsyncMock(return_value=True)) as mock_cf,
            ):
                resp = await client.get(
                    "/api/media/stream_redirect?item_id=abc&ApiKey=client-user-token",
                    headers={"X-Forwarded-For": "203.0.113.10", "Host": "stream.example.test"},
                    allow_redirects=False,
                )
                assert resp.status == 302
                assert resp.headers["Location"].startswith("https://direct.example.test/play?token=")
                mock_val.assert_awaited_once_with("client-user-token")
                mock_cf.assert_awaited_once()

            with (
                patch.object(mg, "JELLYFIN_API_KEY", "admin-key-only"),
                patch.object(mg, "CF_WORKER_ENABLED", True),
                patch.object(mg, "CF_WORKER_URL", "https://direct.example.test"),
                patch.object(mg, "HA_OFFLOAD_ENABLED", False),
                patch.object(mg, "_get_jellyfin_item_info", new=AsyncMock(return_value=mkv_item)),
                patch.object(mg, "_validate_jellyfin_user_token", new=AsyncMock(return_value=True)),
                patch.object(mg, "_can_serve_from_cf_worker", new=AsyncMock(return_value=False)),
            ):
                resp_miss = await client.get(
                    "/api/media/stream_redirect?item_id=abc&ApiKey=client-user-token",
                    headers={"X-Forwarded-For": "203.0.113.10", "Host": "stream.example.test"},
                    allow_redirects=False,
                )
                assert resp_miss.status == 404

            with (
                patch.object(mg, "JELLYFIN_API_KEY", "admin-key-only"),
                patch.object(mg, "_validate_jellyfin_user_token", new=AsyncMock(return_value=False)),
            ):
                resp_bad = await client.get(
                    "/api/media/stream_redirect?item_id=abc&ApiKey=bad-token",
                    headers={"X-Forwarded-For": "203.0.113.10", "Host": "stream.example.test"},
                    allow_redirects=False,
                )
                assert resp_bad.status == 401

    asyncio.run(run())


def test_can_serve_from_cf_worker_caching() -> None:
    async def run() -> None:
        mg._CF_AVAILABILITY_CACHE.clear()
        with patch.object(mg, "check_remote_media_available", new=AsyncMock(return_value=True)) as mock_probe:
            assert await mg._can_serve_from_cf_worker("tv/Show/ep1.mkv", "https://cf.test/play?1") is True
            assert await mg._can_serve_from_cf_worker("tv/Show/ep1.mkv", "https://cf.test/play?2") is True
            assert mock_probe.await_count == 1

        with patch.object(mg, "check_remote_media_available", new=AsyncMock(return_value=False)) as mock_probe:
            assert await mg._can_serve_from_cf_worker("tv/Show/ep2.mkv", "https://cf.test/play?1") is False
            assert await mg._can_serve_from_cf_worker("tv/Show/ep2.mkv", "https://cf.test/play?2") is False
            assert mock_probe.await_count == 1

        with patch.object(mg, "check_remote_media_available", new=AsyncMock(return_value=None)) as mock_probe:
            assert await mg._can_serve_from_cf_worker("tv/Show/ep3.mkv", "https://cf.test/play?1") is False
            assert await mg._can_serve_from_cf_worker("tv/Show/ep3.mkv", "https://cf.test/play?2") is False
            assert mock_probe.await_count == 2

    asyncio.run(run())
