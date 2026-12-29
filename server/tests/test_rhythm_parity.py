# SPDX-License-Identifier: GPL-3.0-only
"""Tests for Rhythm + PixelMusic parity endpoints and persistent bookmarks store."""

from __future__ import annotations

from pathlib import Path

from media_hub.music_bookmarks_store import MusicBookmarksStore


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
    # Re-importing the same snapshot must deduplicate bookmarks
    res2 = dst.import_state(exported)
    assert res2["bookmarks_added"] == 0
