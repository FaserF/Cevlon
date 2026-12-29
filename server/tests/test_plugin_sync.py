# SPDX-License-Identifier: GPL-3.0-only
"""Tests for bidirectional Launcher <-> Media Hub Plugin Sync API."""

from __future__ import annotations

import os
from pathlib import Path
from types import SimpleNamespace

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-for-unit-tests-only")

from server.media_hub.routes_plugin_sync import (
    PluginSyncLedgerPayload,
    bridge_media_hub_extensions,
    merge_ledgers,
    parse_semver,
)
from server.media_hub.routes_plugins_unified import build_unified_plugins_router


def test_parse_semver_orders_correctly() -> None:
    assert parse_semver("1.2.0") > parse_semver("1.1.9")
    assert parse_semver("v2.0.0") > parse_semver("1.99.99")
    assert parse_semver("1.2.0") > parse_semver("1.2.0-beta.1")
    assert parse_semver("0.0.1") > parse_semver("")


def test_merge_highest_semver_always_wins_and_preserves_secrets() -> None:
    server = {
        "custom_repos": ["https://repo-a.example/index.json"],
        "entries": {
            "ext.audio": {
                "slug": "ext.audio",
                "kind": "AUDIO_EXTENSION",
                "version": "1.5.0",
                "repo_url": "https://repo-a.example/index.json",
                "enabled": True,
                "options": {"quality": "high"},
                "encrypted_secrets_blob": "ENC:v1:opaque-secret-blob",
                "approved_domains": ["api.music.example"],
                "updated_at_ms": 1000,
            }
        },
        "tombstones": {},
    }
    # Incoming has OLDER SemVer even with newer timestamp -> server 1.5.0 wins
    incoming_older = {
        "custom_repos": ["https://repo-b.example/index.json"],
        "entries": {
            "ext.audio": {
                "slug": "ext.audio",
                "kind": "AUDIO_EXTENSION",
                "version": "1.4.0",
                "enabled": False,
                "options": {},
                "encrypted_secrets_blob": "",
                "updated_at_ms": 5000,
            }
        },
        "tombstones": {},
    }
    merged = merge_ledgers(server, incoming_older)
    assert merged["custom_repos"] == [
        "https://repo-a.example/index.json",
        "https://repo-b.example/index.json",
    ]
    assert merged["entries"]["ext.audio"]["version"] == "1.5.0"
    assert merged["entries"]["ext.audio"]["encrypted_secrets_blob"] == "ENC:v1:opaque-secret-blob"

    # Incoming has HIGHER SemVer even with older timestamp and empty secret blob -> upgrade wins, secret preserved
    incoming_upgrade = {
        "custom_repos": [],
        "entries": {
            "ext.audio": {
                "slug": "ext.audio",
                "kind": "AUDIO_EXTENSION",
                "version": "2.0.0",
                "enabled": True,
                "options": {"quality": "lossless"},
                "encrypted_secrets_blob": "",
                "updated_at_ms": 900,
            }
        },
        "tombstones": {},
    }
    upgraded = merge_ledgers(merged, incoming_upgrade)
    assert upgraded["entries"]["ext.audio"]["version"] == "2.0.0"
    assert upgraded["entries"]["ext.audio"]["options"] == {"quality": "lossless"}
    assert upgraded["entries"]["ext.audio"]["encrypted_secrets_blob"] == "ENC:v1:opaque-secret-blob"


