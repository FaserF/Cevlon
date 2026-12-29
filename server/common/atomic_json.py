# SPDX-License-Identifier: GPL-3.0-only
"""Atomic UTF-8 text and JSON file persistence helpers."""

from __future__ import annotations

import json
import os
import tempfile
from pathlib import Path
from typing import Any


def atomic_write_text(path: str | Path, text: str, *, prefix: str = ".cevlon-") -> None:
    """Atomically write UTF-8 text to ``path`` via temp-file replace in the same directory."""
    target = Path(path)
    target.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(dir=target.parent, prefix=prefix, suffix=".tmp")
    tmp_path = Path(tmp_name)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            handle.write(text)
        os.replace(tmp_path, target)
    except Exception:
        tmp_path.unlink(missing_ok=True)
        raise


def atomic_write_json(
    path: str | Path,
    payload: Any,
    *,
    indent: int | None = 2,
    ensure_ascii: bool = False,
    trailing_newline: bool = True,
    prefix: str = ".cevlon-",
) -> None:
    """Atomically serialize and write UTF-8 JSON to ``path``."""
    encoded = json.dumps(payload, indent=indent, ensure_ascii=ensure_ascii)
    if trailing_newline:
        encoded += "\n"
    atomic_write_text(path, encoded, prefix=prefix)


def read_json_safe(path: str | Path, default: Any = None) -> Any:
    """Read UTF-8 JSON from ``path``, returning ``default`` if missing or invalid."""
    target = Path(path)
    if not target.is_file():
        return default
    try:
        return json.loads(target.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return default


def read_json_list(path: str | Path) -> list[dict[str, Any]]:
    """Read a UTF-8 JSON list of dicts, returning ``[]`` if missing or invalid."""
    raw = read_json_safe(path, default=[])
    if not isinstance(raw, list):
        return []
    return [item for item in raw if isinstance(item, dict)]


__all__ = ["atomic_write_json", "atomic_write_text", "read_json_list", "read_json_safe"]
