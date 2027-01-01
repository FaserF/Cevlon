# SPDX-License-Identifier: GPL-3.0-only
"""Tests for single-use short-TTL ADB provisioning claim endpoints."""

from __future__ import annotations

import os
import time
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-for-provision-claim-only")

from fastapi import FastAPI
from fastapi.testclient import TestClient
from server.media_hub.auth import AuthManager, AuthPrincipal
from server.media_hub.provision_claim import ProvisionClaimStore, build_provision_claim_router


def _make_client(tmp_path: Path, client_host: str = "127.0.0.1") -> tuple[SimpleNamespace, TestClient]:
    auth = AuthManager(tmp_path)
    store = ProvisionClaimStore()
    state = SimpleNamespace(auth=auth, options={})
    app = FastAPI()
    app.include_router(build_provision_claim_router(state, store=store))
    return state, TestClient(app, client=(client_host, 50000))


def test_loopback_mint_and_redeem_issues_valid_device_token(tmp_path: Path) -> None:
    state, client = _make_client(tmp_path, client_host="127.0.0.1")
    mint_resp = client.post(
        "/api/v1/auth/provision-claim",
        json={
            "device_name": "Living Room TV",
            "config_patch": {"device_id": "living_room_tv", "ha_url": "https://ha.example.org"},
            "cinema_servers": [{"name": "Primary", "base_urls": ["https://media.example.org"]}],
            "ttl_seconds": 60,
        },
    )
    assert mint_resp.status_code == 200
    mint_data = mint_resp.json()
    assert mint_data["expires_in"] == 60
    code = mint_data["code"]
    assert isinstance(code, str) and len(code) >= 20

    redeem_resp = client.post(
        "/api/v1/auth/provision-redeem",
        json={"code": code, "device_name": "Living Room TV Override"},
    )
    assert redeem_resp.status_code == 200
    body = redeem_resp.json()
    token = body["token"]
    assert body["device_name"] == "Living Room TV Override"
    assert body["config_patch"]["media_hub_token"] == token
    assert body["config_patch"]["hermes_token"] == token
    assert body["config_patch"]["ha_url"] == "https://ha.example.org"
    assert body["cinema_servers"] == [{"name": "Primary", "base_urls": ["https://media.example.org"]}]
    assert state.auth.verify_token(token) is not None

    replay_resp = client.post("/api/v1/auth/provision-redeem", json={"code": code})
    assert replay_resp.status_code == 404


def test_expired_claim_returns_404(tmp_path: Path) -> None:
    state, client = _make_client(tmp_path, client_host="127.0.0.1")
    store = ProvisionClaimStore()
    app = FastAPI()
    app.include_router(build_provision_claim_router(state, store=store))
    c = TestClient(app, client=("127.0.0.1", 50001))

    owner = AuthPrincipal(user_id="local:admin", role="owner", provider="local", account_handle="admin", display_name="Owner")
    with patch("server.media_hub.provision_claim.time.monotonic", return_value=100.0):
        claim = store.create(owner, device_name="TV", ttl_seconds=15)
    with patch("server.media_hub.provision_claim.time.monotonic", return_value=116.0):
        resp = c.post("/api/v1/auth/provision-redeem", json={"code": claim.code})
    assert resp.status_code == 404


def test_non_owner_rejected_and_owner_allowed(tmp_path: Path) -> None:
    state, client = _make_client(tmp_path, client_host="203.0.113.10")
    guest = AuthPrincipal(user_id="guest:1", role="guest", provider="local", account_handle="g", display_name="Guest")
    guest_tok = state.auth.issue_device_token(guest, device_name="Guest Phone")
    resp_guest = client.post(
        "/api/v1/auth/provision-claim",
        headers={"Authorization": f"Bearer {guest_tok}"},
        json={"device_name": "TV"},
    )
    assert resp_guest.status_code == 403

    owner = AuthPrincipal(user_id="oidc:owner", role="owner", provider="oidc", account_handle="owner", display_name="Owner")
    owner_tok = state.auth.issue_device_token(owner, device_name="Owner CLI")
    resp_owner = client.post(
        "/api/v1/auth/provision-claim",
        headers={"Authorization": f"Bearer {owner_tok}"},
        json={"device_name": "TV", "config_patch": {"hermes_token": "custom-hermes-tok"}},
    )
    assert resp_owner.status_code == 200
    redeem = client.post("/api/v1/auth/provision-redeem", json={"code": resp_owner.json()["code"]})
    assert redeem.status_code == 200
    assert redeem.json()["config_patch"]["hermes_token"] == "custom-hermes-tok"
    assert redeem.json()["config_patch"]["media_hub_token"] == redeem.json()["token"]


def test_unauthenticated_remote_or_proxied_loopback_rejected(tmp_path: Path) -> None:
    _, remote_client = _make_client(tmp_path, client_host="203.0.113.42")
    assert remote_client.post("/api/v1/auth/provision-claim", json={"device_name": "TV"}).status_code == 401

    _, local_client = _make_client(tmp_path, client_host="127.0.0.1")
    proxied = local_client.post(
        "/api/v1/auth/provision-claim",
        headers={"X-Forwarded-For": "203.0.113.99"},
        json={"device_name": "TV"},
    )
    assert proxied.status_code == 401

    cf_proxied = local_client.post(
        "/api/v1/auth/provision-claim",
        headers={"CF-Connecting-IP": "203.0.113.99"},
        json={"device_name": "TV"},
    )
    assert cf_proxied.status_code == 401


def test_max_pending_evicts_oldest(tmp_path: Path) -> None:
    store = ProvisionClaimStore(max_pending=2)
    owner = AuthPrincipal(user_id="local:admin", role="owner", provider="local", account_handle="admin", display_name="Owner")
    c1 = store.create(owner, device_name="D1")
    time.sleep(0.002)
    c2 = store.create(owner, device_name="D2")
    time.sleep(0.002)
    c3 = store.create(owner, device_name="D3")
    assert store.consume(c1.code) is None
    assert store.consume(c2.code) is not None
    assert store.consume(c3.code) is not None
