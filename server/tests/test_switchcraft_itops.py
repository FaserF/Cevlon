# SPDX-License-Identifier: GPL-3.0-only
"""Tests for SwitchCraft Enterprise IT-Ops routes (Entra, Exchange, AD/LDAP, Jira/OTOBO)."""

from __future__ import annotations

from pathlib import Path
from types import SimpleNamespace
from typing import Any

import httpx
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from server.switchcraft.routes import build_switchcraft_router
from server.switchcraft.routes_directory import escape_ldap_filter
from server.switchcraft.windows_relay import WindowsAgentRegistry


def _build_client(tmp_path: Path) -> tuple[TestClient, Any]:
    state = SimpleNamespace(
        data_dir=tmp_path,
        options={"switchcraft_enabled": True},
        secrets={},
        switchcraft_agents=WindowsAgentRegistry(),
    )
    app = FastAPI()
    app.include_router(build_switchcraft_router(state=state))
    return TestClient(app), state


def test_ldap_filter_escaping_blocks_injection() -> None:
    raw = "alice*)(|(objectClass=*"
    escaped = escape_ldap_filter(raw)
    assert "*" not in escaped
    assert "(" not in escaped
    assert ")" not in escaped
    assert "\\2a" in escaped and "\\28" in escaped and "\\29" in escaped


def test_entra_and_exchange_graph_routes(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    client, state = _build_client(tmp_path)
    orig_async_client = httpx.AsyncClient

    def handler(req: httpx.Request) -> httpx.Response:
        if req.url.path.endswith("/users") and req.method == "GET":
            if "mail ne null" in str(req.url.params.get("$filter") or ""):
                assert req.headers.get("ConsistencyLevel") == "eventual"
                assert req.url.params.get("$count") == "true"
            return httpx.Response(200, json={"value": [{"id": "u1", "displayName": "Alice", "mail": "alice@example.org"}]})
        if req.url.path.endswith("/groups"):
            return httpx.Response(200, json={"value": [{"id": "g1", "displayName": "IT Ops"}]})
        if req.url.path.endswith("/subscribedSkus"):
            return httpx.Response(200, json={"value": [{"skuId": "sku-1", "skuPartNumber": "SPE_E3"}]})
        if req.url.path.endswith("/users/u1") and req.method == "PATCH":
            return httpx.Response(204)
        if req.url.path.endswith("/mailboxSettings"):
            return httpx.Response(200, json={})
        if req.url.path.endswith("/sendMail"):
            return httpx.Response(202)
        return httpx.Response(404)

    monkeypatch.setattr(httpx, "AsyncClient", lambda **kw: orig_async_client(transport=httpx.MockTransport(handler), **kw))
    hdr = {"X-Graph-Token": "tok-123"}

    assert client.get("/api/v1/switchcraft/entra/users?search=Ali", headers=hdr).json()["users"][0]["id"] == "u1"
    assert client.get("/api/v1/switchcraft/entra/groups", headers=hdr).json()["groups"][0]["id"] == "g1"
    assert client.get("/api/v1/switchcraft/entra/licenses", headers=hdr).json()["licenses"][0]["skuId"] == "sku-1"
    assert client.post("/api/v1/switchcraft/entra/users/u1/actions", headers=hdr, json={"action": "disable"}).json()["ok"] is True

    assert client.get("/api/v1/switchcraft/exchange/mailboxes", headers=hdr).json()["mailboxes"][0]["id"] == "u1"
    assert client.post("/api/v1/switchcraft/exchange/mailboxes/u1/ooof", headers=hdr, json={"status": "alwaysEnabled", "internal_message": "Away"}).json()["ok"] is True
    assert client.post("/api/v1/switchcraft/exchange/send", headers=hdr, json={"from": "ops@example.org", "to": "alice@example.org", "subject": "Hi", "body": "Test"}).json()["ok"] is True

    # Disallowed cmdlet rejected; allowed cmdlet returns 503 when no exchange_ps agent is online
    assert client.post("/api/v1/switchcraft/exchange/onprem/run", json={"cmdlet": "Remove-Mailbox"}).status_code == 400
    assert client.post("/api/v1/switchcraft/exchange/onprem/run", json={"cmdlet": "Get-Mailbox"}).status_code == 503

    # Register capable Windows agent and mock dispatch with real signature
    state.switchcraft_agents.register(agent_id="win-ex", hostname="DC01", capabilities=["exchange_ps", "ad_query"])

    async def fake_dispatch(
        action: str,
        payload: dict[str, Any],
        *,
        preferred_agent_id: str | None = None,
        timeout_s: float = 25.0,
    ) -> tuple[int, dict[str, Any]]:
        assert preferred_agent_id == "win-ex"
        return 200, {"ok": True, "agent_id": preferred_agent_id, "action": action, "result": {"ok": True, "users": [], "echo": payload}}

    monkeypatch.setattr(state.switchcraft_agents, "dispatch", fake_dispatch)
    res_ps = client.post("/api/v1/switchcraft/exchange/onprem/run", json={"cmdlet": "Get-Mailbox", "parameters": {"Identity": "alice"}})
    assert res_ps.status_code == 200 and res_ps.json()["ok"] is True

    res_ad = client.get("/api/v1/switchcraft/directory/users?search=bob)(*")
    assert res_ad.status_code == 200 and res_ad.json()["mode"] == "windows_relay"
    assert "\\29\\28\\2a" in res_ad.json()["filter"]


def test_ticketing_jira_and_otobo(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    client, state = _build_client(tmp_path)
    state.vault = {
        "jira_base_url": "https://jira.example.org",
        "jira_api_token": "jira-tok",
        "otobo_base_url": "https://otobo.example.org",
        "otobo_password": "pw",
    }
    orig_async_client = httpx.AsyncClient

    def handler(req: httpx.Request) -> httpx.Response:
        if req.url.host == "jira.example.org":
            if req.method == "GET":
                return httpx.Response(200, json={"issues": [{"key": "IT-42"}]})
            if req.url.path.endswith("/comment"):
                return httpx.Response(201, json={"id": "c1"})
            if req.url.path.endswith("/transitions"):
                return httpx.Response(204)
            return httpx.Response(201, json={"key": "IT-99"})
        return httpx.Response(200, json={"TicketNumber": "2026122801"})

    monkeypatch.setattr(httpx, "AsyncClient", lambda **kw: orig_async_client(transport=httpx.MockTransport(handler), **kw))

    assert client.get("/api/v1/switchcraft/tickets?provider=jira").json()["tickets"][0]["key"] == "IT-42"
    assert client.post("/api/v1/switchcraft/tickets", json={"provider": "jira", "title": "Need access"}).json()["ticket_id"] == "IT-99"
    assert client.post("/api/v1/switchcraft/tickets/IT-99/comment", json={"provider": "jira", "comment": "Working"}).json()["ok"] is True
    assert client.patch("/api/v1/switchcraft/tickets/IT-99/status", json={"provider": "jira", "status": "31"}).json()["ok"] is True
    assert client.post("/api/v1/switchcraft/tickets", json={"provider": "otobo", "title": "Reset"}).json()["ticket_id"] == "2026122801"
