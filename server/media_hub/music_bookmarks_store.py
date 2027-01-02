# SPDX-License-Identifier: GPL-3.0-only
"""Persistent store for audio/podcast bookmarks, lyrics offsets, smart playlists & synced stat IDs.

Supports async SQLite/MariaDB via ``DatabaseManager`` (with one-time legacy JSON import) and
retains thread-safe JSON file fallback methods for standalone/unit-test use.
"""

from __future__ import annotations

import asyncio
import json
import logging
import math
import threading
import time
import uuid
import weakref
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Any

from server.common.atomic_json import atomic_write_json

_LOGGER = logging.getLogger("media_hub.music_bookmarks")


@dataclass(slots=True)
class AudioBookmarkRecord:
    id: str
    track_id: str
    title: str
    position_ms: int
    note: str = ""
    created_at_ms: int = 0


def _clamp_offset(offset_ms: int) -> int:
    return max(-10_000, min(10_000, int(offset_ms)))


def _now_ms() -> int:
    return int(time.time() * 1000)


def _is_valid_offset(val: Any) -> bool:
    return isinstance(val, (int, float)) and not isinstance(val, bool) and math.isfinite(val)


def _get_loop_lock(table: weakref.WeakKeyDictionary[asyncio.AbstractEventLoop, asyncio.Lock]) -> asyncio.Lock:
    loop = asyncio.get_running_loop()
    lock = table.get(loop)
    if lock is None:
        lock = asyncio.Lock()
        table[loop] = lock
    return lock


def _read_legacy_bookmarks_sync(path: Path) -> dict[str, Any] | None:
    return json.loads(path.read_text(encoding="utf-8")) if path.is_file() else None


def _mark_legacy_bookmarks_migrated_sync(path: Path) -> None:
    migrated_path = path.with_suffix(".json.migrated")
    if not migrated_path.exists():
        path.replace(migrated_path)
    else:
        path.replace(path.with_name(f"{path.stem}.{_now_ms()}.json.migrated"))


