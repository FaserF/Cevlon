# SPDX-License-Identifier: GPL-3.0-only
"""Regression tests for server logging consolidation, typed errors, and upstream 404/400 fixes."""

from __future__ import annotations

import asyncio
import logging
import sys
from pathlib import Path
from unittest.mock import AsyncMock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from server.common.log_utils import (
    configure_root_logging,
    format_exception_detail,
    prune_duplicate_stream_handlers,
    silence_noisy_loggers,
)
from server.hermes_hub import config as hub_config
from server.hermes_hub import summary as hub_summary
from server.hermes_hub import update_scheduler
from server.hermes_hub.hmas.integrations.mcphub_client import MCPHubClient
from server.hermes_hub.upstream import Upstream


def test_format_exception_detail_and_stream_dedup() -> None:
    assert format_exception_detail(TimeoutError()) == "TimeoutError"
    assert format_exception_detail(ValueError("oops")) == "ValueError: oops"

    root = logging.getLogger()
    orig = list(root.handlers)
    orig_lvl = root.level
    orig_httpx = logging.getLogger("httpx").level
    try:
        root.handlers.clear()
        root.addHandler(logging.StreamHandler())
        root.addHandler(logging.StreamHandler())
        removed = prune_duplicate_stream_handlers(root)
        assert removed == 1
        assert len([h for h in root.handlers if type(h) is logging.StreamHandler]) == 1

        configure_root_logging("INFO")
        assert logging.getLogger("httpx").level == logging.WARNING
        silence_noisy_loggers(logging.DEBUG)
        assert logging.getLogger("httpx").level == logging.DEBUG
    finally:
        root.handlers[:] = orig
        root.setLevel(orig_lvl)
        logging.getLogger("httpx").setLevel(orig_httpx)


def test_summary_model_normalizes_bare_fast() -> None:
    assert hub_config._normalize_summary_model("fast") == "auto/fast"
    assert hub_config._normalize_summary_model("") == "auto/fast"
    assert hub_config._normalize_summary_model("auto/smart") == "auto/smart"


def test_update_scheduler_awaits_async_emit() -> None:
    emitted: list[dict] = []

    class FakeItem:
        def to_dict(self) -> dict:
            return {"has_update": True, "latest_version": "2.0.0"}

    class FakeEngine:
        async def check_all(self, _ctx: dict) -> list[FakeItem]:
            return [FakeItem()]

        async def _emit(self, payload: dict) -> None:
            emitted.append(payload)

    async def _run() -> None:
        engine = FakeEngine()

        async def _getter() -> FakeEngine:
            return engine

        with (
            patch.object(update_scheduler, "get_update_settings", return_value={"check_interval_hours": 24, "channel": "stable", "snoozed_until": 0, "skipped_version": ""}),
            patch.object(update_scheduler.asyncio, "sleep", side_effect=[None, asyncio.CancelledError()]),
        ):
            raised = False
            try:
                await update_scheduler._scheduler_loop(_getter)
            except asyncio.CancelledError:
                raised = True
            assert raised is True

    asyncio.run(_run())
    assert len(emitted) == 1
    assert emitted[0]["type"] == "update_available"


def test_paseo_404_negative_caches_cleanly() -> None:
    class FakeResp:
        status = 404

        async def text(self) -> str:
            return '{"error":"not_found"}'

        async def __aenter__(self):
            return self

        async def __aexit__(self, *_a):
            return None

    class FakeHttp:
        def __init__(self) -> None:
            self.calls = 0

        def post(self, *_a, **_kw):
            self.calls += 1
            return FakeResp()

    up = Upstream()
    up.http = FakeHttp()  # type: ignore[assignment]

    async def _run() -> tuple[object, object]:
        with patch.object(up, "get_url", new=AsyncMock(return_value="http://paseo:6767")):
            r1 = await up.paseo("list_agents", {"limit": 10})
            r2 = await up.paseo("list_agents", {"limit": 10})
            return r1, r2

    r1, r2 = asyncio.run(_run())
    assert r1 == {} and r2 == {}
    assert up.http.calls == 1  # type: ignore[attr-defined]


