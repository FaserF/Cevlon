"""Regression tests for Hub startup, unified logging, issue reporter, SSO sync, CastBrowser & cache."""

from __future__ import annotations

import logging
import sys
from pathlib import Path

from fastapi import FastAPI
from fastapi.testclient import TestClient

_RT_SDK = Path(__file__).resolve().parents[3] / "repo-template" / "packages" / "faserf-addon-sdk" / "src"
if _RT_SDK.is_dir() and str(_RT_SDK) not in sys.path:
    sys.path.insert(0, str(_RT_SDK))


def test_hermes_hub_main_and_api_v1_bridge_import_cleanly() -> None:
    """Prevents Oracle crash-loop regression: server.hermes_hub.main must import api_v1_bridge."""
    import server.hermes_hub.api_v1_bridge as bridge
    import server.hermes_hub.main as hmain

    assert hasattr(bridge, "api_v1_routes")
    assert hasattr(hmain, "create_app")


def test_account_sync_supports_github_spotify_youtube(tmp_path: Path) -> None:
    from server.media_hub.account_sync import AccountSyncStore, normalize_sync_provider

    assert normalize_sync_provider("github") == "github"
    assert normalize_sync_provider("spotify") == "spotify"
    assert normalize_sync_provider("youtube") == "youtube"
    store = AccountSyncStore(tmp_path / "sync.enc", b"test-secret-key-bytes")
    snap = store.upsert_accounts(
        "user-1",
        {
            "github": {"enabled": True, "username": "octocat", "credentials": {"access_token": "gho_testtoken"}},
            "spotify": {"enabled": True, "username": "spuser", "credentials": {"refresh_token": "sp_tok"}},
            "youtube": {"enabled": True, "username": "ytuser", "credentials": {"access_token": "yt_tok"}},
        },
        device_id="pixel",
    )
    assert {"github", "spotify", "youtube"} <= set(snap["accounts"])
    assert "gho_testtoken" not in str(snap)
    with_sec = store.get_account("user-1", "github", include_secrets=True)
    assert with_sec is not None
    assert with_sec["credentials"]["access_token"] == "gho_testtoken"


def test_unified_observability_redacts_apikey_and_serves_routes() -> None:
    from faserf_addon_sdk import RedactingAccessLogFilter, RingBufferHandler, redact_access_text
    from server.media_hub.unified_observability import attach_unified_observability

    # Isolate from RingBufferHandlers left on the root logger by earlier tests in the session.
    root_logger = logging.getLogger()
    for existing in list(root_logger.handlers):
        if isinstance(existing, RingBufferHandler):
            root_logger.removeHandler(existing)

    raw = "GET /api/media/stream_redirect?item_id=x&ApiKey=secret999&Container=mkv HTTP/1.1"
    assert "secret999" not in redact_access_text(raw)
    rec = logging.LogRecord("uvicorn.access", logging.INFO, "", 1, "%s", (raw,), None)
    RedactingAccessLogFilter().filter(rec)
    assert "secret999" not in str(rec.args)

    app = FastAPI()

    class _DummyAuth:
        def resolve_request(self, _req, supervisor_token=""):
            return None

    state = type("S", (), {"options": {}, "auth": _DummyAuth()})()
    attach_unified_observability(app, state, lambda: {"user_id": "test", "role": "owner"})
    client = TestClient(app)

    assert client.get("/api/issue-reporter/status").status_code == 200
    assert (
        client.post("/api/logs/client", json={"level": "error", "source": "web", "message": "boom"}).json()["ok"]
        is True
    )
    logs = client.get("/api/logs").json()
    assert logs["ok"] is True
    assert any("boom" in e["message"] for e in logs["entries"])
    assert client.get("/api/logs/export/sentinel").json()["schema"] == "faserf-sentinel-log-export/v1"


def test_release_cache_tracks_rate_limit(tmp_path: Path) -> None:
    import time

    from server.media_hub.ha_addon_base.release_cache import ETagReleaseCache

    cache = ETagReleaseCache(cache_path=tmp_path / "cache.json")
    now = time.time()
    cache._record_backoff("https://gitlab.example/repo", 600.0, now, step=1, status=429)
    assert cache.is_rate_limited("https://gitlab.example/repo", now=now + 10.0) is True
    assert cache.is_rate_limited("https://gitlab.example/repo", now=now + 700.0) is False


def test_gateway_includes_unified_logging_and_issue_reporter_routes() -> None:
    from server.gateway import resolve_upstream

    media, hermes = "http://127.0.0.1:8199", "http://127.0.0.1:8091"
    assert resolve_upstream("/api/issue-reporter/status", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/logs/client", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/logs/export/sentinel", media, hermes) == ("media_hub", media)
    assert resolve_upstream("/api/mcp", media, hermes) == ("hermes_hub", hermes)


def test_gitlab_repo_resolver_short_circuits_on_403(tmp_path: Path) -> None:
    import asyncio
    from unittest.mock import AsyncMock, MagicMock

    from server.media_hub import repo_resolver
    from server.media_hub.ha_addon_base.release_cache import ETagReleaseCache

    cache = ETagReleaseCache(cache_path=tmp_path / "repo_cache.json")
    resp = MagicMock()
    resp.status_code = 403
    resp.headers = {}
    client = AsyncMock()
    client.get = AsyncMock(return_value=resp)

    repo_url = "https://gitlab.com/example/private-ext"
    res = asyncio.run(repo_resolver._resolve_gitlab_repo(client, repo_url, "example", "private-ext", {}, cache=cache))
    assert res is None
    assert client.get.call_count == 1
    # Second call short-circuits completely from repo-level backoff without hitting network.
    res2 = asyncio.run(repo_resolver._resolve_gitlab_repo(client, repo_url, "example", "private-ext", {}, cache=cache))
    assert res2 is None
    assert client.get.call_count == 1


def test_playback_ws_accepts_addon_api_token(tmp_path: Path, monkeypatch) -> None:
    from types import SimpleNamespace

    from server.media_hub.auth import AuthManager
    from server.media_hub.playback_ws import PlaybackRealtimeHub

    monkeypatch.setenv("ADDON_API_TOKEN", "test-addon-tok-123")
    auth = AuthManager(tmp_path)
    state = SimpleNamespace(auth=auth)
    hub = PlaybackRealtimeHub(state)

    ws = SimpleNamespace(
        headers={"authorization": "", "x-auth-token": "test-addon-tok-123", "x-forwarded-host": "hub.local"},
        query_params={},
        cookies={},
        client=SimpleNamespace(host="127.0.0.1"),
    )
    principal = hub.resolve_ws_principal(ws)
    assert principal is not None
    assert principal.role == "owner"
