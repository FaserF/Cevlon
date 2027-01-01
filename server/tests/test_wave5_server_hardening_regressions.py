# SPDX-License-Identifier: GPL-3.0-only
"""Regression tests for Wave 5 server security and correctness fixes."""

from __future__ import annotations

import pytest
from aiohttp.test_utils import make_mocked_request
from server.hermes_hub import newsletter, pg_pool, webhooks_extra
from server.media_hub.video_proxy_helpers import build_synthetic_dash_mpd


def test_format_pg_sql_raises_on_placeholder_mismatch() -> None:
    assert pg_pool.format_pg_sql("SELECT * FROM t WHERE a=%s AND b=%s", ("x", 2)) == "SELECT * FROM t WHERE a='x' AND b=2"
    with pytest.raises(ValueError, match="mismatch"):
        pg_pool.format_pg_sql("SELECT * FROM t WHERE a=%s AND b=%s", ("x",))
    with pytest.raises(ValueError, match="mismatch"):
        pg_pool.format_pg_sql("SELECT * FROM t WHERE a=%s", ("x", "y"))


def test_build_synthetic_dash_mpd_escapes_attribute_quotes() -> None:
    import xml.etree.ElementTree as ET

    mpd = build_synthetic_dash_mpd(
        "vid1",
        formats=[
            {
                "format_id": '18" onload="bad',
                "mime_type": 'video/mp4" x="y',
                "vcodec": 'avc1" foo="bar',
                "width": 640,
                "height": 360,
                "url": "https://example.com/v.mp4",
            }
        ],
        audio_tracks=[],
        duration_ms=10_000,
    )
    root = ET.fromstring(mpd)
    rep = root.find(".//{urn:mpeg:dash:schema:mpd:2011}Representation")
    assert rep is not None
    assert "onload" not in rep.attrib
    assert rep.attrib["id"] == '18" onload="bad'
    assert rep.attrib["codecs"] == 'avc1" foo="bar'


@pytest.mark.asyncio
async def test_webhooks_extra_fail_closed_when_secret_unset(monkeypatch: pytest.MonkeyPatch) -> None:
    for key in (
        "CLOUDPLOW_WEBHOOK_SECRET",
        "WHATSAPP_WEBHOOK_TOKEN",
        "GITGUARDIAN_WEBHOOK_SECRET",
        "GITHUB_WEBHOOK_SECRET",
        "HUB_SHARED_SECRET",
        "HERMES_KEY",
    ):
        monkeypatch.delenv(key, raising=False)
    monkeypatch.setattr(webhooks_extra, "_check_webhook_guard", lambda _req, _name: None)

    assert (await webhooks_extra.cloudplow_webhook(make_mocked_request("POST", "/api/webhook/cloudplow"))).status == 503
    assert (await webhooks_extra.gitguardian_webhook(make_mocked_request("POST", "/api/webhook/gitguardian"))).status == 503
    req_gh = make_mocked_request("POST", "/api/webhook/github", payload=None)
    async def _empty_read() -> bytes:
        return b"{}"
    req_gh.read = _empty_read  # type: ignore[method-assign]
    assert (await webhooks_extra.github_pr_webhook(req_gh)).status == 503


@pytest.mark.asyncio
async def test_newsletter_requires_valid_token_without_confirm_bypass(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(newsletter, "resolve_seerr_user", lambda _x: _async_pair("", ""))
    monkeypatch.setattr(newsletter, "get_unsubscribed_list", set)
    called = False

    def _set_unsub(_s: set[str]) -> None:
        nonlocal called
        called = True

    monkeypatch.setattr(newsletter, "set_unsubscribed_list", _set_unsub)
    req_unsub = make_mocked_request("GET", "/api/newsletter/unsubscribe?email=user@example.com&confirm=1")
    req_resub = make_mocked_request("GET", "/api/newsletter/resubscribe?email=user@example.com&confirm=1")
    assert (await newsletter.handle_unsubscribe(req_unsub)).status == 403
    assert (await newsletter.handle_resubscribe(req_resub)).status == 403
    assert called is False


async def _async_pair(a: str, b: str) -> tuple[str, str]:
    return a, b
