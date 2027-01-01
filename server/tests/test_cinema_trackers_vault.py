# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for CinemaTrackersVault v2 HMAC authentication and legacy v1 read compatibility."""

from __future__ import annotations

import base64
import hashlib
import json
from pathlib import Path

from server.media_hub.routes_cinema_vault import CinemaTrackersVault
from server.media_hub.vault import _xor_stream


def test_v2_roundtrip_and_mode(tmp_path: Path) -> None:
    vault_file = tmp_path / "cinema_trackers_vault.enc"
    vault = CinemaTrackersVault(vault_file, b"test-secret-key")
    saved = vault.upsert("trakt", {"client_id": "cid-123", "client_secret": "sec-456"}, enabled=True)
    assert saved["configured"] is True
    raw_bytes = vault_file.read_bytes()
    assert raw_bytes.startswith(b"v2:")
    packed = base64.b64decode(raw_bytes[3:], validate=True)
    assert len(packed) >= 48
    reloaded = CinemaTrackersVault(vault_file, b"test-secret-key")
    assert reloaded.get_raw("trakt") == {"client_id": "cid-123", "client_secret": "sec-456"}


def test_v2_tampered_ciphertext_rejected(tmp_path: Path) -> None:
    vault_file = tmp_path / "cinema_trackers_vault.enc"
    vault = CinemaTrackersVault(vault_file, b"test-secret-key")
    vault.upsert("trakt", {"client_id": "cid-123"})
    packed = bytearray(base64.b64decode(vault_file.read_bytes()[3:], validate=True))
    packed[-1] ^= 0xFF
    vault_file.write_bytes(b"v2:" + base64.b64encode(bytes(packed)))
    assert vault.get_raw("trakt") == {}
    assert all(not entry["configured"] for entry in vault.list_masked())


def test_v2_tampered_tag_rejected(tmp_path: Path) -> None:
    vault_file = tmp_path / "cinema_trackers_vault.enc"
    vault = CinemaTrackersVault(vault_file, b"test-secret-key")
    vault.upsert("seerr", {"api_key": "abc-xyz"})
    packed = bytearray(base64.b64decode(vault_file.read_bytes()[3:], validate=True))
    packed[20] ^= 0x01
    vault_file.write_bytes(b"v2:" + base64.b64encode(bytes(packed)))
    assert vault.get_raw("seerr") == {}


def test_v2_truncated_payload_rejected(tmp_path: Path) -> None:
    vault_file = tmp_path / "cinema_trackers_vault.enc"
    vault = CinemaTrackersVault(vault_file, b"test-secret-key")
    vault_file.write_bytes(b"v2:" + base64.b64encode(b"x" * 31))
    assert vault.get_raw("trakt") == {}


def test_v1_legacy_read_compat(tmp_path: Path) -> None:
    vault_file = tmp_path / "cinema_trackers_vault.enc"
    secret = b"legacy-secret"
    key = hashlib.sha256(secret + b":cinema-trackers-vault-v1").digest()
    payload = {"simkl": {"provider": "simkl", "enabled": True, "fields": {"api_key": "k-1"}, "updated_at": 1}}
    raw = json.dumps(payload, separators=(",", ":"), sort_keys=True).encode("utf-8")
    vault_file.write_bytes(base64.b64encode(_xor_stream(raw, key)))

    vault = CinemaTrackersVault(vault_file, secret)
    assert vault.get_raw("simkl") == {"api_key": "k-1"}
    vault.upsert("trakt", {"client_id": "new-id"})
    assert vault_file.read_bytes().startswith(b"v2:")
    assert vault.get_raw("simkl") == {"api_key": "k-1"}
    assert vault.get_raw("trakt") == {"client_id": "new-id"}
