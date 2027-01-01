# SPDX-License-Identifier: GPL-3.0-only
"""Tests for MusicBookmarksStore migration locking, smart-playlist safety, and atomic saves."""

from __future__ import annotations

import asyncio
import json
from pathlib import Path
from typing import Any

import pytest
from server.media_hub.music_bookmarks_store import MusicBookmarksStore


class _FakeAsyncDB:
    def __init__(self) -> None:
        self._sqlite_conn = object()
        self.bookmarks: dict[str, dict[str, Any]] = {}
        self.offsets: dict[str, dict[str, Any]] = {}
        self.smart_playlists: dict[str, dict[str, Any]] = {}
        self.fail_on_upsert: str | None = None
        self.fail_import_once = False
        self.bookmark_upsert_calls = 0
        self.upsert_delay_s = 0.0
        self.execute_log: list[tuple[str, tuple[Any, ...]]] = []

    async def fetch_all(self, sql: str, params: tuple[Any, ...] = ()) -> list[dict[str, Any]]:
        if "FROM music_bookmarks" in sql:
            rows = list(self.bookmarks.values())
            if params:
                rows = [r for r in rows if r["track_id"] == params[0]]
            return rows
        if "FROM smart_playlists" in sql:
            return [
                {
                    "id": r["id"],
                    "name": r["name"],
                    "definition_json": json.dumps(r["definition_json"]),
                }
                for r in sorted(self.smart_playlists.values(), key=lambda x: (x["sort_order"], x["id"]))
            ]
        if "FROM lyrics_offsets" in sql:
            return list(self.offsets.values())
        return []

    async def fetch_one(self, sql: str, params: tuple[Any, ...] = ()) -> dict[str, Any] | None:
        if "FROM music_bookmarks" in sql:
            return self.bookmarks.get(str(params[0]))
        if "FROM lyrics_offsets" in sql:
            return self.offsets.get(str(params[0]))
        return None

    async def upsert(self, table: str, key: str, row: dict[str, Any]) -> None:
        if self.upsert_delay_s > 0:
            await asyncio.sleep(self.upsert_delay_s)
        if table == "music_bookmarks":
            self.bookmark_upsert_calls += 1
        if self.fail_import_once and table == "music_bookmarks":
            self.fail_import_once = False
            raise RuntimeError("transient db error")
        if self.fail_on_upsert and table == "smart_playlists" and row.get("id") == self.fail_on_upsert:
            raise RuntimeError("upsert failed mid-loop")
        store = {
            "music_bookmarks": self.bookmarks,
            "lyrics_offsets": self.offsets,
            "smart_playlists": self.smart_playlists,
        }[table]
        store[str(row[key])] = dict(row)

    async def execute(self, sql: str, params: tuple[Any, ...] = ()) -> None:
        self.execute_log.append((sql, params))
        if sql.startswith("DELETE FROM smart_playlists WHERE id NOT IN"):
            keep = set(params)
            self.smart_playlists = {k: v for k, v in self.smart_playlists.items() if k in keep}
        elif sql == "DELETE FROM smart_playlists":
            self.smart_playlists.clear()


@pytest.mark.asyncio
async def test_concurrent_migration_runs_once(tmp_path: Path) -> None:
    legacy = tmp_path / "music_bookmarks.json"
    legacy.write_text(
        json.dumps(
            {
                "bookmarks": [{"id": "bm1", "track_id": "t1", "title": "Intro", "position_ms": 1000}],
                "lyrics_offsets": {"t1": 250},
                "smart_playlists": [{"id": "sp1", "name": "Chill"}],
            }
        ),
        encoding="utf-8",
    )
    db = _FakeAsyncDB()
    db.upsert_delay_s = 0.02
    store = MusicBookmarksStore(path=legacy, db=db)

    r1, r2 = await asyncio.gather(store.alist_bookmarks(), store.alist_bookmarks())
    assert db.bookmark_upsert_calls == 1
    assert len(r1) == 1 and r1[0]["id"] == "bm1"
    assert len(r2) == 1 and r2[0]["id"] == "bm1"
    assert db.offsets["t1"]["offset_ms"] == 250
    assert "sp1" in db.smart_playlists
    assert not legacy.exists()
    assert legacy.with_suffix(".json.migrated").is_file()


@pytest.mark.asyncio
async def test_migration_retries_after_import_failure(tmp_path: Path) -> None:
    legacy = tmp_path / "music_bookmarks.json"
    legacy.write_text(
        json.dumps({"bookmarks": [{"id": "bm2", "track_id": "t2", "title": "Hook", "position_ms": 500}]}),
        encoding="utf-8",
    )
    db = _FakeAsyncDB()
    db.fail_import_once = True
    store = MusicBookmarksStore(path=legacy, db=db)

    with pytest.raises(RuntimeError, match="transient db error"):
        await store.alist_bookmarks()
    assert legacy.is_file()

    rows = await store.alist_bookmarks()
    assert not legacy.exists()
    assert len(rows) == 1 and rows[0]["id"] == "bm2"


@pytest.mark.asyncio
async def test_aimport_state_migrates_legacy_first(tmp_path: Path) -> None:
    legacy = tmp_path / "music_bookmarks.json"
    legacy.write_text(
        json.dumps({"lyrics_offsets": {"t1": 100}, "smart_playlists": [{"id": "old", "name": "Old"}]}),
        encoding="utf-8",
    )
    db = _FakeAsyncDB()
    store = MusicBookmarksStore(path=legacy, db=db)
    await store.aimport_state({"lyrics_offsets": {"t1": 500}, "smart_playlists": [{"id": "new", "name": "New"}]})
    assert not legacy.exists()
    assert db.offsets["t1"]["offset_ms"] == 500
    assert set(db.smart_playlists.keys()) == {"new"}


@pytest.mark.asyncio
async def test_smart_playlists_upsert_before_prune_and_serialized() -> None:
    db = _FakeAsyncDB()
    store = MusicBookmarksStore(db=db)
    await store.aset_smart_playlists([{"id": "keep", "name": "Keep"}, {"id": "old", "name": "Old"}])

    db.fail_on_upsert = "bad"
    with pytest.raises(RuntimeError, match="upsert failed mid-loop"):
        await store.aset_smart_playlists([{"id": "keep", "name": "Keep2"}, {"id": "bad", "name": "Bad"}])
    assert "old" in db.smart_playlists and "keep" in db.smart_playlists

    db.fail_on_upsert = None
    db.upsert_delay_s = 0.01
    await asyncio.gather(
        store.aset_smart_playlists([{"id": "a", "name": "A"}]),
        store.aset_smart_playlists([{"id": "b", "name": "B"}]),
    )
    assert len(db.smart_playlists) == 1
    assert set(db.smart_playlists.keys()) in ({"a"}, {"b"})


def test_sync_fallback_atomic_write_utf8(tmp_path: Path) -> None:
    path = tmp_path / "nested" / "bookmarks.json"
    store = MusicBookmarksStore(path=path)
    created = store.add_bookmark("t1", "Café Track", 1234, "noté")
    assert path.is_file()
    raw = json.loads(path.read_text(encoding="utf-8"))
    assert raw["bookmarks"][0]["id"] == created["id"]
    assert raw["bookmarks"][0]["title"] == "Café Track"
