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


@pytest.mark.asyncio
async def test_newsletter_status_requires_admin(monkeypatch: pytest.MonkeyPatch) -> None:
    from server.hermes_hub import auth, users

    monkeypatch.setattr(newsletter, "get_unsubscribed_list", lambda: {"a@example.com"})
    monkeypatch.setattr(auth, "request_user", lambda _req: None)
    assert (await newsletter.handle_status(make_mocked_request("GET", "/api/newsletter/status"))).status == 401

    monkeypatch.setattr(auth, "request_user", lambda _req: "guest1")
    monkeypatch.setattr(users, "has_perm", lambda _uid, _perm: False)
    assert (await newsletter.handle_status(make_mocked_request("GET", "/api/newsletter/status"))).status == 403

    monkeypatch.setattr(auth, "request_user", lambda _req: "admin1")
    monkeypatch.setattr(users, "has_perm", lambda _uid, perm: perm == "admin")
    resp = await newsletter.handle_status(make_mocked_request("GET", "/api/newsletter/status"))
    assert resp.status == 200


@pytest.mark.asyncio
async def test_mobile_link_rejects_non_dict_json(monkeypatch: pytest.MonkeyPatch) -> None:
    from server.hermes_hub import mobile_link

    monkeypatch.setattr(mobile_link, "_check_mobile_auth", lambda _req: True)

    async def _list_json() -> list[str]:
        return ["not", "a", "dict"]

    for handler, path in (
        (mobile_link.mobile_event_webhook, "/api/v1/mobile/webhook"),
        (mobile_link.client_register_api, "/api/v1/mobile/register"),
        (mobile_link.mobile_command_api, "/api/v1/mobile/command"),
    ):
        req = make_mocked_request("POST", path)
        req.json = _list_json  # type: ignore[method-assign]
        assert (await handler(req)).status == 400


def test_dash_mpd_handles_nan_inf_and_invalid_numbers() -> None:
    import xml.etree.ElementTree as ET

    from server.media_hub import video_proxy

    for bad_num in (float("nan"), float("inf"), "bad", 1e308, 10**400, -15, 0):
        bad_fmt = {
            "format_id": "v1",
            "mime_type": "video/mp4",
            "vcodec": "avc1",
            "width": 640,
            "height": 360,
            "fps": bad_num,
            "tbr": bad_num,
            "url": "https://example.com/v.mp4",
        }
        bad_audio = {
            "format_id": "a1",
            "mime_type": "audio/mp4",
            "bitrate_kbps": bad_num,
            "url": "https://example.com/a.mp4",
        }
        mpd1 = build_synthetic_dash_mpd("vid1", formats=[bad_fmt], audio_tracks=[bad_audio], duration_ms=10_000)
        mpd2 = video_proxy.build_synthetic_dash_mpd(
            "vid1", formats=[bad_fmt], audio_tracks=[bad_audio], duration_ms=10_000, use_proxy=False
        )
        root1 = ET.fromstring(mpd1)
        root2 = ET.fromstring(mpd2)
        rep1 = root1.find(".//{urn:mpeg:dash:schema:mpd:2011}Representation")
        assert rep1 is not None and int(rep1.attrib["frameRate"]) == 30 and int(rep1.attrib["bandwidth"]) == 1_000_000
        vid2 = root2.find(".//{urn:mpeg:dash:schema:mpd:2011}AdaptationSet[@id='0']/{urn:mpeg:dash:schema:mpd:2011}Representation")
        assert vid2 is not None and int(vid2.attrib["bandwidth"]) == 128_000 and "frameRate" not in vid2.attrib
        aud2 = root2.find(".//{urn:mpeg:dash:schema:mpd:2011}AdaptationSet[@id='1']/{urn:mpeg:dash:schema:mpd:2011}Representation")
        assert aud2 is not None and int(aud2.attrib["bandwidth"]) == 128_000

    edge_fmt = {"format_id": "v_edge", "mime_type": "video/mp4", "width": 640, "height": 360, "fps": 0.25, "tbr": 5_000_000, "url": "https://example.com/v.mp4"}
    edge_root = ET.fromstring(video_proxy.build_synthetic_dash_mpd("vid1", formats=[edge_fmt], audio_tracks=[], duration_ms=10_000, use_proxy=False))
    edge_rep = edge_root.find(".//{urn:mpeg:dash:schema:mpd:2011}Representation")
    assert edge_rep is not None and "frameRate" not in edge_rep.attrib and int(edge_rep.attrib["bandwidth"]) <= 2_000_000_000


def test_is_safe_redirect_honors_public_url(monkeypatch: pytest.MonkeyPatch) -> None:
    from server.hermes_hub import auth_pages

    monkeypatch.setenv("PUBLIC_URL", "https://hub.example.org")
    monkeypatch.setenv("HUB_ALLOWED_REDIRECT_DOMAINS", ".app.example.net,com,exact.example.io")
    assert auth_pages._is_safe_redirect("https://hub.example.org/callback") is True
    assert auth_pages._is_safe_redirect("https://evil.hub.example.org/callback") is False
    assert auth_pages._is_safe_redirect("https://sub.app.example.net/ok") is True
    assert auth_pages._is_safe_redirect("https://exact.example.io/ok") is True
    assert auth_pages._is_safe_redirect("https://evil.com/phish") is False
    assert auth_pages._is_safe_redirect("https://evil.example.invalid/phish") is False
    monkeypatch.setenv("PUBLIC_URL", "http://[bad-ipv6")
    assert auth_pages._is_safe_redirect("https://localhost/ok") is True
    monkeypatch.setenv("PUBLIC_URL", "//bare.example.org")
    assert auth_pages._is_safe_redirect("https://bare.example.org/ok") is True
    monkeypatch.setattr(auth_pages, "ALLOWED_REDIRECT_DOMAINS", {"localhost"})
    assert auth_pages._is_safe_redirect("https://sub.hub.example.com/ok") is False
