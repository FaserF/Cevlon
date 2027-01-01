# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for CinemaTrackersVault v3 HMAC authentication and legacy v1/v2 migration."""

from __future__ import annotations

import base64
import hashlib
import json
import os
import secrets
import stat
from pathlib import Path

import pytest
from server.media_hub.routes_cinema_vault import CinemaTrackersVault
from server.media_hub.vault import _xor_stream


def test_v3_roundtrip_and_mode(tmp_path: Path) -> None:
    vault_file = tmp_path / "cinema_trackers_vault.enc"
    vault = CinemaTrackersVault(vault_file, b"test-secret-key")
    saved = vault.upsert("trakt", {"client_id": "cid-123", "client_secret": "sec-456"}, enabled=True)
    assert saved["configured"] is True
    if os.name == "posix":
        assert stat.S_IMODE(vault_file.stat().st_mode) == 0o600
    raw_bytes = vault_file.read_bytes()
    assert raw_bytes.startswith(b"v3:")
    packed = base64.b64decode(raw_bytes[3:], validate=True)
    assert len(packed) >= 48
    reloaded = CinemaTrackersVault(vault_file, b"test-secret-key")
    assert reloaded.get_raw("trakt") == {"client_id": "cid-123", "client_secret": "sec-456"}


def test_v3_tampered_ciphertext_rejected_and_refuses_overwrite(tmp_path: Path) -> None:
    vault_file = tmp_path / "cinema_trackers_vault.enc"
    vault = CinemaTrackersVault(vault_file, b"test-secret-key")
    vault.upsert("trakt", {"client_id": "cid-123"})
    packed = bytearray(base64.b64decode(vault_file.read_bytes()[3:], validate=True))
    packed[-1] ^= 0xFF
    corrupted = b"v3:" + base64.b64encode(bytes(packed))
    vault_file.write_bytes(corrupted)
    assert vault.get_raw("trakt") == {}
    assert all(not entry["configured"] for entry in vault.list_masked())
    with pytest.raises(ValueError, match="integrity check failed"):
        vault.upsert("seerr", {"api_key": "new-key"})
    assert vault_file.read_bytes() == corrupted


def test_v3_tampered_tag_and_truncation_rejected(tmp_path: Path) -> None:
    vault_file = tmp_path / "cinema_trackers_vault.enc"
    vault = CinemaTrackersVault(vault_file, b"test-secret-key")
    vault.upsert("seerr", {"api_key": "abc-xyz"})
    packed = bytearray(base64.b64decode(vault_file.read_bytes()[3:], validate=True))
    packed[20] ^= 0x01
    vault_file.write_bytes(b"v3:" + base64.b64encode(bytes(packed)))
    assert vault.get_raw("seerr") == {}

    vault_file.write_bytes(b"v3:" + base64.b64encode(b"x" * 31))
    assert vault.get_raw("seerr") == {}


def test_legacy_v2_and_v1_upgrade_to_v3(tmp_path: Path) -> None:
    secret = b"legacy-secret"
    key = hashlib.sha256(secret + b":cinema-trackers-vault-v1").digest()

    v2_file = tmp_path / "v2.enc"
    nonce = secrets.token_bytes(16)
    per_key = hashlib.sha256(key + nonce).digest()
    payload_v2 = {"trakt": {"provider": "trakt", "enabled": True, "fields": {"client_id": "v2-id"}, "updated_at": 1}}
    raw_v2 = json.dumps(payload_v2, separators=(",", ":"), sort_keys=True).encode("utf-8")
    v2_file.write_bytes(b"v2:" + base64.b64encode(nonce + _xor_stream(raw_v2, per_key)))

    v2_vault = CinemaTrackersVault(v2_file, secret)
    assert v2_vault.get_raw("trakt") == {"client_id": "v2-id"}
    v2_vault.upsert("seerr", {"api_key": "new-k"})
    assert v2_file.read_bytes().startswith(b"v3:")
    assert v2_vault.get_raw("trakt") == {"client_id": "v2-id"}
    assert v2_vault.get_raw("seerr") == {"api_key": "new-k"}

    v1_file = tmp_path / "v1.enc"
    payload_v1 = {"simkl": {"provider": "simkl", "enabled": True, "fields": {"api_key": "k-1"}, "updated_at": 1}}
    raw_v1 = json.dumps(payload_v1, separators=(",", ":"), sort_keys=True).encode("utf-8")
    v1_file.write_bytes(base64.b64encode(_xor_stream(raw_v1, key)))
    v1_vault = CinemaTrackersVault(v1_file, secret)
    assert v1_vault.get_raw("simkl") == {"api_key": "k-1"}
    v1_vault.upsert("trakt", {"client_id": "new-id"})
    assert v1_file.read_bytes().startswith(b"v3:")
    assert v1_vault.get_raw("simkl") == {"api_key": "k-1"}
    assert v1_vault.get_raw("trakt") == {"client_id": "new-id"}
