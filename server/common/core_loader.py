# SPDX-License-Identifier: GPL-3.0-only
"""Shared optional repo-template core module loader and plugin_sync reader."""

from __future__ import annotations

import importlib
import json
import os
import sys
from pathlib import Path
from typing import Any

_REPO_ROOT = Path(__file__).resolve().parents[2]


def read_bool(raw: Any, default: bool = False) -> bool:
    """Parse booleans leniently from bool, None, or env-style strings."""
    if isinstance(raw, bool):
        return raw
    if raw is None:
        return default
    return str(raw).strip().lower() in {"1", "true", "yes", "on"}


def load_optional_core(module_name: str, fallback_rel_dir: str) -> bool:
    """Ensure ``module_name`` is importable, falling back to sibling repo-template src dir."""
    try:
        importlib.import_module(module_name)
        return True
    except ImportError:
        fallback_src = _REPO_ROOT.parent / "repo-template" / fallback_rel_dir
        if fallback_src.is_dir():
            src_str = str(fallback_src)
            if src_str not in sys.path:
                sys.path.insert(0, src_str)
            try:
                importlib.import_module(module_name)
                return True
            except ImportError:
                return False
        return False


def read_plugin_sync_entry(state: Any = None, slug: str = "") -> dict[str, Any]:
    """Return the latest plugin_sync ledger entry for ``slug`` from ``<DATA_DIR>/plugin_sync``."""
    if not slug:
        return {}
    raw_dir = getattr(state, "data_dir", None) or os.getenv("DATA_DIR") or "/data"
    sync_dir = Path(raw_dir) / "plugin_sync"
    if not sync_dir.is_dir():
        return {}
    latest_ts = -1.0
    best: dict[str, Any] = {}
    for file_path in sorted(sync_dir.glob("*.json")):
        try:
            data = json.loads(file_path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            continue
        if not isinstance(data, dict):
            continue
        plugins = data.get("plugins") or data.get("entries") or {}
        if isinstance(plugins, dict) and isinstance(plugins.get(slug), dict):
            entry = plugins[slug]
            ts = float(entry.get("updated_at_ms") or entry.get("updatedAtMs") or 0)
            if ts >= latest_ts:
                latest_ts = ts
                best = entry
    return best


__all__ = ["load_optional_core", "read_bool", "read_plugin_sync_entry"]
