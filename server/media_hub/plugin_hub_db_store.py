# SPDX-License-Identifier: GPL-3.0-only
"""SQLite-backed state storage and Fernet secret vault adapters for PluginHubService."""

from __future__ import annotations

import base64
import hashlib
import json
import logging
import os
import sqlite3
import threading
import time
from collections.abc import Callable
from pathlib import Path
from typing import Any

from cryptography.fernet import Fernet

_LOGGER = logging.getLogger("media_hub.plugin_hub_db_store")

_DDL_PLUGIN_HUB_STATE = """
CREATE TABLE IF NOT EXISTS plugin_hub_state (
    state_key TEXT PRIMARY KEY,
    payload_json TEXT NOT NULL,
    updated_at REAL NOT NULL
)
"""


def _derive_fernet_key(raw_secret: bytes) -> bytes:
    digest = hashlib.sha256(raw_secret + b":plugin-hub-fernet-v1").digest()
    return base64.urlsafe_b64encode(digest)


def _load_or_create_key_file(key_path: Path) -> bytes:
    if key_path.is_file():
        existing = key_path.read_bytes().strip()
        if existing:
            return existing
    key_path.parent.mkdir(parents=True, exist_ok=True)
    generated = Fernet.generate_key()
    fd = os.open(str(key_path), os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    try:
        with os.fdopen(fd, "wb") as handle:
            handle.write(generated)
    except Exception:
        if key_path.exists():
            key_path.unlink(missing_ok=True)
        raise
    try:
        os.chmod(key_path, 0o600)
    except OSError as exc:
        _LOGGER.debug("Could not chmod %s to 0600: %s", key_path, exc)
    return generated


class PluginHubVaultAdapter:
    """Fernet encryption adapter backed by ProviderVault key material or a 0600 key file."""

    def __init__(
        self,
        vault: Any = None,
        *,
        data_dir: Path | None = None,
        secret: bytes | None = None,
    ) -> None:
        vault_key = getattr(vault, "_key", None) if vault is not None else None
        if isinstance(vault_key, (bytes, bytearray)) and len(vault_key) >= 16:
            fernet_key = _derive_fernet_key(bytes(vault_key))
        elif isinstance(secret, (bytes, bytearray)) and len(secret) >= 16:
            fernet_key = _derive_fernet_key(bytes(secret))
        elif data_dir is not None:
            fernet_key = _load_or_create_key_file(Path(data_dir) / ".plugin_hub.key")
        else:
            raise ValueError("PluginHubVaultAdapter requires vault, secret, or data_dir")
        self._fernet = Fernet(fernet_key)

    def encrypt(self, plain: str) -> str:
        return self._fernet.encrypt(plain.encode("utf-8")).decode("ascii")

    def decrypt(self, cipher: str) -> str:
        return self._fernet.decrypt(cipher.encode("ascii")).decode("utf-8")


def _table_exists(conn: sqlite3.Connection, table_name: str) -> bool:
    row = conn.execute(
        "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?",
        (table_name,),
    ).fetchone()
    return row is not None


class PluginHubDbStorage:
    """Synchronous SQLite storage backend for PluginHubService sharing ``media_hub.db``."""

    def __init__(
        self,
        db_path: Path | None = None,
        *,
        state_key: str = "global",
        db_conn_provider: Callable[[], sqlite3.Connection | None] | None = None,
        legacy_state_file: Path | None = None,
    ) -> None:
        self._db_path = Path(db_path) if db_path is not None else None
        self._state_key = state_key
        self._db_conn_provider = db_conn_provider
        self._legacy_state_file = (
            Path(legacy_state_file)
            if legacy_state_file is not None
            else (self._db_path.parent / "plugin_hub_state.json" if self._db_path is not None else None)
        )
        self._lock = threading.RLock()

    def _acquire_conn(self) -> tuple[sqlite3.Connection, bool]:
        if self._db_conn_provider is not None:
            existing = self._db_conn_provider()
            if existing is not None:
                return existing, False
        if self._db_path is None:
            raise RuntimeError("PluginHubDbStorage has neither db_path nor an active db_conn_provider")
        self._db_path.parent.mkdir(parents=True, exist_ok=True)
        conn = sqlite3.connect(str(self._db_path), timeout=10.0)
        return conn, True

    def _migrate_legacy_state(self, conn: sqlite3.Connection) -> dict[str, Any] | None:
        migrated: dict[str, Any] = {
            "installed": {},
            "enabled": {},
            "soft_uninstalled": [],
            "options": {},
            "secrets": {},
            "repos": [],
            "system_state": {},
            "updated_at": 0,
        }
        has_data = False

        if self._legacy_state_file is not None and self._legacy_state_file.is_file():
            try:
                raw = json.loads(self._legacy_state_file.read_text(encoding="utf-8"))
                if isinstance(raw, dict):
                    for key in migrated:
                        if key in raw and type(raw[key]) is type(migrated[key]):
                            migrated[key] = raw[key]
                    has_data = True
                    _LOGGER.info("Migrated legacy plugin hub state from %s", self._legacy_state_file)
            except (OSError, ValueError) as exc:
                _LOGGER.warning("Could not read legacy plugin hub JSON %s: %s", self._legacy_state_file, exc)

        if _table_exists(conn, "extension_state"):
            rows = conn.execute(
                "SELECT ext_id, enabled, settings_json, updated_at FROM extension_state"
            ).fetchall()
            for row in rows:
                slug = str(row[0] or "").strip().lower()
                if not slug:
                    continue
                has_data = True
                migrated["installed"].setdefault(slug, {"version": "0.0.0"})
                migrated["enabled"].setdefault(slug, bool(row[1]))
                raw_settings = row[2]
                if isinstance(raw_settings, str) and raw_settings.strip():
                    try:
                        parsed = json.loads(raw_settings)
                        if isinstance(parsed, dict) and parsed:
                            migrated["options"].setdefault(slug, parsed)
                    except ValueError as exc:
                        _LOGGER.debug("Skipping invalid extension_state settings_json for %s: %s", slug, exc)

        if _table_exists(conn, "extension_repos"):
            rows = conn.execute("SELECT url FROM extension_repos").fetchall()
            for row in rows:
                url = str(row[0] or "").strip()
                if url and url not in migrated["repos"]:
                    migrated["repos"].append(url)
                    has_data = True

        if not has_data:
            return None
        migrated["updated_at"] = int(migrated.get("updated_at") or int(time.time() * 1000))
        return migrated

    def load_state(self) -> dict[str, Any] | None:
        with self._lock:
            conn, should_close = self._acquire_conn()
            try:
                with conn:
                    conn.execute(_DDL_PLUGIN_HUB_STATE)
                    row = conn.execute(
                        "SELECT payload_json FROM plugin_hub_state WHERE state_key = ?",
                        (self._state_key,),
                    ).fetchone()
                    if row is not None and isinstance(row[0], str):
                        loaded = json.loads(row[0])
                        return loaded if isinstance(loaded, dict) else None
                    migrated = self._migrate_legacy_state(conn)
                    if migrated is not None:
                        self._write_row(conn, migrated)
                    return migrated
            except (sqlite3.Error, ValueError) as exc:
                _LOGGER.warning("Failed to load plugin_hub_state from SQLite: %s", exc)
                return None
            finally:
                if should_close:
                    conn.close()

    def _write_row(self, conn: sqlite3.Connection, state: dict[str, Any]) -> None:
        payload_json = json.dumps(state, separators=(",", ":"), sort_keys=True)
        now = float(state.get("updated_at") or int(time.time() * 1000))
        conn.execute(
            """
            INSERT INTO plugin_hub_state (state_key, payload_json, updated_at)
            VALUES (?, ?, ?)
            ON CONFLICT(state_key) DO UPDATE SET
                payload_json = excluded.payload_json,
                updated_at = excluded.updated_at
            """,
            (self._state_key, payload_json, now),
        )

    def save_state(self, state: dict[str, Any]) -> None:
        with self._lock:
            conn, should_close = self._acquire_conn()
            try:
                with conn:
                    conn.execute(_DDL_PLUGIN_HUB_STATE)
                    self._write_row(conn, state)
            finally:
                if should_close:
                    conn.close()


__all__ = ["PluginHubDbStorage", "PluginHubVaultAdapter"]
