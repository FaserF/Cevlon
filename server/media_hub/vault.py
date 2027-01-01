"""Encrypted provider token/cookie vault and backup sanitizer (WS2)."""

from __future__ import annotations

import base64
import hashlib
import hmac
import json
import logging
import os
import secrets
import tempfile
import threading
import time
from pathlib import Path
from typing import Any


def atomic_write_secret_bytes(path: Path, data: bytes) -> None:
    """Atomically write sensitive bytes with ``0o600`` mode and fsync before replace."""
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(prefix=f".{path.name}.", suffix=".tmp", dir=str(path.parent))
    tmp_path = Path(tmp_name)
    try:
        if hasattr(os, "fchmod"):
            os.fchmod(fd, 0o600)
        else:
            os.chmod(tmp_path, 0o600)
        with os.fdopen(fd, "wb") as handle:
            fd = -1
            handle.write(data)
            handle.flush()
            os.fsync(handle.fileno())
        os.replace(tmp_path, path)
    except BaseException:
        try:
            if fd >= 0:
                os.close(fd)
        finally:
            tmp_path.unlink(missing_ok=True)
        raise

SUPPORTED_PROVIDERS = frozenset(
    {
        "spotify",
        "youtube",
        "youtube_oauth",
        "youtube_music",
        "lastfm",
        "listenbrainz",
        "maloja",
        "monochrome_flac",
        "qbdlx_flac",
        "jellyfin",
        "subsonic",
        "omniroute",
    }
)

_LOGGER = logging.getLogger("media_hub.vault")
_SENSITIVE_COOKIE_KEYS = ("sapisid", "__secure-", "sp_dc", "sp_key", "cookie", "token", "secret", "api_key")


