"""Regression unit tests for Phase 3 hermes_hub bug fixes."""

from __future__ import annotations

import asyncio
import json
import os
import sqlite3
import time
import warnings
from pathlib import Path
from unittest.mock import AsyncMock

import aiohttp
import pytest
from aiohttp.test_utils import make_mocked_request

os.environ.setdefault("HUB_SESSION_SECRET", "test-secret-for-unit-tests-only")

from server.hermes_hub import (
    auth,
    chat_router,
    hermes_profiles,
    intent_router_rules,
    telegram_notify,
    telegram_notify_state,
    telegram_sync,
    telegram_sync_db,
    telegram_sync_ops,
    upstream,
)
from server.hermes_hub.upstream import UpstreamError


def test_list_thread_messages_returns_latest_n_chronological(tmp_path: Path) -> None:
    db = str(tmp_path / "sync.db")
    with telegram_sync_db.open_sync_db(db) as conn:
        conn.execute(
            "INSERT INTO chat_threads (thread_id, user_id, title, updated_at) VALUES (?, ?, ?, ?)",
            ("t1", "u1", "Test", time.time()),
        )
        for i in range(6):
            conn.execute(
                "INSERT INTO chat_messages (msg_id, thread_id, user_id, role, content, created_at) "
                "VALUES (?, ?, ?, ?, ?, ?)",
                (f"m{i}", "t1", "u1", "user", f"msg-{i}", 100.0 + i),
            )
    msgs = telegram_sync_db.list_thread_messages_record(db, "t1", "u1", limit=3)
    assert [m["content"] for m in msgs] == ["msg-3", "msg-4", "msg-5"]

    telegram_sync_db.update_message_telegram_id_record(db, "m5", "98765")
    updated = telegram_sync_db.get_message_record(db, "t1", "u1", "m5")
    assert updated is not None and updated["telegram_message_id"] == "98765"


def test_ensure_hermes_session_uses_profile_prefix() -> None:
    posted_urls: list[str] = []

    class _Resp:
        status = 201

        async def __aenter__(self):
            return self

        async def __aexit__(self, *_a):
            return False

        async def text(self) -> str:
            return "{}"

    class _Http:
        def post(self, url: str, **_kw):
            posted_urls.append(url)
            return _Resp()

    up = upstream.Upstream()
    up.http = _Http()  # type: ignore[assignment]
    asyncio.run(up._ensure_hermes_session("http://hermes:8642", "s1", "T", profile="infra"))
    asyncio.run(up._ensure_hermes_session("http://hermes:8642", "s2", "T", profile=None))
    assert posted_urls == [
        "http://hermes:8642/p/infra/api/sessions",
        "http://hermes:8642/api/sessions",
    ]


def test_consume_sse_mid_chunk_think_parsing() -> None:
    async def _gen():
        chunks = [
            b'data: {"delta": "foo<think>bar"}\n\n',
            b'data: {"delta": " baz</think>qux<think>t2</think>end"}\n\n',
        ]
        for c in chunks:
            yield c

    async def _collect():
        return [ev async for ev in telegram_sync_ops.consume_sse_chat_events(_gen())]

    events = asyncio.run(_collect())
    assert events == [
        ("delta", {"delta": "foo"}),
        ("thought", {"delta": "bar"}),
        ("thought", {"delta": " baz"}),
        ("delta", {"delta": "qux"}),
        ("thought", {"delta": "t2"}),
        ("delta", {"delta": "end"}),
    ]


def test_omniroute_stream_sse_data_with_and_without_space(monkeypatch: pytest.MonkeyPatch) -> None:
    recorded: list[tuple[str, str, int]] = []
    monkeypatch.setattr(
        "server.hermes_hub.upstream_omniroute.record_upstream_call",
        lambda svc, ep, status, _dur, *_a: recorded.append((svc, ep, status)),
    )
    monkeypatch.setattr("server.hermes_hub.upstream_omniroute.report_endpoint_success", lambda *_a: None)

    class _Content:
        def __aiter__(self):
            lines = [
                b'data:{"choices":[{"delta":{"content":"A"}}]}\n',
                b'data: {"choices":[{"delta":{"content":"B"}}]}\n',
                b"data: {bad json}\n",
                b"data:[DONE]\n",
            ]
            self._it = iter(lines)
            return self

        async def __anext__(self) -> bytes:
            try:
                return next(self._it)
            except StopIteration as exc:
                raise StopAsyncIteration from exc

    class _Resp:
        status = 200
        content = _Content()

        async def __aenter__(self):
            return self

        async def __aexit__(self, *_a):
            return False

    class _Http:
        def post(self, *_a, **_kw):
            return _Resp()

    up = upstream.Upstream()
    up.http = _Http()  # type: ignore[assignment]
    up.get_url = AsyncMock(return_value="http://omni:20128/v1")  # type: ignore[method-assign]

    async def _run():
        return [c async for c in up.omniroute_stream("hi", model="auto/fast")]

    chunks = asyncio.run(_run())
    assert b'"delta": "A"' in chunks[0]
    assert b'"delta": "B"' in chunks[1]
    assert chunks[-1] == b"data: [DONE]\n\n"
    assert ("omniroute", "stream:auto/fast", 200) in recorded