class MusicBookmarksStore:
    """Thread-safe DB-backed store with automatic legacy JSON migration and sync fallback."""

    def __init__(self, path: Path | None = None, db: Any = None) -> None:
        self._path = path
        self._db = db
        self._lock = threading.Lock()
        self._migrate_locks: weakref.WeakKeyDictionary[asyncio.AbstractEventLoop, asyncio.Lock] = weakref.WeakKeyDictionary()
        self._playlist_locks: weakref.WeakKeyDictionary[asyncio.AbstractEventLoop, asyncio.Lock] = weakref.WeakKeyDictionary()
        self._migrated = False
        self._bookmarks: list[AudioBookmarkRecord] = []
        self._lyrics_offsets: dict[str, int] = {}
        self._smart_playlists: list[dict[str, Any]] = []
        self._synced_events: set[str] = set()
        if self._path is not None and self._db is None:
            self._load()

    def _has_active_db(self) -> bool:
        if self._db is None:
            return False
        return bool(getattr(self._db, "_sqlite_conn", None) is not None or getattr(self._db, "_mysql_pool", None) is not None)

    async def _ensure_migrated(self) -> None:
        if self._migrated or not self._has_active_db():
            return
        async with _get_loop_lock(self._migrate_locks):
            if self._migrated or not self._has_active_db():
                return
            path = self._path
            if path is None:
                self._migrated = True
                return

            try:
                data = await asyncio.to_thread(_read_legacy_bookmarks_sync, path)
            except FileNotFoundError:
                self._migrated = True
                return
            except ValueError as exc:
                _LOGGER.warning("Legacy music_bookmarks.json unreadable: %s", exc)
                self._migrated = True
                return
            except OSError as exc:
                _LOGGER.warning("Legacy music_bookmarks.json I/O error: %s", exc)
                return
            if not isinstance(data, dict):
                self._migrated = True
                return
            await self._aimport_state_unlocked(data)
            self._migrated = True
            try:
                await asyncio.to_thread(_mark_legacy_bookmarks_migrated_sync, path)
            except OSError as exc:
                _LOGGER.debug("Could not rename migrated legacy JSON %s: %s", path, exc)

    # --- Async DB-first API (falls back to JSON/in-memory when no active DB) ---

    async def alist_bookmarks(self, track_id: str = "") -> list[dict[str, Any]]:
        if not self._has_active_db():
            return self.list_bookmarks(track_id)
        await self._ensure_migrated()
        if track_id.strip():
            rows = await self._db.fetch_all(
                "SELECT id, track_id, title, position_ms, note, created_at_ms "
                "FROM music_bookmarks WHERE track_id = ? ORDER BY created_at_ms DESC",
                (track_id.strip(),),
            )
        else:
            rows = await self._db.fetch_all(
                "SELECT id, track_id, title, position_ms, note, created_at_ms "
                "FROM music_bookmarks ORDER BY created_at_ms DESC"
            )
        return [
            {
                "id": str(r.get("id") or ""),
                "track_id": str(r.get("track_id") or ""),
                "title": str(r.get("title") or ""),
                "position_ms": max(0, int(r.get("position_ms") or 0)),
                "note": str(r.get("note") or ""),
                "created_at_ms": int(r.get("created_at_ms") or 0),
            }
            for r in rows
        ]

    async def aadd_bookmark(self, track_id: str, title: str, position_ms: int, note: str = "") -> dict[str, Any]:
        if not self._has_active_db():
            return await asyncio.to_thread(self.add_bookmark, track_id, title, position_ms, note)
        await self._ensure_migrated()
        clean_id = track_id.strip()
        if not clean_id:
            raise ValueError("track_id is required")
        rec = AudioBookmarkRecord(
            id=str(uuid.uuid4()),
            track_id=clean_id,
            title=title.strip(),
            position_ms=max(0, int(position_ms)),
            note=note.strip(),
            created_at_ms=_now_ms(),
        )
        await self._db.upsert("music_bookmarks", "id", asdict(rec))
        return asdict(rec)

    async def adelete_bookmark(self, bookmark_id: str) -> bool:
        if not self._has_active_db():
            return await asyncio.to_thread(self.delete_bookmark, bookmark_id)
        await self._ensure_migrated()
        row = await self._db.fetch_one("SELECT id FROM music_bookmarks WHERE id = ?", (bookmark_id,))
        if not row:
            return False
        await self._db.execute("DELETE FROM music_bookmarks WHERE id = ?", (bookmark_id,))
        return True

    async def aget_lyrics_offset(self, track_id: str) -> int:
        if not self._has_active_db():
            return self.get_lyrics_offset(track_id)
        await self._ensure_migrated()
        row = await self._db.fetch_one(
            "SELECT offset_ms FROM lyrics_offsets WHERE track_id = ?",
            (track_id.strip(),),
        )
        return int(row.get("offset_ms") or 0) if row else 0

    async def aset_lyrics_offset(self, track_id: str, offset_ms: int) -> int:
        if not self._has_active_db():
            return await asyncio.to_thread(self.set_lyrics_offset, track_id, offset_ms)
        await self._ensure_migrated()
        clean_id = track_id.strip()
        if not clean_id:
            raise ValueError("track_id is required")
        clamped = _clamp_offset(offset_ms)
        await self._db.upsert(
            "lyrics_offsets",
            "track_id",
            {"track_id": clean_id, "offset_ms": clamped, "updated_at_ms": _now_ms()},
        )
        return clamped

    async def aget_smart_playlists(self) -> list[dict[str, Any]]:
        if not self._has_active_db():
            return self.get_smart_playlists()
        await self._ensure_migrated()
        rows = await self._db.fetch_all(
            "SELECT id, name, definition_json FROM smart_playlists ORDER BY sort_order ASC, id ASC"
        )
        out: list[dict[str, Any]] = []
        for r in rows:
            try:
                parsed = json.loads(str(r.get("definition_json") or "{}"))
            except ValueError:
                parsed = {"id": str(r.get("id") or ""), "name": str(r.get("name") or "")}
            if isinstance(parsed, dict):
                out.append(parsed)
        return out

    async def _areplace_smart_playlists(self, cleaned: list[dict[str, Any]]) -> None:
        async with _get_loop_lock(self._playlist_locks):
            now_ms = _now_ms()
            kept_ids: list[str] = []
            for idx, p in enumerate(cleaned):
                pid = str(p.get("id") or f"sp_{idx}_{uuid.uuid4().hex[:8]}")
                await self._db.upsert(
                    "smart_playlists",
                    "id",
                    {
                        "id": pid,
                        "name": str(p.get("name") or pid),
                        "definition_json": p,
                        "sort_order": idx,
                        "updated_at_ms": now_ms,
                    },
                )
                kept_ids.append(pid)
            if kept_ids:
                placeholders = ",".join("?" for _ in kept_ids)
                await self._db.execute(
                    f"DELETE FROM smart_playlists WHERE id NOT IN ({placeholders})",
                    tuple(kept_ids),
                )
            else:
                await self._db.execute("DELETE FROM smart_playlists")

    async def aset_smart_playlists(self, playlists: list[dict[str, Any]]) -> list[dict[str, Any]]:
        if not self._has_active_db():
            return await asyncio.to_thread(self.set_smart_playlists, playlists)
        await self._ensure_migrated()
        cleaned = [p for p in playlists if isinstance(p, dict)]
        await self._areplace_smart_playlists(cleaned)
        return cleaned

    async def aexport_state(self) -> dict[str, Any]:
        if not self._has_active_db():
            return self.export_state()
        await self._ensure_migrated()
        bookmarks = await self.alist_bookmarks("")
        offset_rows = await self._db.fetch_all("SELECT track_id, offset_ms FROM lyrics_offsets")
        offsets = {str(r.get("track_id") or ""): int(r.get("offset_ms") or 0) for r in offset_rows}
        smart_playlists = await self.aget_smart_playlists()
        return {
            "schema_version": 2,
            "exported_at_ms": _now_ms(),
            "bookmarks": bookmarks,
            "lyrics_offsets": offsets,
            "smart_playlists": smart_playlists,
        }

    async def aimport_state(self, payload: dict[str, Any]) -> dict[str, int]:
        if not self._has_active_db():
            return await asyncio.to_thread(self.import_state, payload)
        await self._ensure_migrated()
        return await self._aimport_state_unlocked(payload)

    async def _aimport_state_unlocked(self, payload: dict[str, Any]) -> dict[str, int]:
        existing_rows = await self._db.fetch_all("SELECT id FROM music_bookmarks")
        existing = {str(r.get("id") or "") for r in existing_rows}
        added_bm = 0
        for raw in payload.get("bookmarks", []):
            if not isinstance(raw, dict):
                continue
            bid = str(raw.get("id") or uuid.uuid4())
            tid = str(raw.get("track_id") or "").strip()
            if bid in existing or not tid:
                continue
            rec = {
                "id": bid,
                "track_id": tid,
                "title": str(raw.get("title") or ""),
                "position_ms": max(0, int(raw.get("position_ms") or 0)),
                "note": str(raw.get("note") or ""),
                "created_at_ms": int(raw.get("created_at_ms") or _now_ms()),
            }
            await self._db.upsert("music_bookmarks", "id", rec)
            existing.add(bid)
            added_bm += 1

        offsets = payload.get("lyrics_offsets", {})
        offsets_total = 0
        if isinstance(offsets, dict):
            now_ms = _now_ms()
            for k, v in offsets.items():
                if _is_valid_offset(v) and str(k).strip():
                    await self._db.upsert(
                        "lyrics_offsets",
                        "track_id",
                        {"track_id": str(k).strip(), "offset_ms": _clamp_offset(int(v)), "updated_at_ms": now_ms},
                    )
                    offsets_total += 1

        sps = payload.get("smart_playlists")
        sp_count = 0
        if isinstance(sps, list):
            cleaned = [p for p in sps if isinstance(p, dict)]
            await self._areplace_smart_playlists(cleaned)
            sp_count = len(cleaned)
        return {"bookmarks_added": added_bm, "offsets_total": offsets_total, "smart_playlists": sp_count}

    async def ais_event_synced(self, event_id: str) -> bool:
        eid = event_id.strip()
        if not eid:
            return False
        if not self._has_active_db():
            with self._lock:
                return eid in self._synced_events
        row = await self._db.fetch_one("SELECT event_id FROM synced_stat_events WHERE event_id = ?", (eid,))
        return row is not None

    async def amark_event_synced(
        self, event_id: str, *, track_id: str = "", title: str = "", artist: str = "", listened_sec: float = 0.0, played_at: float = 0.0
    ) -> None:
        eid = event_id.strip()
        if not eid:
            return
        if not self._has_active_db():
            with self._lock:
                self._synced_events.add(eid)
            return
        await self._db.upsert("synced_stat_events", "event_id", {
            "event_id": eid, "track_id": track_id, "title": title, "artist": artist,
            "listened_sec": float(listened_sec), "played_at": float(played_at or time.time()), "synced_at": time.time(),
        })

    # --- Sync JSON/in-memory fallback methods ---

    def list_bookmarks(self, track_id: str = "") -> list[dict[str, Any]]:
        clean = track_id.strip()
        with self._lock:
            rows = [b for b in self._bookmarks if b.track_id == clean] if clean else list(self._bookmarks)
            return [asdict(b) for b in rows]

    def add_bookmark(self, track_id: str, title: str, position_ms: int, note: str = "") -> dict[str, Any]:
        clean_id = track_id.strip()
        if not clean_id:
            raise ValueError("track_id is required")
        rec = AudioBookmarkRecord(str(uuid.uuid4()), clean_id, title.strip(), max(0, int(position_ms)), note.strip(), _now_ms())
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
        clamped = _clamp_offset(offset_ms)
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
                "exported_at_ms": _now_ms(),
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
                        created_at_ms=int(raw.get("created_at_ms", _now_ms())),
                    )
                )
                existing.add(bid)
                added_bm += 1
            offsets = payload.get("lyrics_offsets", {})
            if isinstance(offsets, dict):
                for k, v in offsets.items():
                    if _is_valid_offset(v):
                        self._lyrics_offsets[str(k)] = _clamp_offset(int(v))
            sps = payload.get("smart_playlists")
            if isinstance(sps, list):
                self._smart_playlists = [p for p in sps if isinstance(p, dict)]
            self._save_locked()
        return {
            "bookmarks_added": added_bm,
            "offsets_total": len(self._lyrics_offsets),
            "smart_playlists": len(self._smart_playlists),
        }

    def _load(self) -> None:
        if self._path is None or not self._path.is_file():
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
                str(k): _clamp_offset(int(v))
                for k, v in offsets.items()
                if _is_valid_offset(v)
            }
        sps = data.get("smart_playlists", [])
        if isinstance(sps, list):
            self._smart_playlists = [p for p in sps if isinstance(p, dict)]

    def _save_locked(self) -> None:
        if self._path is None:
            return
        payload = {
            "bookmarks": [asdict(b) for b in self._bookmarks],
            "lyrics_offsets": self._lyrics_offsets,
            "smart_playlists": self._smart_playlists,
        }
        atomic_write_json(self._path, payload)