def test_mcphub_search_uses_mcp_jsonrpc_and_negative_caches() -> None:
    client = MCPHubClient(base_url="http://mcphub:3000", token="tok")

    rpc_resp = 'event: message\ndata: {"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"{\\"tools\\":[{\\"name\\":\\"demo\\"}]}"}]}}\n'
    with patch.object(client, "_post", new=AsyncMock(return_value=(200, rpc_resp))) as mock_post:
        tools = asyncio.run(client.search_tools("demo"))
        assert tools == [{"name": "demo"}]
        assert mock_post.call_args[0][0] == "http://mcphub:3000/mcp"

    client2 = MCPHubClient(base_url="http://mcphub:3000", token="")
    with patch.object(client2, "_post", new=AsyncMock(return_value=(401, "unauthorized"))) as mock_post:
        assert asyncio.run(client2.search_tools("x")) == []
        assert asyncio.run(client2.search_tools("x")) == []
        assert mock_post.call_count == 1


def test_summary_collect_activity_enforces_source_timeout() -> None:
    async def _slow(*_a, **_kw):
        await asyncio.sleep(5)
        return {}

    async def _run() -> dict:
        with (
            patch.object(hub_summary, "_SOURCE_TIMEOUT_S", 0.05),
            patch.object(hub_summary.upstream, "hermes", new=_slow),
            patch.object(hub_summary.upstream, "paseo", new=AsyncMock(return_value={"agents": []})),
            patch.object(hub_summary.upstream, "komodo", new=AsyncMock(return_value=[])),
            patch("server.hermes_hub.mobile_link.get_all_devices", return_value=[]),
        ):
            return await hub_summary.collect_activity()

    act = asyncio.run(_run())
    assert act["sessions"] == []
    assert act["jobs"] == []
    assert act["agents"] == []


def test_stream_redirect_does_not_prefetch_when_unauthenticated() -> None:
    from aiohttp import web
    from aiohttp.test_utils import make_mocked_request
    from server.hermes_hub import media_gateway

    prefetched: list[str] = []

    async def _fake_prefetch(item_id: str) -> None:
        prefetched.append(item_id)

    req = make_mocked_request(
        "GET",
        "/api/media/stream_redirect?item_id=item-123",
        headers={"X-Forwarded-For": "203.0.113.10"},
    )
    raised = False
    with (
        patch.object(media_gateway, "request_user", return_value=None),
        patch.object(media_gateway, "_trigger_smart_prefetch", new=_fake_prefetch),
        patch.object(media_gateway, "_is_lan_client", return_value=False),
        patch.object(media_gateway, "_is_tailnet_client", return_value=False),
    ):
        try:
            asyncio.run(media_gateway.stream_redirect(req))
        except web.HTTPUnauthorized:
            raised = True
    assert raised is True
    assert prefetched == []


def test_playback_ws_accepts_x_auth_token_and_hub_session_cookie() -> None:
    from types import SimpleNamespace

    from server.media_hub.playback_ws import PlaybackRealtimeHub

    auth = SimpleNamespace(verify_token=lambda tok: {"user_id": "alice", "role": "user"} if tok in ("hdr-tok", "ck-tok") else None)
    hub = PlaybackRealtimeHub(SimpleNamespace(auth=auth, options={}))

    ws_hdr = SimpleNamespace(
        headers={"x-auth-token": "hdr-tok"},
        query_params={},
        cookies={},
        client=SimpleNamespace(host="203.0.113.5"),
    )
    ws_ck = SimpleNamespace(
        headers={},
        query_params={},
        cookies={"hub_session": "ck-tok"},
        client=SimpleNamespace(host="203.0.113.5"),
    )
    p1 = hub.resolve_ws_principal(ws_hdr)  # type: ignore[arg-type]
    p2 = hub.resolve_ws_principal(ws_ck)  # type: ignore[arg-type]
    assert p1 is not None and p1.user_id == "alice"
    assert p2 is not None and p2.user_id == "alice"


def test_extension_manager_deduplicates_private_dirs(tmp_path: Path) -> None:
    from server.media_hub.store import ExtensionManager

    p1 = tmp_path / "priv"
    p2 = tmp_path / "other"
    mgr = ExtensionManager(tmp_path, private_dirs=[p1, p1, p2, p1])
    assert mgr.private_dirs == [p1, p2]
