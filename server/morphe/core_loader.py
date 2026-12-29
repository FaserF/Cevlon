# SPDX-License-Identifier: GPL-3.0-only
"""Loader and configuration helpers for Morphe Hub and ``faserf-morphe-core``."""

from __future__ import annotations

import os
import shutil
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from server.common.atomic_json import atomic_write_json
from server.common.atomic_json import read_json_list as _read_json_list
from server.common.core_loader import load_optional_core, read_bool

_FALLBACK_MORPHE_REL = "packages/faserf-morphe-core/src"
_read_bool = read_bool


def load_morphe_core() -> bool:
    """Ensure ``faserf_morphe`` is importable, falling back to sibling repo-template."""
    return load_optional_core("faserf_morphe", _FALLBACK_MORPHE_REL)


def is_morphe_enabled(state: Any = None) -> bool:
    """Return True when Morphe Hub is enabled via env var or runtime options."""
    env_val = os.getenv("MORPHE_ENABLED")
    if env_val is not None and env_val.strip() != "":
        return _read_bool(env_val, False)
    opts = getattr(state, "options", None) or {}
    prefs = getattr(state, "ui_prefs", None) or {}
    if "morphe_enabled" in prefs:
        return _read_bool(prefs.get("morphe_enabled"), False)
    return _read_bool(opts.get("morphe_enabled"), False)


@dataclass(frozen=True)
class MorpheConfig:
    """Effective runtime configuration for Morphe Hub endpoints."""

    enabled: bool
    storage_mode: str
    release_repo: str
    local_dir: Path
    data_dir: Path
    feed_token: str
    base_url: str
    repo_name: str
    repo_address: str
    java_available: bool
    has_feed_token: bool
    keystore_b64: str = ""
    keystore_path: str = ""
    keystore_password: str = ""
    key_password: str = ""
    key_alias: str = ""
    sign_required: bool = False

    @property
    def has_keystore(self) -> bool:
        return bool((self.keystore_b64 or self.keystore_path) and self.keystore_password and self.key_alias)

    def build_keystore_config(self) -> Any | None:
        """Build a ``faserf_morphe.engine.signer.KeystoreConfig`` if configured."""
        if not self.has_keystore or not load_morphe_core():
            return None
        from faserf_morphe.engine.signer import KeystoreConfig

        ks_path = Path(self.keystore_path) if self.keystore_path else None
        return KeystoreConfig(
            store_password=self.keystore_password,
            key_alias=self.key_alias,
            key_password=self.key_password or self.keystore_password,
            path=ks_path,
            base64_data=self.keystore_b64,
        )

    def to_status_dict(self) -> dict[str, Any]:
        return {
            "enabled": self.enabled,
            "storage_mode": self.storage_mode,
            "release_repo": self.release_repo,
            "java_available": self.java_available,
            "has_feed_token": self.has_feed_token,
            "has_keystore": self.has_keystore,
            "sign_required": self.sign_required,
            "core_available": load_morphe_core(),
        }


def get_morphe_config(state: Any = None) -> MorpheConfig:
    """Resolve current Morphe configuration from env vars and runtime options."""
    opts = getattr(state, "options", None) or {}
    raw_data_dir = getattr(state, "data_dir", None) or os.getenv("DATA_DIR") or "/data"
    data_dir = Path(raw_data_dir) / "morphe"
    storage_mode = str(
        os.getenv("MORPHE_STORAGE_MODE") or opts.get("morphe_storage_mode") or "local"
    ).strip().lower()
    release_repo = str(
        os.getenv("MORPHE_RELEASE_REPO") or opts.get("morphe_release_repo") or ""
    ).strip()
    local_dir_raw = str(
        os.getenv("MORPHE_LOCAL_DIR") or opts.get("morphe_local_dir") or ""
    ).strip()
    local_dir = Path(local_dir_raw) if local_dir_raw else data_dir / "apks"
    feed_token = str(
        os.getenv("MORPHE_FEED_TOKEN") or opts.get("morphe_feed_token") or ""
    ).strip()
    base_url = str(
        os.getenv("MORPHE_BASE_URL") or opts.get("morphe_base_url") or "/api/v1/morphe/download"
    ).strip().rstrip("/")
    repo_name = str(
        os.getenv("MORPHE_REPO_NAME") or opts.get("morphe_repo_name") or "AutoMorph Catalog"
    ).strip()
    repo_address = str(
        os.getenv("MORPHE_REPO_ADDRESS") or opts.get("morphe_repo_address") or base_url
    ).strip()
    keystore_b64 = str(os.getenv("MORPHE_KEYSTORE_B64") or opts.get("morphe_keystore_b64") or "").strip()
    keystore_path = str(os.getenv("MORPHE_KEYSTORE_PATH") or opts.get("morphe_keystore_path") or "").strip()
    keystore_password = str(
        os.getenv("MORPHE_KEYSTORE_PASSWORD") or opts.get("morphe_keystore_password") or ""
    ).strip()
    key_password = str(os.getenv("MORPHE_KEY_PASSWORD") or opts.get("morphe_key_password") or "").strip()
    key_alias = str(os.getenv("MORPHE_KEY_ALIAS") or opts.get("morphe_key_alias") or "").strip()
    sign_required = _read_bool(os.getenv("MORPHE_SIGN_REQUIRED", opts.get("morphe_sign_required")), False)
    return MorpheConfig(
        enabled=is_morphe_enabled(state),
        storage_mode=storage_mode,
        release_repo=release_repo,
        local_dir=local_dir,
        data_dir=data_dir,
        feed_token=feed_token,
        base_url=base_url,
        repo_name=repo_name,
        repo_address=repo_address,
        java_available=shutil.which("java") is not None,
        has_feed_token=bool(feed_token),
        keystore_b64=keystore_b64,
        keystore_path=keystore_path,
        keystore_password=keystore_password,
        key_password=key_password,
        key_alias=key_alias,
        sign_required=sign_required,
    )


def read_json_list(path: Path) -> list[dict[str, Any]]:
    """Read a UTF-8 JSON list file, returning an empty list if missing or invalid."""
    return _read_json_list(path)


def write_json_atomic(path: Path, payload: Any) -> None:
    """Atomically write UTF-8 JSON data to ``path``."""
    atomic_write_json(path, payload, prefix=".morphe-")
