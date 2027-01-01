# SPDX-License-Identifier: GPL-3.0-only
"""Encrypted tracker & OpenSubtitles credential vault endpoints (/api/v1/cinema/trackers-vault)."""

from __future__ import annotations

import base64
import hashlib
import hmac
import json
import logging
import secrets
import threading
import time
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends, HTTPException, Request

from .auth import AuthPrincipal
from .vault import _xor_stream, atomic_write_secret_bytes, mask_secret

_LOGGER = logging.getLogger("media_hub.cinema_vault")

TRACKER_PROVIDERS = frozenset({
    "trakt",
    "anilist",
    "myanimelist",
    "simkl",
    "mdblist",
    "seerr",
    "opensubtitles",
})


class CinemaTrackersVault:
    """File-backed encrypted store for Cinema external tracker & OpenSubtitles API credentials."""

    def __init__(self, vault_file: Path, secret: bytes) -> None:
        self.vault_file = vault_file
        self._key = hashlib.sha256(secret + b":cinema-trackers-vault-v1").digest()
        self._mac_key = hashlib.sha256(secret + b":cinema-trackers-vault-mac-v2").digest()
        self._lock = threading.RLock()

    def _load(self, *, strict: bool = False) -> dict[str, dict[str, Any]]:
        if not self.vault_file.is_file():
            return {}
        try:
            raw_bytes = self.vault_file.read_bytes()
            if raw_bytes.startswith(b"v3:"):
                packed = base64.b64decode(raw_bytes[3:], validate=True)
                if len(packed) < 48:
                    _LOGGER.warning("CinemaTrackersVault v3 payload truncated for %s", self.vault_file.name)
                    if strict:
                        raise ValueError("Cinema vault payload truncated; refusing to overwrite")
                    return {}
                nonce, tag, ct = packed[:16], packed[16:48], packed[48:]
                expected = hmac.new(self._mac_key, nonce + ct, hashlib.sha256).digest()
                if not hmac.compare_digest(tag, expected):
                    _LOGGER.warning("CinemaTrackersVault v3 MAC mismatch for %s", self.vault_file.name)
                    if strict:
                        raise ValueError("Cinema vault integrity check failed; refusing to overwrite")
                    return {}
                per_key = hashlib.sha256(self._key + nonce).digest()
                raw = _xor_stream(ct, per_key).decode("utf-8")
            elif raw_bytes.startswith(b"v2:"):
                packed = base64.b64decode(raw_bytes[3:], validate=True)
                if len(packed) < 16:
                    if strict:
                        raise ValueError("Cinema vault legacy v2 payload truncated; refusing to overwrite")
                    return {}
                nonce, ct = packed[:16], packed[16:]
                per_key = hashlib.sha256(self._key + nonce).digest()
                raw = _xor_stream(ct, per_key).decode("utf-8")
            else:
                enc = base64.b64decode(raw_bytes, validate=True)
                raw = _xor_stream(enc, self._key).decode("utf-8")
            data = json.loads(raw)
            if not isinstance(data, dict):
                if strict:
                    raise ValueError("Cinema vault payload is not an object; refusing to overwrite")
                return {}
            return data
        except (OSError, ValueError):
            if strict:
                raise
            return {}

    def _save(self, data: dict[str, dict[str, Any]]) -> None:
        raw = json.dumps(data, separators=(",", ":"), sort_keys=True).encode("utf-8")
        nonce = secrets.token_bytes(16)
        per_key = hashlib.sha256(self._key + nonce).digest()
        ct = _xor_stream(raw, per_key)
        tag = hmac.new(self._mac_key, nonce + ct, hashlib.sha256).digest()
        enc = b"v3:" + base64.b64encode(nonce + tag + ct)
        atomic_write_secret_bytes(self.vault_file, enc)

    def upsert(self, provider: str, fields: dict[str, str], *, enabled: bool = True) -> dict[str, Any]:
        prov = provider.strip().lower()
        if prov not in TRACKER_PROVIDERS:
            raise ValueError(f"Unsupported tracker provider: {prov}")
        clean_fields = {k.strip(): str(v).strip() for k, v in fields.items() if k.strip() and str(v).strip()}
        with self._lock:
            data = self._load(strict=True)
            data[prov] = {
                "provider": prov,
                "enabled": bool(enabled),
                "fields": clean_fields,
                "updated_at": int(time.time()),
            }
            self._save(data)
            return self._masked_entry(prov, data[prov])

    def delete(self, provider: str) -> bool:
        prov = provider.strip().lower()
        with self._lock:
            data = self._load(strict=True)
            if prov not in data:
                return False
            data.pop(prov, None)
            self._save(data)
            return True

    def list_masked(self) -> list[dict[str, Any]]:
        with self._lock:
            data = self._load()
        return [self._masked_entry(prov, data.get(prov) or {}) for prov in sorted(TRACKER_PROVIDERS)]

    def get_raw(self, provider: str) -> dict[str, str]:
        prov = provider.strip().lower()
        with self._lock:
            entry = self._load().get(prov) or {}
        fields = entry.get("fields")
        return dict(fields) if isinstance(fields, dict) else {}

    @staticmethod
    def _masked_entry(provider: str, entry: dict[str, Any]) -> dict[str, Any]:
        fields = entry.get("fields") if isinstance(entry.get("fields"), dict) else {}
        return {
            "provider": provider,
            "configured": bool(fields),
            "enabled": bool(entry.get("enabled", False)) if fields else False,
            "fields_masked": {k: mask_secret(str(v)) for k, v in fields.items()},
            "updated_at": entry.get("updated_at"),
        }


