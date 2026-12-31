# SPDX-License-Identifier: GPL-3.0-only
"""Shared pytest configuration for Cevlon server tests.

Ensures DATA_DIR and HUB_DATA_DIR always point to a writable temporary directory
so tests never hit PermissionError on read-only /data in non-root CI runners.
"""

from __future__ import annotations

import os
import tempfile
from pathlib import Path

import pytest

# Establish a writable fallback before test modules import server.hermes_hub.config.
_SESSION_DATA_DIR = tempfile.mkdtemp(prefix="cevlon-test-data-")
os.environ.setdefault("DATA_DIR", _SESSION_DATA_DIR)
os.environ.setdefault("HUB_DATA_DIR", _SESSION_DATA_DIR)


@pytest.fixture(autouse=True)
def _isolate_data_dir(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    """Isolate mutable server persistence to a per-test temporary directory."""
    data_dir = str(tmp_path / "data")
    monkeypatch.setenv("DATA_DIR", data_dir)
    monkeypatch.setenv("HUB_DATA_DIR", data_dir)
    monkeypatch.delenv("SCRUM_DB_PATH", raising=False)