def test_merge_tombstone_delete_and_reinstall_after_uninstall() -> None:
    installed = {
        "custom_repos": [],
        "entries": {
            "ext.lyrics": {
                "slug": "ext.lyrics",
                "kind": "AUDIO_EXTENSION",
                "version": "1.0.0",
                "enabled": True,
                "updated_at_ms": 1000,
            }
        },
        "tombstones": {},
    }
    # Newer tombstone deletes entry
    delete_req = {"entries": {}, "tombstones": {"ext.lyrics": 2000}}
    deleted = merge_ledgers(installed, delete_req)
    assert "ext.lyrics" not in deleted["entries"]
    assert deleted["tombstones"]["ext.lyrics"] == 2000

    # Stale install cannot resurrect tombstoned plugin
    stale_reinstall = {
        "entries": {
            "ext.lyrics": {
                "slug": "ext.lyrics",
                "kind": "AUDIO_EXTENSION",
                "version": "3.0.0",
                "enabled": True,
                "updated_at_ms": 1500,
            }
        },
        "tombstones": {},
    }
    still_deleted = merge_ledgers(deleted, stale_reinstall)
    assert "ext.lyrics" not in still_deleted["entries"]
    assert still_deleted["tombstones"]["ext.lyrics"] == 2000

    # Newer install resurrects and clears tombstone
    reinstall = {
        "entries": {
            "ext.lyrics": {
                "slug": "ext.lyrics",
                "kind": "AUDIO_EXTENSION",
                "version": "1.1.0",
                "enabled": True,
                "updated_at_ms": 3000,
            }
        },
        "tombstones": {},
    }
    resurrected = merge_ledgers(still_deleted, reinstall)
    assert resurrected["entries"]["ext.lyrics"]["version"] == "1.1.0"
    assert "ext.lyrics" not in resurrected["tombstones"]


def test_bridge_media_hub_extensions_syncs_toggle_uninstall_and_discovery() -> None:
    calls: list[tuple[str, object]] = []

    class FakeExtMgr:
        def __init__(self) -> None:
            self.extensions = {
                "ext.keep": SimpleNamespace(
                    manifest=SimpleNamespace(version="1.2.0", network_hosts=["api.example.com"]),
                    enabled=True,
                    settings={},
                    repo_url="https://repo.example",
                    sha256="abc",
                ),
                "ext.drop": SimpleNamespace(
                    manifest=SimpleNamespace(version="1.0.0", network_hosts=[]),
                    enabled=True,
                    settings={},
                    repo_url="",
                    sha256="",
                ),
                "ext.local": SimpleNamespace(
                    manifest=SimpleNamespace(version="0.5.0", network_hosts=[]),
                    enabled=True,
                    settings={"mode": "fast"},
                    repo_url="",
                    sha256="def",
                ),
            }

        def uninstall_extension(self, slug: str) -> None:
            calls.append(("uninstall", slug))
            self.extensions.pop(slug, None)

        def set_enabled(self, slug: str, enabled: bool) -> None:
            calls.append(("toggle", (slug, enabled)))
            self.extensions[slug].enabled = enabled

        def update_settings(self, slug: str, opts: dict) -> None:
            calls.append(("settings", (slug, opts)))
            self.extensions[slug].settings = dict(opts)

    mgr = FakeExtMgr()
    ledger = {
        "custom_repos": [],
        "entries": {
            "ext.keep": {
                "slug": "ext.keep",
                "kind": "AUDIO_EXTENSION",
                "version": "1.2.0",
                "enabled": False,
                "options": {"lang": "en"},
                "encrypted_secrets_blob": "ENC:blob",
                "approved_domains": ["api.example.com"],
                "updated_at_ms": 1000,
            }
        },
        "tombstones": {"ext.drop": 2000},
    }
    out = bridge_media_hub_extensions(ledger, mgr)
    assert ("uninstall", "ext.drop") in calls
    assert ("toggle", ("ext.keep", False)) in calls
    assert ("settings", ("ext.keep", {"lang": "en"})) in calls
    assert "ext.local" in out["entries"]
    assert out["entries"]["ext.local"]["version"] == "0.5.0"
    assert out["entries"]["ext.keep"]["encrypted_secrets_blob"] == "ENC:blob"


