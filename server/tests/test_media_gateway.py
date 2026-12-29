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
from server.hermes_hub.media_gateway_helpers import ItemInfo, host_matches_suffix, validate_signed_media_path


def _sign(secret: str, rel_path: str, exp: int) -> str:
    return hmac.new(secret.encode("utf-8"), f"{rel_path}:{exp}".encode(), hashlib.sha256).hexdigest()


def test_host_matches_suffix() -> None:
    assert host_matches_suffix("stream.tailnet.example.test", "tailnet.example.test") is True
    assert host_matches_suffix("tailnet.example.test", ".tailnet.example.test") is True
    assert host_matches_suffix("evil-tailnet.example.test", "tailnet.example.test") is False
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
            with patch.object(mg, "_get_jellyfin_item_info", new=AsyncMock(return_value=strm_item)):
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
                patch.object(mg, "TAILNET_HOST_SUFFIX", "tailnet.example.test"),
                patch.object(mg, "HA_OFFLOAD_ENABLED", True),
                patch.object(mg, "HA_GATEWAY_HTTPS_URL", "https://stream-ha.tailnet.example.test:8443"),
                patch.object(mg, "_get_jellyfin_item_info", new=AsyncMock(return_value=mkv_item)),
                patch.object(mg, "_can_serve_from_ha", new=AsyncMock(return_value=True)),
            ):
                resp_tail = await client.get(
                    "/api/media/stream_redirect?item_id=abc&api_key=k",
                    headers={"Host": "stream.tailnet.example.test", "X-Forwarded-Proto": "https"},
                    allow_redirects=False,
                )
                assert resp_tail.status == 302
                assert resp_tail.headers["Location"].startswith(
                    "https://stream-ha.tailnet.example.test:8443/stream/"
                )

    asyncio.run(run())