def test_render_safe_telegram_html_escapes_raw_tags() -> None:
    rendered = telegram_notify_state.render_safe_telegram_html("x < y & **bold** <script>alert(1)</script>")
    assert "&lt;" in rendered
    assert "&amp;" in rendered
    assert "<b>bold</b>" in rendered
    assert "<script>" not in rendered


def test_intent_router_rules_uses_latitude_7490() -> None:
    assert intent_router_rules.HW_LENOVO == "latitude-7490"
    assert "latitude-7490" in intent_router_rules.ROUTING_PROMPT
    assert "lenovo-laptop" not in intent_router_rules.ROUTING_PROMPT


def test_tag_db_uses_wal_mode(tmp_path: Path) -> None:
    db = str(tmp_path / "tags.db")
    telegram_notify_state._ensure_tag_db(db)
    with sqlite3.connect(db) as conn:
        mode = conn.execute("PRAGMA journal_mode;").fetchone()[0]
    assert str(mode).lower() == "wal"


def test_run_coro_sync_no_unawaited_warning() -> None:
    async def _sample() -> str:
        return "ok"

    async def _inside_loop() -> None:
        with warnings.catch_warnings(record=True) as w:
            warnings.simplefilter("always")
            res = telegram_notify._run_coro_sync(_sample(), fire_and_forget=False)
            assert res is None
            assert not any("was never awaited" in str(item.message) for item in w)

    asyncio.run(_inside_loop())


def test_hermes_profiles_reads_live_wal_without_immutable(tmp_path: Path) -> None:
    db = str(tmp_path / "state.db")
    with sqlite3.connect(db) as conn:
        conn.execute("PRAGMA journal_mode=WAL;")
        conn.execute("CREATE TABLE sessions (id TEXT PRIMARY KEY)")
        conn.execute("INSERT INTO sessions (id) VALUES ('s1')")
    with hermes_profiles._open_ro_db(db) as conn:
        row = conn.execute("SELECT id FROM sessions WHERE id = 's1'").fetchone()
    assert row is not None and row[0] == "s1"


def test_chat_router_does_not_call_smarthome_solely_for_room_hint(monkeypatch: pytest.MonkeyPatch) -> None:
    sh_called = False

    async def _fake_sh(*_a, **_kw):
        nonlocal sh_called
        sh_called = True
        return "should not run"

    monkeypatch.setattr(chat_router, "classify_intent_with_ai", AsyncMock(return_value={"intent": "CONVERSATIONAL_RAG", "room_hint": "Wohnzimmer"}))
    monkeypatch.setattr(chat_router, "get_device_room", lambda *_a: {"area_name": "Wohnzimmer"})
    monkeypatch.setattr(chat_router, "try_execute_instant_smarthome", _fake_sh)

    res = asyncio.run(chat_router.dispatch_smart_chat_route("Erkläre mir TCP", "u1", origin_device_id="tv1"))
    assert res is None
    assert sh_called is False


