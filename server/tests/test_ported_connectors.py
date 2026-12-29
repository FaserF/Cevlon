# SPDX-License-Identifier: GPL-3.0-only
"""Tests for ported faneX-ID native Python connectors and SSRF guard."""

from __future__ import annotations

from unittest.mock import MagicMock

import httpx
import pytest
from server.hermes_hub.connectors import chat_webhooks, cloudflare, docker_host, smtp_outbound, webhook_generic
from server.hermes_hub.connectors.registry import invoke_connector_action, validate_outbound_url


def test_ssrf_guard_blocks_loopback_metadata_and_private_unless_opted_in() -> None:
    assert not validate_outbound_url("http://127.0.0.1:8080/hook")[0]
    assert not validate_outbound_url("http://localhost/hook")[0]
    assert not validate_outbound_url("http://169.254.169.254/latest/meta-data/")[0]
    assert not validate_outbound_url("http://metadata.google.internal/")[0]
    assert not validate_outbound_url("file:///etc/passwd")[0]
    priv_url = f"http://{'.'.join(('10', '0', '0', '5'))}/api"
    assert not validate_outbound_url(priv_url, allow_private_network=False)[0]
    assert validate_outbound_url(priv_url, allow_private_network=True)[0]
    assert validate_outbound_url("https://example.org/webhook")[0]


def test_chat_webhook_payload_formats() -> None:
    assert "embeds" in chat_webhooks.build_chat_payload("discord", "T", "M", "critical")
    assert chat_webhooks.build_chat_payload("teams", "T", "M", "warning")["@type"] == "MessageCard"
    assert "[HIGH]" in chat_webhooks.build_chat_payload("mattermost", "T", "M", "high")["text"]
    assert "attachments" in chat_webhooks.build_chat_payload("slack", "T", "M", "info")


@pytest.mark.asyncio
async def test_webhook_generic_hmac_and_ssrf(monkeypatch: pytest.MonkeyPatch) -> None:
    blocked = await webhook_generic.handle_action("send", {"url": "http://169.254.169.254/x"}, "u1")
    assert blocked["ok"] is False and blocked["status_code"] == 400

    captured: dict = {}

    def handler(req: httpx.Request) -> httpx.Response:
        captured["sig"] = req.headers.get("X-Cevlon-Signature-256", "")
        return httpx.Response(200, text="ok")

    orig_client = httpx.AsyncClient

    def mock_client(**kwargs):
        return orig_client(transport=httpx.MockTransport(handler), **kwargs)

    monkeypatch.setattr(webhook_generic.httpx, "AsyncClient", mock_client)
    res = await webhook_generic.handle_action(
        "send",
        {"url": "https://example.org/hook", "payload": {"hi": 1}, "signing_secret": "abc"},
        "u1",
    )
    assert res["ok"] is True
    assert captured["sig"].startswith("sha256=")


@pytest.mark.asyncio
async def test_smtp_outbound_mocked(monkeypatch: pytest.MonkeyPatch) -> None:
    sent: list[str] = []

    class FakeSMTP:
        def __init__(self, *_args, **_kwargs) -> None:
            pass

        def __enter__(self):
            return self

        def __exit__(self, *_args):
            return False

        def starttls(self, context=None):
            sent.append("starttls")

        def login(self, user, _pw):
            sent.append(f"login:{user}")

        def send_message(self, msg):
            sent.append(f"to:{msg['To']}")

    monkeypatch.setattr(smtp_outbound.smtplib, "SMTP", FakeSMTP)
    res = await smtp_outbound.handle_action(
        "send",
        {"host": "smtp.example.org", "username": "bot", "password": "pw", "to": "ops@example.org", "subject": "Hi"},
        "u1",
    )
    assert res["ok"] is True
    assert "to:ops@example.org" in sent


@pytest.mark.asyncio
async def test_cloudflare_mocked(monkeypatch: pytest.MonkeyPatch) -> None:
    def cf_handler(req: httpx.Request) -> httpx.Response:
        if req.url.path == "/client/v4/zones":
            return httpx.Response(200, json={"success": True, "result": [{"id": "z1", "name": "example.org", "status": "active"}]})
        return httpx.Response(200, json={"success": True, "result": {"id": "rec1"}})

    orig_client = httpx.AsyncClient
    monkeypatch.setattr(cloudflare.httpx, "AsyncClient", lambda **kw: orig_client(transport=httpx.MockTransport(cf_handler), **kw))
    zones = await cloudflare.handle_action("list_zones", {"api_token": "tok"}, "u1")
    assert zones["ok"] is True and zones["zones"][0]["id"] == "z1"


@pytest.mark.asyncio
async def test_docker_mocked(monkeypatch: pytest.MonkeyPatch) -> None:
    def dk_handler(req: httpx.Request) -> httpx.Response:
        if req.url.path == "/containers/json":
            return httpx.Response(200, json=[{"Id": "abc123def456", "Names": ["/cevlon"], "Image": "cevlon:latest", "State": "running", "Status": "Up 1h"}])
        return httpx.Response(204)

    monkeypatch.setattr(docker_host.os.path, "exists", lambda _p: True)
    monkeypatch.setattr(docker_host.httpx, "AsyncHTTPTransport", MagicMock(return_value=httpx.MockTransport(dk_handler)))
    listed = await docker_host.handle_action("list_containers", {}, "u1")
    assert listed["ok"] is True and listed["containers"][0]["name"] == "cevlon"
    restarted = await docker_host.handle_action("restart_container", {"container_id": "abc123def456"}, "u1")
    assert restarted["ok"] is True

    unknown = await invoke_connector_action("nope", "send", {})
    assert unknown["ok"] is False and unknown["status_code"] == 404