def _xor_stream(data: bytes, key: bytes) -> bytes:
    """Deterministic keystream transform using SHA-256 counter blocks."""
    out = bytearray(len(data))
    block = b""
    idx = 0
    for i, b in enumerate(data):
        if idx >= len(block):
            counter = (i // 32).to_bytes(8, "big")
            block = hashlib.sha256(key + counter).digest()
            idx = 0
        out[i] = b ^ block[idx]
        idx += 1
    return bytes(out)


def sanitize_backup_payload(payload: dict[str, Any], *, now: float | None = None) -> tuple[dict[str, Any], list[str]]:
    """Strip expired tokens and stale cookies from imported backup JSON.

    Returns (sanitized_payload, removed_keys).
    """
    ts = time.time() if now is None else now
    removed: list[str] = []
    clean = dict(payload)

    vault_entries = clean.get("vault")
    if isinstance(vault_entries, dict):
        next_vault: dict[str, Any] = {}
        for prov, entry in vault_entries.items():
            if not isinstance(entry, dict):
                removed.append(f"vault.{prov}")
                continue
            exp = entry.get("expires_at")
            if isinstance(exp, (int, float)) and exp > 0 and exp <= ts:
                removed.append(f"vault.{prov} (expired)")
                continue
            next_entry = dict(entry)
            raw_val = str(next_entry.get("value") or "")
            if any(k in raw_val.lower() for k in _SENSITIVE_COOKIE_KEYS) and next_entry.get("stale") is True:
                removed.append(f"vault.{prov}.value (stale cookie)")
                next_entry.pop("value", None)
            next_vault[prov] = next_entry
        clean["vault"] = next_vault

    cookies = clean.get("cookies")
    if isinstance(cookies, list):
        kept_cookies: list[Any] = []
        for c in cookies:
            if isinstance(c, dict):
                exp = c.get("expires") or c.get("expirationDate")
                if isinstance(exp, (int, float)) and exp > 0 and exp <= ts:
                    removed.append(f"cookie:{c.get('name', 'unknown')}")
                    continue
            kept_cookies.append(c)
        clean["cookies"] = kept_cookies

    return clean, removed


def mask_secret(value: str) -> str:
    """Return a non-sensitive masked preview of a secret value."""
    if not value:
        return ""
    if len(value) <= 6:
        return "*" * len(value)
    return f"{value[:2]}{'*' * min(12, len(value) - 4)}{value[-2:]}"


class ProviderVault:
    """File-backed encrypted vault for external media/scrobbler provider tokens."""

    def __init__(self, vault_file: Path, secret: bytes) -> None:
        self.vault_file = vault_file
        self._key = hashlib.sha256(secret + b":media-hub-vault-v1").digest()
        self._mac_key = hashlib.sha256(secret + b":media-hub-vault-mac-v2").digest()
        self._lock = threading.RLock()

    def _load(self) -> dict[str, dict[str, Any]]:
        if not self.vault_file.is_file():
            return {}
        try:
            raw_bytes = self.vault_file.read_bytes()
            if raw_bytes.startswith(b"v2:"):
                packed = base64.b64decode(raw_bytes[3:], validate=True)
                if len(packed) < 48:
                    _LOGGER.warning("ProviderVault v2 payload truncated for %s", self.vault_file.name)
                    return {}
                nonce, tag, ct = packed[:16], packed[16:48], packed[48:]
                expected = hmac.new(self._mac_key, nonce + ct, hashlib.sha256).digest()
                if not hmac.compare_digest(tag, expected):
                    _LOGGER.warning("ProviderVault v2 MAC mismatch for %s", self.vault_file.name)
                    return {}
                per_key = hashlib.sha256(self._key + nonce).digest()
                raw = _xor_stream(ct, per_key).decode("utf-8")
            else:
                enc = base64.b64decode(raw_bytes, validate=True)
                raw = _xor_stream(enc, self._key).decode("utf-8")
            data = json.loads(raw)
            return data if isinstance(data, dict) else {}
        except (OSError, ValueError):
            return {}

    def _save(self, data: dict[str, dict[str, Any]]) -> None:
        raw = json.dumps(data, separators=(",", ":"), sort_keys=True).encode("utf-8")
        nonce = secrets.token_bytes(16)
        per_key = hashlib.sha256(self._key + nonce).digest()
        ct = _xor_stream(raw, per_key)
        tag = hmac.new(self._mac_key, nonce + ct, hashlib.sha256).digest()
        enc = b"v2:" + base64.b64encode(nonce + tag + ct)
        atomic_write_secret_bytes(self.vault_file, enc)

    def set_secret(
        self, provider: str, value: str, *, expires_at: float | None = None, note: str = ""
    ) -> dict[str, Any]:
        prov = provider.strip().lower()
        if prov not in SUPPORTED_PROVIDERS:
            raise ValueError(f"Unsupported vault provider: {prov}")
        with self._lock:
            data = self._load()
            entry: dict[str, Any] = {
                "provider": prov,
                "value": value,
                "updated_at": int(time.time()),
                "note": note[:120],
            }
            if expires_at is not None:
                entry["expires_at"] = float(expires_at)
            data[prov] = entry
            self._save(data)
        return {"provider": prov, "configured": bool(value), "preview": mask_secret(value)}

    def get_secret(self, provider: str) -> str:
        """Return the raw stored secret for internal server-side outbound calls only."""
        prov = provider.strip().lower()
        with self._lock:
            entry = self._load().get(prov)
        if not isinstance(entry, dict):
            return ""
        return str(entry.get("value") or "")

    def delete_secret(self, provider: str) -> bool:
        prov = provider.strip().lower()
        with self._lock:
            data = self._load()
            if prov not in data:
                return False
            data.pop(prov, None)
            self._save(data)
            return True

    def list_masked(self) -> list[dict[str, Any]]:
        with self._lock:
            data = self._load()
        items: list[dict[str, Any]] = []
        for prov in sorted(SUPPORTED_PROVIDERS):
            entry = data.get(prov) or {}
            val = str(entry.get("value") or "")
            items.append(
                {
                    "provider": prov,
                    "configured": bool(val),
                    "preview": mask_secret(val),
                    "updated_at": entry.get("updated_at"),
                    "expires_at": entry.get("expires_at"),
                    "note": entry.get("note", ""),
                }
            )
        return items

    def export_encrypted(self) -> dict[str, Any]:
        with self._lock:
            return {"version": 1, "exported_at": int(time.time()), "vault": self._load()}

    def import_sanitized(self, payload: dict[str, Any]) -> dict[str, Any]:
        clean, removed = sanitize_backup_payload(payload)
        imported = clean.get("vault")
        count = 0
        if isinstance(imported, dict):
            with self._lock:
                current = self._load()
                for prov, entry in imported.items():
                    if prov in SUPPORTED_PROVIDERS and isinstance(entry, dict) and entry.get("value"):
                        current[prov] = entry
                        count += 1
                self._save(current)
        return {"imported": count, "sanitized_removed": removed}
