# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for fallback memory graph store, /api/memory CRUD, pgvector DDL, and asyncpg fallback."""

from __future__ import annotations

import asyncio
from pathlib import Path

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from server.hermes_hub import memory_routes as mem_mod
from server.hermes_hub import pg_async_pool
from server.hermes_hub.hmas.memory import engine_schema


class _FakePostgresError(Exception):
    """Simulates asyncpg.PostgresError (subclasses Exception directly)."""


class _FakeConn:
    async def fetch(self, _query: str, *_args):
        raise _FakePostgresError("relation missing")

    async def execute(self, _query: str, *_args):
        raise _FakePostgresError("syntax error")


class _FakeAcquireCtx:
    async def __aenter__(self):
        return _FakeConn()

    async def __aexit__(self, *_exc):
        return False


class _FakePool:
    def acquire(self):
        return _FakeAcquireCtx()


@pytest.mark.asyncio
async def test_pg_async_pool_falls_back_on_postgres_error(monkeypatch: pytest.MonkeyPatch) -> None:
    async def _fake_ensure(*_args, **_kwargs):
        return _FakePool()

    monkeypatch.setattr(pg_async_pool, "ensure_shared_pg_pool", _fake_ensure)
    assert await pg_async_pool.pg_fetch("SELECT 1") == []
    assert await pg_async_pool.pg_execute("UPDATE x SET y = 1") is False


@pytest.mark.asyncio
async def test_pg_async_pool_propagates_cancelled_error(monkeypatch: pytest.MonkeyPatch) -> None:
    class _CancelConn:
        async def fetch(self, _q: str, *_a):
            raise asyncio.CancelledError

    class _CancelCtx:
        async def __aenter__(self):
            return _CancelConn()

        async def __aexit__(self, *_e):
            return False

    class _CancelPool:
        def acquire(self):
            return _CancelCtx()

    async def _fake_ensure(*_args, **_kwargs):
        return _CancelPool()

    monkeypatch.setattr(pg_async_pool, "ensure_shared_pg_pool", _fake_ensure)
    with pytest.raises(asyncio.CancelledError):
        await pg_async_pool.pg_fetch("SELECT 1")


def test_engine_schema_includes_pgvector_and_missing_tables() -> None:
    sql = engine_schema.PG_SCHEMA_SQL
    assert "CREATE EXTENSION IF NOT EXISTS vector" in sql
    assert "valid_from TIMESTAMPTZ" in sql
    assert "valid_until TIMESTAMPTZ" in sql
    assert "CREATE TABLE IF NOT EXISTS rag_chunks" in sql
    assert "CREATE TABLE IF NOT EXISTS telegram_messages_log" in sql


@pytest.mark.asyncio
async def test_memory_routes_crud_without_external_graph_memory(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.setenv("HUB_DATA_DIR", str(tmp_path))
    monkeypatch.setattr(mem_mod, "request_user", lambda _req: "tester")
    monkeypatch.setattr(mem_mod, "is_allowed", lambda _uid: True)

    app = web.Application()
    app.add_routes(mem_mod.memory_routes)
    async with TestClient(TestServer(app)) as client:
        r_post = await client.post(
            "/api/memory",
            json={"name": "LivingRoomLamp", "label": "Device", "summary": "Desk warm light"},
        )
        assert r_post.status == 200
        body_post = await r_post.json()
        assert body_post["ok"] is True

        r_get = await client.get("/api/memory?q=LivingRoom")
        assert r_get.status == 200
        body_get = await r_get.json()
        assert body_get["graph_count"] == 1
        assert body_get["graph_facts"][0]["name"] == "LivingRoomLamp"

        r_del = await client.delete("/api/memory/LivingRoomLamp")
        assert r_del.status == 200
        assert (await r_del.json())["ok"] is True

        r_get2 = await client.get("/api/memory?q=LivingRoom")
        assert (await r_get2.json())["graph_count"] == 0
