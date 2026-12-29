# SPDX-License-Identifier: GPL-3.0-only
"""Loader, live opt-in toggle resolver, and unified vault/options helpers for SwitchCraft."""

from __future__ import annotations

import os
from pathlib import Path
from typing import Any

from server.common.atomic_json import atomic_write_json
from server.common.atomic_json import read_json_list as _read_json_list
from server.common.core_loader import load_optional_core, read_bool, read_plugin_sync_entry

_FALLBACK_PACKAGING_REL = "packages/faserf-packaging-core/src"
_DEFAULT_MAX_UPLOAD_MB = 250
_read_bool = read_bool
_read_plugin_sync_entry = read_plugin_sync_entry

_SECRET_ALIASES: dict[str, tuple[str, ...]] = {
    "intune_tenant_id": ("intune_tenant_id", "tenant_id"),
    "tenant_id": ("intune_tenant_id", "tenant_id"),
    "intune_client_id": ("intune_client_id", "client_id"),
    "client_id": ("intune_client_id", "client_id"),
    "intune_client_secret": ("intune_client_secret", "client_secret"),
    "client_secret": ("intune_client_secret", "client_secret"),
    "virustotal_api_key": ("virustotal_api_key",),
    "github_gist_token": ("github_gist_token",),
    "token": ("token", "access_token"),
    "access_token": ("access_token", "token"),
}
_ENV_MAP: dict[str, str] = {
    "intune_tenant_id": "INTUNE_TENANT_ID",
    "tenant_id": "INTUNE_TENANT_ID",
    "intune_client_id": "INTUNE_CLIENT_ID",
    "client_id": "INTUNE_CLIENT_ID",
    "intune_client_secret": "INTUNE_CLIENT_SECRET",
    "client_secret": "INTUNE_CLIENT_SECRET",
    "virustotal_api_key": "VIRUSTOTAL_API_KEY",
    "github_gist_token": "GITHUB_GIST_TOKEN",
    "token": "GRAPH_ACCESS_TOKEN",
    "access_token": "GRAPH_ACCESS_TOKEN",
}


def load_packaging_core() -> bool:
    """Ensure ``faserf_packaging`` is importable, falling back to sibling repo-template."""
    return load_optional_core("faserf_packaging", _FALLBACK_PACKAGING_REL)


def is_switchcraft_enabled(state: Any = None) -> bool:
    """Return True when SwitchCraft is enabled via live ledger/options/prefs or env default."""
    if _read_bool(os.getenv("SWITCHCRAFT_FORCE_DISABLED"), False):
        return False
    prefs = getattr(state, "ui_prefs", None) or {}
    if "switchcraft_enabled" in prefs:
        return _read_bool(prefs.get("switchcraft_enabled"), False)
    opts = getattr(state, "options", None) or {}
    if "switchcraft_enabled" in opts:
        return _read_bool(opts.get("switchcraft_enabled"), False)
    sync_entry = _read_plugin_sync_entry(state, "switchcraft")
    if "enabled" in sync_entry:
        return _read_bool(sync_entry.get("enabled"), False)
    env_val = os.getenv("SWITCHCRAFT_ENABLED")
    if env_val is not None and env_val.strip() != "":
        return _read_bool(env_val, False)
    return False


def get_switchcraft_option(key: str, state: Any = None, default: Any = None) -> Any:
    """Resolve a SwitchCraft option across state.options, plugin_sync, and env vars."""
    opts = getattr(state, "options", None) or {}
    for alias in _SECRET_ALIASES.get(key, (key,)):
        val = opts.get(alias)
        if val is not None and val != "":
            return val
    sync_entry = _read_plugin_sync_entry(state, "switchcraft")
    sync_opts = sync_entry.get("options") if isinstance(sync_entry.get("options"), dict) else {}
    for alias in _SECRET_ALIASES.get(key, (key,)):
        val = sync_opts.get(alias)
        if val is not None and val != "":
            return val
    env_name = _ENV_MAP.get(key, key.upper())
    env_val = os.getenv(env_name)
    if env_val is not None and env_val.strip() != "":
        return env_val.strip()
    return default


def get_switchcraft_secret(key: str, state: Any = None) -> str:
    """Resolve a SwitchCraft secret across state.vault, state.options, plugin_sync, and env."""
    vault = getattr(state, "vault", None)
    aliases = _SECRET_ALIASES.get(key, (key,))
    if vault is not None and hasattr(vault, "get"):
        for alias in aliases:
            try:
                val = vault.get(alias)
            except Exception:  # noqa: BLE001
                val = None
            if val:
                return str(val).strip()
    raw = get_switchcraft_option(key, state, default="")
    return str(raw or "").strip()


def get_max_upload_bytes(state: Any = None) -> int:
    """Return configured max upload size in bytes for installer uploads."""
    opts = getattr(state, "options", None) or {}
    raw = os.getenv("SWITCHCRAFT_MAX_UPLOAD_MB") or opts.get("switchcraft_max_upload_mb")
    try:
        mb = int(raw) if raw is not None and str(raw).strip() else _DEFAULT_MAX_UPLOAD_MB
    except ValueError:
        mb = _DEFAULT_MAX_UPLOAD_MB
    return max(1, mb) * 1024 * 1024


def get_switchcraft_data_dir(state: Any = None) -> Path:
    """Return persistent directory ``<DATA_DIR>/switchcraft`` for JSON CRUD stores."""
    raw = getattr(state, "data_dir", None) or os.getenv("DATA_DIR") or "/data"
    return Path(raw) / "switchcraft"


def read_json_list(path: Path) -> list[dict[str, Any]]:
    """Read a UTF-8 JSON list file, returning an empty list if missing or invalid."""
    return _read_json_list(path)


def write_json_atomic(path: Path, payload: Any) -> None:
    """Atomically write UTF-8 JSON data to ``path`` using temp-file replace."""
    atomic_write_json(path, payload, prefix=".sc-")
