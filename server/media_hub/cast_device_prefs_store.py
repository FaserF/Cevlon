# SPDX-License-Identifier: GPL-3.0-only
"""DB-first persistence helper for per-device Cast-Only & Connect preferences."""

from __future__ import annotations

import json
import logging
import time
from pathlib import Path
from typing import Any

_LOGGER = logging.getLogger("media_hub.cast_device_prefs")

ALLOWED_CAST_DEVICE_PREF_KEYS: frozenset[str] = frozenset(
    {
        "cast_only_mode",
        "enable_spotify_connect",
        "enable_youtube_lounge",
        "enable_dlna_dmr",
        "enable_airplay",
        "enable_screen_mirror",
        "youtube_target_app",
        "spotify_target_app",
        "dlna_target_app",
        "shorts_target_app",
        "return_to_ambient_on_stop_sec",
        "return_to_ambient_on_pause_sec",
        "return_in_full_tv_mode",
        "return_in_desktop_mode",
        "auto_wake_on_cast",
        "show_youtube_code_on_ambient",
        "media_router2_output_switcher",
        "hardware_volume_remote",
        "live_connect_mirror",
        "os_media_sync",
        "youtube_screen_id",
    }
)


def _fallback_path(state: Any) -> Path | None:
    data_dir = getattr(state, "data_dir", None)
    if data_dir is None:
        auth = getattr(state, "auth", None)
        data_dir = getattr(auth, "data_dir", None)
    if data_dir is None:
        return None
    return Path(data_dir) / "cast_device_prefs.json"


def _read_fallback(path: Path | None) -> dict[str, dict[str, Any]]:
    if path is None or not path.is_file():
        return {}
    try:
        raw = json.loads(path.read_text(encoding="utf-8"))
        return raw if isinstance(raw, dict) else {}
    except (OSError, ValueError) as exc:
        _LOGGER.warning("Could not read cast_device_prefs fallback: %s", exc)
        return {}


def _write_fallback(path: Path | None, data: dict[str, dict[str, Any]]) -> None:
    if path is None:
        return
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_suffix(".tmp")
        tmp.write_text(json.dumps(data, indent=2), encoding="utf-8")
        tmp.replace(path)
    except OSError as exc:
        _LOGGER.warning("Could not write cast_device_prefs fallback: %s", exc)


def _has_db(state: Any) -> bool:
    db = getattr(state, "db", None)
    if db is None:
        return False
    if not (hasattr(db, "get_cast_device_prefs") and hasattr(db, "upsert_cast_device_prefs")):
        return False
    return bool(getattr(db, "_sqlite_conn", None) is not None or getattr(db, "_mysql_pool", None) is not None)


def filter_cast_pref_updates(payload: dict[str, Any]) -> tuple[dict[str, Any], str]:
    raw_prefs = payload.get("prefs") if isinstance(payload.get("prefs"), dict) else payload
    filtered: dict[str, Any] = {k: v for k, v in raw_prefs.items() if k in ALLOWED_CAST_DEVICE_PREF_KEYS}
    screen_id = str(payload.get("youtube_screen_id") or filtered.get("youtube_screen_id") or "")
    if screen_id:
        filtered["youtube_screen_id"] = screen_id
    return filtered, screen_id


async def get_device_prefs(state: Any, device_id: str) -> dict[str, Any]:
    if _has_db(state):
        row = await state.db.get_cast_device_prefs(device_id)
        if row is not None:
            return row
        return {"device_id": device_id, "prefs": {}, "youtube_screen_id": "", "updated_at": 0.0}
    data = _read_fallback(_fallback_path(state))
    entry = data.get(device_id)
    if isinstance(entry, dict):
        return {
            "device_id": device_id,
            "prefs": entry.get("prefs") if isinstance(entry.get("prefs"), dict) else {},
            "youtube_screen_id": str(entry.get("youtube_screen_id") or ""),
            "updated_at": float(entry.get("updated_at") or 0.0),
        }
    return {"device_id": device_id, "prefs": {}, "youtube_screen_id": "", "updated_at": 0.0}


async def upsert_device_prefs(state: Any, device_id: str, payload: dict[str, Any]) -> dict[str, Any]:
    current = await get_device_prefs(state, device_id)
    updates, screen_id = filter_cast_pref_updates(payload)
    merged = {**current["prefs"], **updates}
    effective_screen_id = screen_id or str(current.get("youtube_screen_id") or "")
    if _has_db(state):
        return await state.db.upsert_cast_device_prefs(device_id, merged, youtube_screen_id=effective_screen_id)
    path = _fallback_path(state)
    data = _read_fallback(path)
    record = {
        "device_id": device_id,
        "prefs": merged,
        "youtube_screen_id": effective_screen_id,
        "updated_at": time.time(),
    }
    data[device_id] = record
    _write_fallback(path, data)
    return record


async def list_device_prefs(state: Any) -> list[dict[str, Any]]:
    if _has_db(state):
        return await state.db.list_cast_device_prefs()
    data = _read_fallback(_fallback_path(state))
    rows = [v for v in data.values() if isinstance(v, dict)]
    rows.sort(key=lambda r: float(r.get("updated_at") or 0.0), reverse=True)
    return rows