def test_plugin_sync_fastapi_requires_auth_and_roundtrips(tmp_path: Path) -> None:
    from fastapi import FastAPI, HTTPException, Request
    from fastapi.testclient import TestClient
    from server.media_hub.auth import AuthPrincipal

    def _get_user(request: Request) -> AuthPrincipal:
        if request.headers.get("Authorization") != "Bearer valid-test-token":
            raise HTTPException(status_code=401, detail="Authentication required")
        return AuthPrincipal(user_id="user_1", role="owner", provider="oidc")

    _get_user.__annotations__ = {"request": Request, "return": AuthPrincipal}

    app = FastAPI()
    state = SimpleNamespace(extensions=None, ws_bus=None)
    app.include_router(build_unified_plugins_router(state, _get_user, _get_user, tmp_path))
    client = TestClient(app)

    assert client.get("/api/v1/plugins/sync").status_code == 401
    assert client.post("/api/v1/plugins/sync", json={}).status_code == 401

    headers = {"Authorization": "Bearer valid-test-token"}
    payload = PluginSyncLedgerPayload(
        custom_repos=["https://plugins.example/index.json"],
        entries={
            "ext.demo": {
                "slug": "ext.demo",
                "kind": "AUDIO_EXTENSION",
                "version": "1.0.0",
                "encrypted_secrets_blob": "ENC:xyz",
                "updated_at_ms": 1000,
            }
        },
    ).model_dump()
    post_resp = client.post("/api/v1/plugins/sync", json=payload, headers=headers)
    assert post_resp.status_code == 200
    assert post_resp.json()["entries"]["ext.demo"]["encrypted_secrets_blob"] == "ENC:xyz"

    get_resp = client.get("/api/v1/plugins/sync", headers=headers)
    assert get_resp.status_code == 200
    assert get_resp.json()["custom_repos"] == ["https://plugins.example/index.json"]


def test_unified_app_plugin_sync_requires_auth() -> None:
    from fastapi import FastAPI, HTTPException, Request
    from fastapi.testclient import TestClient

    def _deny(request: Request) -> None:
        del request
        raise HTTPException(status_code=401, detail="Authentication required")

    _deny.__annotations__ = {"request": Request, "return": None}

    app = FastAPI()
    app.include_router(
        build_unified_plugins_router(SimpleNamespace(extensions=None, ws_bus=None), _deny, _deny, Path("/tmp"))
    )
    client = TestClient(app)
    assert client.get("/api/v1/plugins/sync").status_code == 401
    assert client.post("/api/v1/plugins/sync", json={}).status_code == 401