def test_stream_upstream_events_image_bypasses_hermes_and_emits_error_on_failure(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    hermes_called = False

    async def _fake_hermes(*_a, **_kw):
        nonlocal hermes_called
        hermes_called = True
        yield b""

    async def _failing_omni(*_a, **_kw):
        raise UpstreamError("omni down")
        yield b""  # pragma: no cover

    monkeypatch.setattr(telegram_sync.upstream, "hermes_stream", _fake_hermes)
    monkeypatch.setattr(telegram_sync.upstream, "omniroute_stream", _failing_omni)

    async def _collect():
        return [ev async for ev in telegram_sync._stream_upstream_events("s1", "Was ist das?", image_b64="abc")]

    events = asyncio.run(_collect())
    assert hermes_called is False
    assert len(events) == 1 and events[0][0] == "error"


def test_webhook_sync_bot_message_uses_owner_id_and_requires_secret(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setattr(telegram_sync, "SYNC_DB_PATH", str(tmp_path / "hub_sync.db"))
    monkeypatch.setenv("HUB_OWNER_USER_ID", "4242")
    monkeypatch.setenv("TELEGRAM_WEBHOOK_SECRET", "s3cr3t")
    monkeypatch.setattr(telegram_sync, "request_user", lambda _r: None)
    monkeypatch.setattr(telegram_sync, "publish_sync_event", AsyncMock())

    body = {"message": {"message_id": 7, "message_thread_id": 0, "text": "Bot reply", "from": {"id": 999999, "is_bot": True}}}

    async def _run():
        bad_req = make_mocked_request("POST", "/api/v1/webhook/telegram-sync", headers={"X-Telegram-Bot-Api-Secret-Token": "wrong"})
        bad_req.json = AsyncMock(return_value=body)  # type: ignore[method-assign]
        bad_resp = await telegram_sync.api_telegram_webhook_sync(bad_req)
        assert bad_resp.status == 401

        ok_req = make_mocked_request("POST", "/api/v1/webhook/telegram-sync", headers={"X-Telegram-Bot-Api-Secret-Token": "s3cr3t"})
        ok_req.json = AsyncMock(return_value=body)  # type: ignore[method-assign]
        ok_resp = await telegram_sync.api_telegram_webhook_sync(ok_req)
        assert ok_resp.status == 200
        payload = json.loads(ok_resp.text)
        assert payload["message"]["role"] == "assistant"
        assert payload["thread_id"].startswith("sp_4242_")
        with sqlite3.connect(telegram_sync.SYNC_DB_PATH) as conn:
            row = conn.execute(
                "SELECT user_id FROM chat_messages WHERE msg_id = ?", (payload["message"]["msg_id"],)
            ).fetchone()
        assert row is not None and row[0] == "4242"

    asyncio.run(_run())


def test_auth_middleware_gates_telegram_sync_webhook(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("TELEGRAM_WEBHOOK_SECRET", "topsecret")
    monkeypatch.setattr(auth, "request_user", lambda _r: None)

    async def _handler(_req):
        return aiohttp.web.json_response({"ok": True})

    async def _run():
        r_missing = make_mocked_request("POST", "/api/v1/webhook/telegram-sync")
        assert (await auth.auth_middleware(r_missing, _handler)).status == 401
        r_ok = make_mocked_request(
            "POST", "/api/v1/webhook/telegram-sync", headers={"X-Telegram-Bot-Api-Secret-Token": "topsecret"}
        )
        assert (await auth.auth_middleware(r_ok, _handler)).status == 200

    asyncio.run(_run())


def test_query_chat_history_and_internal_route(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    from server.hermes_hub import hermes_mcp_api, mcp_cevlon_hub_tools

    db = str(tmp_path / "sync.db")
    with telegram_sync_db.open_sync_db(db) as conn:
        conn.execute(
            "INSERT INTO chat_threads (thread_id, user_id, title, specialist_slug, updated_at) VALUES (?, ?, ?, ?, ?)",
            ("t1", "u1", "Infra", "infra-ops", 10.0),
        )
        for i, txt in enumerate(("hello world", "docker status", "hello again", "omniroute fast")):
            conn.execute(
                "INSERT INTO chat_messages (msg_id, thread_id, user_id, role, content, created_at) "
                "VALUES (?, ?, ?, ?, ?, ?)",
                (f"m{i}", "t1", "u1", "user", txt, 100.0 + i),
            )

    latest = telegram_sync_db.query_chat_history(db, limit=2)
    assert [m["content"] for m in latest] == ["hello again", "omniroute fast"]
    assert latest[0]["thread_title"] == "Infra"

    filtered = telegram_sync_db.query_chat_history(db, query="HELLO", limit=10)
    assert [m["content"] for m in filtered] == ["hello world", "hello again"]

    monkeypatch.setattr(telegram_sync, "SYNC_DB_PATH", db)
    monkeypatch.setattr(hermes_mcp_api, "_require_internal_auth", lambda _r: "u1")

    called: list[tuple[str, str, dict | None]] = []

    async def _fake_hub_req(method: str, path: str, params=None, body=None):
        called.append((method, path, params))
        return {"ok": True, "messages": []}

    monkeypatch.setattr(mcp_cevlon_hub_tools, "_hub_req", _fake_hub_req)

    async def _run():
        req = make_mocked_request("GET", "/api/internal/hermes/chat/history?query=hello&limit=5")
        resp = await hermes_mcp_api.internal_chat_history(req)
        assert resp.status == 200
        data = json.loads(resp.text)
        assert data["ok"] is True and data["count"] == 2
        assert [m["content"] for m in data["messages"]] == ["hello world", "hello again"]
        await mcp_cevlon_hub_tools.call_hub_tool("cevlon_chat_history", {"query": "hello", "limit": 5})

    asyncio.run(_run())
    assert called == [("GET", "/api/internal/hermes/chat/history", {"query": "hello", "limit": "5"})]
