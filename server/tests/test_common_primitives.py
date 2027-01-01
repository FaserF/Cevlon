# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for shared server.common primitives."""

from __future__ import annotations

import json
from pathlib import Path
from types import SimpleNamespace

import pytest
from server.common import (
    SSE_HEADERS,
    atomic_write_json,
    close_http_client,
    format_sse,
    get_http_client,
    load_optional_core,
    make_sse_response,
    read_bool,
    read_json_list,
    read_json_safe,
    read_plugin_sync_entry,
)


def test_read_bool_and_optional_core() -> None:
    assert read_bool(True) is True
    assert read_bool(False) is False
    assert read_bool(None, True) is True
    assert read_bool("yes") is True
    assert read_bool("0") is False
    assert load_optional_core("faserf_morphe", "packages/faserf-morphe-core/src") is True
    assert load_optional_core("nonexistent_module_xyz", "does/not/exist") is False


def test_atomic_json_and_read_helpers(tmp_path: Path) -> None:
    target = tmp_path / "nested" / "items.json"
    atomic_write_json(target, [{"id": 1}, "skip-me", {"id": 2}])
    assert read_json_list(target) == [{"id": 1}, {"id": 2}]
    assert read_json_safe(tmp_path / "missing.json", {"fallback": True}) == {"fallback": True}
    bad = tmp_path / "bad.json"
    bad.write_text("{not-json", encoding="utf-8")
    assert read_json_safe(bad, None) is None
    assert read_json_list(bad) == []


def test_read_plugin_sync_entry_picks_latest(tmp_path: Path) -> None:
    sync_dir = tmp_path / "plugin_sync"
    sync_dir.mkdir()
    (sync_dir / "a.json").write_text(
        json.dumps({"plugins": {"switchcraft": {"enabled": False, "updated_at_ms": 100}}}),
        encoding="utf-8",
    )
    (sync_dir / "b.json").write_text(
        json.dumps({"plugins": {"switchcraft": {"enabled": True, "updated_at_ms": 200}}}),
        encoding="utf-8",
    )
    entry = read_plugin_sync_entry(SimpleNamespace(data_dir=tmp_path), "switchcraft")
    assert entry["enabled"] is True


def test_format_sse_and_response() -> None:
    frame = format_sse({"ok": True, "msg": "hi"}, event="update", event_id="42", retry_ms=1000)
    assert "id: 42\n" in frame
    assert "event: update\n" in frame
    assert "retry: 1000\n" in frame
    assert 'data: {"ok": true, "msg": "hi"}\n\n' in frame

    async def _gen():
        yield format_sse("line1\nline2")

    resp = make_sse_response(_gen())
    assert resp.headers["cache-control"] == SSE_HEADERS["Cache-Control"]
    assert resp.media_type == "text/event-stream"


@pytest.mark.asyncio
async def test_http_pool_reuses_and_closes_client() -> None:
    c1 = await get_http_client()
    c2 = await get_http_client()
    assert c1 is c2
    assert not c1.is_closed
    await close_http_client()
    assert c1.is_closed
    c3 = await get_http_client()
    assert c3 is not c1
    await close_http_client()


@pytest.mark.asyncio
async def test_http_pool_timeout_not_poisoned() -> None:
    await close_http_client()
    c1 = await get_http_client(timeout=2.0)
    assert c1.timeout.read == 20.0
    await close_http_client()


def test_http_pool_replaces_client_across_loops() -> None:
    import asyncio
    import gc

    from server.common import http_pool

    async def _acquire() -> object:
        return await get_http_client()

    c1 = asyncio.run(_acquire())
    c2 = asyncio.run(_acquire())
    assert c1 is not c2
    gc.collect()
    assert len(http_pool._locks) <= 1
    asyncio.run(close_http_client())