def test_non_admin_blocked_from_global_plugin_mutations_and_sync(tmp_path: Path) -> None:
    from fastapi import FastAPI, HTTPException, Request
    from fastapi.testclient import TestClient
    from server.media_hub.auth import AuthPrincipal

    def _get_user(request: Request) -> AuthPrincipal:
        tok = request.headers.get("Authorization")
        if tok == "Bearer admin-tok":
            return AuthPrincipal(user_id="admin_1", role="owner", provider="oidc")
        if tok == "Bearer user-tok":
            return AuthPrincipal(user_id="user_1", role="user", provider="oidc")
        raise HTTPException(status_code=401, detail="Authentication required")

    def _get_admin(request: Request) -> AuthPrincipal:
        principal = _get_user(request)
        if not principal.is_admin:
            raise HTTPException(status_code=403, detail="Admin access required")
        return principal

    _get_user.__annotations__ = {"request": Request, "return": AuthPrincipal}
    _get_admin.__annotations__ = {"request": Request, "return": AuthPrincipal}

    app = FastAPI()
    state = SimpleNamespace(extensions=None, ws_bus=None)
    app.include_router(build_unified_plugins_router(state, _get_user, _get_admin, tmp_path))
    client = TestClient(app)

    user_hdr = {"Authorization": "Bearer user-tok"}
    admin_hdr = {"Authorization": "Bearer admin-tok"}

    assert client.post("/api/v1/plugins/media-hub/toggle", json={"enabled": False}, headers=user_hdr).status_code == 403
    assert client.put("/api/v1/plugins/media-hub/settings", json={"options": {"a": 1}}, headers=user_hdr).status_code == 403
    assert client.post("/api/v1/plugins/install", json={"slug": "labs-extra"}, headers=user_hdr).status_code == 403
    assert client.delete("/api/v1/plugins/labs-extra", headers=user_hdr).status_code == 403
    assert client.post("/api/v1/plugins/repos", json={"url": "https://example.invalid/r"}, headers=user_hdr).status_code == 403
    assert client.delete("/api/v1/plugins/repos?url=https://example.invalid/r", headers=user_hdr).status_code == 403
    assert client.post("/api/v1/plugins/themes/actions/theme.set", json={"theme_id": "graphite"}, headers=user_hdr).status_code == 403

    # Non-admin sync updates personal ledger but does NOT mutate global hub state
    sync_payload = PluginSyncLedgerPayload(
        custom_repos=["https://user-repo.example.invalid/index.json"],
        entries={
            "ext.user": {
                "slug": "ext.user",
                "kind": "AUDIO_EXTENSION",
                "version": "1.0.0",
                "enabled": False,
                "updated_at_ms": 9_999_999_999_999,
            }
        },
        updated_at_ms=9_999_999_999_999,
    ).model_dump()
    user_sync = client.post("/api/v1/plugins/sync", json=sync_payload, headers=user_hdr)
    assert user_sync.status_code == 200
    assert "ext.user" in user_sync.json()["entries"]
    assert "ext.user" not in user_sync.json()["enabled"]
    assert "https://user-repo.example.invalid/index.json" not in user_sync.json()["repos"]

    # Admin sync DOES mutate global hub state
    admin_sync = client.post("/api/v1/plugins/sync", json=sync_payload, headers=admin_hdr)
    assert admin_sync.status_code == 200
    assert admin_sync.json()["enabled"].get("ext.user") is False
    assert "https://user-repo.example.invalid/index.json" in admin_sync.json()["repos"]


def test_plugin_hub_sqlite_persistence_migration_and_encrypted_secrets(tmp_path: Path) -> None:
    import json
    import sqlite3

    from server.media_hub.plugin_hub_bridge import create_plugin_hub

    legacy_json = tmp_path / "plugin_hub_state.json"
    legacy_json.write_text(
        json.dumps(
            {
                "installed": {"legacy-mod": {"version": "1.0.0"}},
                "enabled": {"legacy-mod": True},
                "soft_uninstalled": [],
                "options": {"legacy-mod": {"mode": "auto"}},
                "secrets": {"legacy-mod": {"api_key": "migrated-plain-secret"}},
                "repos": ["https://legacy.example.invalid/repo"],
                "system_state": {},
                "updated_at": 1000,
            }
        ),
        encoding="utf-8",
    )

    hub = create_plugin_hub(tmp_path)
    assert hub.get_secret("legacy-mod", "api_key") == "migrated-plain-secret"
    hub.update_settings("media-hub", {"quality": "high"}, secrets={"token": "super-secret-value"})
    assert hub.get_secret("media-hub", "token") == "super-secret-value"
    assert "super-secret-value" not in json.dumps(hub.get_settings("media-hub"))

    # Inspect raw SQLite row: ZERO plaintext secrets stored
    db_file = tmp_path / "media_hub.db"
    assert db_file.is_file()
    conn = sqlite3.connect(str(db_file))
    try:
        row = conn.execute("SELECT payload_json FROM plugin_hub_state WHERE state_key = 'global'").fetchone()
    finally:
        conn.close()
    assert row is not None
    raw_payload = row[0]
    assert "migrated-plain-secret" not in raw_payload
    assert "super-secret-value" not in raw_payload
    assert "enc:" in raw_payload

    # Reload new hub instance pointing at same data_dir
    hub2 = create_plugin_hub(tmp_path)
    assert hub2.get_secret("media-hub", "token") == "super-secret-value"
    assert "https://legacy.example.invalid/repo" in hub2.list_repos()
