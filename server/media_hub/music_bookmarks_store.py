# SPDX-License-Identifier: GPL-3.0-only
"""UTF-8 JSON store for audio/podcast bookmarks and per-track lyrics sync offsets."""

from __future__ import annotations

import json
import threading
import time
import uuid
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Any


@dataclass(slots=True)
class AudioBookmarkRecord:
    id: str
    track_id: str
    title: str
    position_ms: int
    note: str = ""
    created_at_ms: int = 0


class MusicBookmarksStore:
    """Thread-safe persistent store for Rhythm-parity bookmarks and lyric sync offsets."""

    def __init__(self, path: Path) -> None:
        self._path = path
        self._lock = threading.Lock()
        self._bookmarks: list[AudioBookmarkRecord] = []
        self._lyrics_offsets: dict[str, int] = {}
        self._smart_playlists: list[dict[str, Any]] = []
        self._load()

    def list_bookmarks(self, track_id: str = "") -> list[dict[str, Any]]:
        with self._lock:
            rows = (
                [b for b in self._bookmarks if b.track_id == track_id]
                if track_id
                else list(self._bookmarks)
            )
            return [asdict(b) for b in rows]

    def add_bookmark(
        self,
        track_id: str,
        title: str,
        position_ms: int,
        note: str = "",
    ) -> dict[str, Any]:
        clean_id = track_id.strip()
        if not clean_id:
            raise ValueError("track_id is required")
        rec = AudioBookmarkRecord(
            id=str(uuid.uuid4()),
            track_id=clean_id,
            title=title.strip(),
            position_ms=max(0, int(position_ms)),
            note=note.strip(),
            created_at_ms=int(time.time() * 1000),
        )
        with self._lock:
            self._bookmarks.insert(0, rec)
            self._save_locked()
        return asdict(rec)

    def delete_bookmark(self, bookmark_id: str) -> bool:
        with self._lock:
            before = len(self._bookmarks)
            self._bookmarks = [b for b in self._bookmarks if b.id != bookmark_id]
            removed = len(self._bookmarks) < before
            if removed:
                self._save_locked()
            return removed

    def get_lyrics_offset(self, track_id: str) -> int:
        with self._lock:
            return int(self._lyrics_offsets.get(track_id.strip(), 0))

    def set_lyrics_offset(self, track_id: str, offset_ms: int) -> int:
        clean_id = track_id.strip()
        if not clean_id:
            raise ValueError("track_id is required")
        clamped = max(-10_000, min(10_000, int(offset_ms)))
        with self._lock:
            self._lyrics_offsets[clean_id] = clamped
            self._save_locked()
        return clamped

    def get_smart_playlists(self) -> list[dict[str, Any]]:
        with self._lock:
            return list(self._smart_playlists)

    def set_smart_playlists(self, playlists: list[dict[str, Any]]) -> list[dict[str, Any]]:
        cleaned = [p for p in playlists if isinstance(p, dict)]
        with self._lock:
            self._smart_playlists = cleaned
            self._save_locked()
        return list(cleaned)

    def export_state(self) -> dict[str, Any]:
        with self._lock:
            return {
                "schema_version": 1,
                "exported_at_ms": int(time.time() * 1000),
                "bookmarks": [asdict(b) for b in self._bookmarks],
                "lyrics_offsets": dict(self._lyrics_offsets),
                "smart_playlists": list(self._smart_playlists),
            }

    def import_state(self, payload: dict[str, Any]) -> dict[str, int]:
        added_bm = 0
        with self._lock:
            existing = {b.id for b in self._bookmarks}
            for raw in payload.get("bookmarks", []):
                if not isinstance(raw, dict):
                    continue
                bid = str(raw.get("id") or uuid.uuid4())
                if bid in existing or not str(raw.get("track_id", "")).strip():
                    continue
                self._bookmarks.append(
                    AudioBookmarkRecord(
                        id=bid,
                        track_id=str(raw["track_id"]).strip(),
                        title=str(raw.get("title", "")),
                        position_ms=max(0, int(raw.get("position_ms", 0))),
                        note=str(raw.get("note", "")),
                        created_at_ms=int(raw.get("created_at_ms", int(time.time() * 1000))),
                    )
                )
                existing.add(bid)
                added_bm += 1
            offsets = payload.get("lyrics_offsets", {})
            if isinstance(offsets, dict):
                for k, v in offsets.items():
                    if isinstance(v, (int, float)):
                        self._lyrics_offsets[str(k)] = max(-10_000, min(10_000, int(v)))
            sps = payload.get("smart_playlists")
            if isinstance(sps, list):
                self._smart_playlists = [p for p in sps if isinstance(p, dict)]
            self._save_locked()
        return {"bookmarks_added": added_bm, "offsets_total": len(self._lyrics_offsets), "smart_playlists": len(self._smart_playlists)}

    def _load(self) -> None:
        if not self._path.is_file():
            return
        try:
            data = json.loads(self._path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return
        for raw in data.get("bookmarks", []):
            if not isinstance(raw, dict):
                continue
            self._bookmarks.append(
                AudioBookmarkRecord(
                    id=str(raw.get("id", "")),
                    track_id=str(raw.get("track_id", "")),
                    title=str(raw.get("title", "")),
                    position_ms=max(0, int(raw.get("position_ms", 0))),
                    note=str(raw.get("note", "")),
                    created_at_ms=int(raw.get("created_at_ms", 0)),
                )
            )
        offsets = data.get("lyrics_offsets", {})
        if isinstance(offsets, dict):
            self._lyrics_offsets = {
                str(k): max(-10_000, min(10_000, int(v)))
                for k, v in offsets.items()
                if isinstance(v, (int, float))
            }
        sps = data.get("smart_playlists", [])
        if isinstance(sps, list):
            self._smart_playlists = [p for p in sps if isinstance(p, dict)]

    def _save_locked(self) -> None:
        self._path.parent.mkdir(parents=True, exist_ok=True)
        payload = {
            "bookmarks": [asdict(b) for b in self._bookmarks],
            "lyrics_offsets": self._lyrics_offsets,
            "smart_playlists": self._smart_playlists,
        }
        tmp = self._path.with_suffix(".tmp")
        tmp.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
        tmp.replace(self._path)