def _get_vault(state: Any) -> CinemaTrackersVault:
    existing = getattr(state, "_cinema_trackers_vault", None)
    if not isinstance(existing, CinemaTrackersVault):
        data_dir = Path(state.vault.vault_file.parent)
        existing = CinemaTrackersVault(data_dir / "cinema_trackers_vault.enc", state.auth._secret)
        state._cinema_trackers_vault = existing
    return existing


def build_cinema_vault_router(state: Any, get_user: Any) -> APIRouter:
    router = APIRouter(prefix="/api/v1/cinema/trackers-vault", tags=["cinema-vault"])

    def _require_admin(user: AuthPrincipal) -> None:
        if not getattr(user, "is_admin", False):
            raise HTTPException(status_code=403, detail="Admin privileges required")

    @router.get("")
    async def list_tracker_credentials(user: AuthPrincipal = Depends(get_user)) -> dict[str, Any]:
        _require_admin(user)
        return {"providers": _get_vault(state).list_masked()}

    @router.put("/{provider}")
    async def upsert_tracker_credentials(
        provider: str,
        request: Request,
        user: AuthPrincipal = Depends(get_user),
    ) -> dict[str, Any]:
        _require_admin(user)
        body = await request.json()
        if not isinstance(body, dict):
            raise HTTPException(status_code=400, detail="JSON object required")
        raw_fields = body.get("fields") if isinstance(body.get("fields"), dict) else {
            k: v for k, v in body.items() if k not in {"enabled", "provider"}
        }
        enabled = bool(body.get("enabled", True))
        try:
            item = _get_vault(state).upsert(provider, {str(k): str(v) for k, v in raw_fields.items()}, enabled=enabled)
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        return {"ok": True, "entry": item}

    @router.delete("/{provider}")
    async def delete_tracker_credentials(
        provider: str,
        user: AuthPrincipal = Depends(get_user),
    ) -> dict[str, Any]:
        _require_admin(user)
        try:
            removed = _get_vault(state).delete(provider)
        except ValueError as exc:
            raise HTTPException(status_code=409, detail=str(exc)) from exc
        return {"ok": True, "removed": removed}

    return router
