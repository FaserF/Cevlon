# SPDX-License-Identifier: GPL-3.0-only
"""Persistent SQLite / MariaDB registry for paired Nintendo Switch CFW devices."""

from __future__ import annotations

import json
import time
from typing import Any

_SQLITE_DDL = """CREATE TABLE IF NOT EXISTS switch_devices (
    device_id TEXT PRIMARY KEY,
    device_name TEXT NOT NULL DEFAULT 'Nintendo Switch',
    app_version TEXT DEFAULT '',
    ulaunch_active INTEGER DEFAULT 0,
    bg_music_active INTEGER DEFAULT 0,
    bg_music_title TEXT DEFAULT '',
    capabilities_json TEXT DEFAULT '[]',
    last_seen_at REAL DEFAULT 0,
    created_at REAL DEFAULT 0
)"""

_MYSQL_DDL = """CREATE TABLE IF NOT EXISTS switch_devices (
    device_id VARCHAR(128) PRIMARY KEY,
    device_name VARCHAR(255) NOT NULL DEFAULT 'Nintendo Switch',
    app_version VARCHAR(64) DEFAULT '',
    ulaunch_active TINYINT(1) DEFAULT 0,
    bg_music_active TINYINT(1) DEFAULT 0,
    bg_music_title VARCHAR(255) DEFAULT '',
    capabilities_json LONGTEXT,
    last_seen_at DOUBLE DEFAULT 0,
    created_at DOUBLE DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4"""


def _row_to_dict(row: dict[str, Any]) -> dict[str, Any]:
    raw_caps = row.get("capabilities_json") or "[]"
    try:
        caps = json.loads(raw_caps) if isinstance(raw_caps, str) else list(raw_caps)
    except (TypeError, ValueError):
        caps = []
    return {
        "device_id": str(row.get("device_id") or ""),
        "device_name": str(row.get("device_name") or "Nintendo Switch"),
        "app_version": str(row.get("app_version") or ""),
        "ulaunch_active": bool(row.get("ulaunch_active")),
        "bg_music_active": bool(row.get("bg_music_active")),
        "bg_music_title": str(row.get("bg_music_title") or ""),
        "capabilities": caps if isinstance(caps, list) else [],
        "last_seen_at": float(row.get("last_seen_at") or 0.0),
        "created_at": float(row.get("created_at") or 0.0),
    }


class SwitchDeviceStore:
    """Thin repository over ``DatabaseManager`` for ``switch_devices``."""

    def __init__(self, db: Any) -> None:
        self.db = db
        self._ready = False

    async def ensure_schema(self) -> None:
        if self._ready or self.db is None:
            return
        await self.db.execute(_SQLITE_DDL, sql_mysql=_MYSQL_DDL)
        self._ready = True

    async def upsert_device(
        self,
        *,
        device_id: str,
        device_name: str = "Nintendo Switch",
        app_version: str = "",
        ulaunch_active: bool = False,
        bg_music_active: bool = False,
        bg_music_title: str = "",
        capabilities: list[str] | None = None,
    ) -> dict[str, Any]:
        await self.ensure_schema()
        now = time.time()
        clean_id = device_id.strip()[:128]
        clean_name = (device_name or "Nintendo Switch").strip()[:255]
        caps = [str(c) for c in (capabilities or []) if str(c).strip()][:32]

        existing = await self.db.fetch_one(
            "SELECT created_at FROM switch_devices WHERE device_id = ?",
            (clean_id,),
        )
        created_at = float(existing["created_at"]) if existing and existing.get("created_at") else now
        await self.db.upsert(
            "switch_devices",
            "device_id",
            {
                "device_id": clean_id,
                "device_name": clean_name,
                "app_version": app_version.strip()[:64],
                "ulaunch_active": 1 if ulaunch_active else 0,
                "bg_music_active": 1 if bg_music_active else 0,
                "bg_music_title": bg_music_title.strip()[:255],
                "capabilities_json": caps,
                "last_seen_at": now,
                "created_at": created_at,
            },
        )
        return {
            "device_id": clean_id,
            "device_name": clean_name,
            "app_version": app_version.strip()[:64],
            "ulaunch_active": bool(ulaunch_active),
            "bg_music_active": bool(bg_music_active),
            "bg_music_title": bg_music_title.strip()[:255],
            "capabilities": caps,
            "last_seen_at": now,
            "created_at": created_at,
        }

    async def list_devices(self) -> list[dict[str, Any]]:
        await self.ensure_schema()
        rows = await self.db.fetch_all(
            "SELECT device_id, device_name, app_version, ulaunch_active, bg_music_active, "
            "bg_music_title, capabilities_json, last_seen_at, created_at "
            "FROM switch_devices ORDER BY last_seen_at DESC"
        )
        return [_row_to_dict(r) for r in rows]
