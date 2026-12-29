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
