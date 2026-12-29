# SPDX-License-Identifier: GPL-3.0-only
"""Tests for Rhythm + PixelMusic parity DB persistence, legacy migration, and FastAPI routes."""

from __future__ import annotations

import asyncio
import json
from pathlib import Path
from types import SimpleNamespace

from fastapi import FastAPI
from fastapi.testclient import TestClient

from media_hub.db import DatabaseManager
from media_hub.listening_stats import ListeningStatsService
from media_hub.music_bookmarks_store import MusicBookmarksStore
from media_hub.routes_music_parity import build_music_parity_router
from media_hub.scrobbler import ScrobbleQueue


def test_bookmarks_crud_and_offset_clamping(tmp_path: Path) -> None:
    store = MusicBookmarksStore(tmp_path / "music_bookmarks.json")
    bm = store.add_bookmark("t1", "Nightcall", 42_500, "Best drop")
    assert bm["position_ms"] == 42_500
    assert len(store.list_bookmarks("t1")) == 1
    assert store.set_lyrics_offset("t1", 99_999) == 10_000
    assert store.set_lyrics_offset("t1", -99_999) == -10_000

    reloaded = MusicBookmarksStore(tmp_path / "music_bookmarks.json")
    assert len(reloaded.list_bookmarks("t1")) == 1
    assert reloaded.get_lyrics_offset("t1") == -10_000
    assert reloaded.delete_bookmark(bm["id"]) is True
    assert reloaded.list_bookmarks("t1") == []


def test_smart_playlists_and_backup_round_trip(tmp_path: Path) -> None:
    src = MusicBookmarksStore(tmp_path / "src.json")
    src.add_bookmark("t2", "Resonance", 15_000, "Intro")
    src.set_lyrics_offset("t2", 250)
    src.set_smart_playlists([{"id": "sp1", "name": "Lossless Favs", "rules": []}])
    exported = src.export_state()

    dst = MusicBookmarksStore(tmp_path / "dst.json")
    res = dst.import_state(exported)
    assert res["bookmarks_added"] == 1
    assert res["smart_playlists"] == 1
    assert dst.get_lyrics_offset("t2") == 250
    res2 = dst.import_state(exported)
    assert res2["bookmarks_added"] == 0


def test_sqlite_db_migration_and_async_crud(tmp_path: Path) -> None:
    async def _run() -> None:
        legacy = tmp_path / "music_bookmarks.json"
        legacy.write_text(
            json.dumps(
                {
                    "bookmarks": [
                        {"id": "legacy-1", "track_id": "tr-9", "title": "Afterglow", "position_ms": 12000, "note": "Solo"}
                    ],
                    "lyrics_offsets": {"tr-9": -400},
                    "smart_playlists": [{"id": "sp-legacy", "name": "Legacy Mix", "rules": []}],
                }
            ),
            encoding="utf-8",
        )
        db = DatabaseManager(tmp_path / "hub.db")
        await db.initialize()
        try:
            store = MusicBookmarksStore(path=legacy, db=db)
            bms = await store.alist_bookmarks("tr-9")
            assert len(bms) == 1 and bms[0]["id"] == "legacy-1"
            assert not legacy.exists()
            assert (tmp_path / "music_bookmarks.json.migrated").is_file()
            assert await store.aget_lyrics_offset("tr-9") == -400
            assert (await store.aget_smart_playlists())[0]["id"] == "sp-legacy"

            created = await store.aadd_bookmark("tr-10", "Midnight", 33_000, "Bridge")
            assert await store.aset_lyrics_offset("tr-10", 50_000) == 10_000
            assert await store.ais_event_synced("ev-1") is False
            await store.amark_event_synced("ev-1", track_id="tr-10", title="Midnight", artist="M83", listened_sec=95.0)
            assert await store.ais_event_synced("ev-1") is True
            assert await store.adelete_bookmark(created["id"]) is True
            assert await store.adelete_bookmark(created["id"]) is False
        finally:
            await db.close()

    asyncio.run(_run())


def test_music_parity_routes_end_to_end_with_sqlite_stats_and_scrobbler(tmp_path: Path) -> None:
    db = DatabaseManager(tmp_path / "routes.db")
    asyncio.run(db.initialize())
    stats = ListeningStatsService(tmp_path)
    scrobble_q = ScrobbleQueue(tmp_path)
    state = SimpleNamespace(
        data_dir=tmp_path,
        db=db,
        listening_stats=stats,
        scrobble_queue=scrobble_q,
        cache=None,
    )
    app = FastAPI()
    app.include_router(build_music_parity_router(state, lambda: {"user_id": "tester"}))

    try:
        with TestClient(app) as client:
            r_add = client.post(
                "/api/v1/music/bookmarks",
                json={"track_id": "k1", "title": "Solaris", "position_ms": 21000, "note": "Drop"},
            )
            assert r_add.status_code == 200
            bm_id = r_add.json()["bookmark"]["id"]

            assert len(client.get("/api/v1/music/bookmarks?track_id=k1").json()["bookmarks"]) == 1
            assert client.put("/api/v1/music/lyrics/offset", json={"track_id": "k1", "offset_ms": 350}).json()["offset_ms"] == 350
            assert client.get("/api/v1/music/lyrics/offset?track_id=k1").json()["offset_ms"] == 350

            r_sp = client.put("/api/v1/music/smart-playlists", json={"playlists": [{"id": "s1", "name": "Favorites"}]})
            assert r_sp.status_code == 200 and len(r_sp.json()["playlists"]) == 1
            assert len(client.get("/api/v1/music/smart-playlists").json()["playlists"]) == 1

            exported = client.get("/api/v1/music/backup/export").json()["backup"]
            assert exported["schema_version"] == 2
            assert exported["lyrics_offsets"]["k1"] == 350
            imp = client.post("/api/v1/music/backup/import", json=exported).json()
            assert imp["ok"] is True and imp["bookmarks_added"] == 0

            # /stats/sync must persist dedupe IDs, record into listening_stats, and enqueue scrobbles >= 30s
            ev_payload = {
                "events": [
                    {"event_id": "e1", "track_id": "t1", "title": "Echoes", "artist": "Pink Floyd", "listened_sec": 120.0},
                    {"event_id": "e2", "track_id": "t2", "title": "Short", "artist": "Artist", "listened_sec": 12.0},
                ]
            }
            s1 = client.post("/api/v1/music/stats/sync", json=ev_payload).json()
            assert s1 == {"ok": True, "accepted": 2, "deduplicated": 0, "scrobbled": 1}
            assert stats.summary("30d")["play_count"] == 2
            assert scrobble_q.pending_count == 1

            # Re-sending same event IDs must deduplicate durably via SQLite
            s2 = client.post("/api/v1/music/stats/sync", json=ev_payload).json()
            assert s2 == {"ok": True, "accepted": 0, "deduplicated": 2, "scrobbled": 0}
            assert stats.summary("30d")["play_count"] == 2

            assert client.delete(f"/api/v1/music/bookmarks/{bm_id}").json()["ok"] is True
            assert client.get("/api/v1/music/bookmarks?track_id=k1").json()["bookmarks"] == []
    finally:
        asyncio.run(db.close())
