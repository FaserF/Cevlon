# SPDX-License-Identifier: GPL-3.0-only
"""Canonical 3-preset registry loaded from server/launcher_presets.json (repo-template SSoT).

Zero secrets, zero private URLs, zero personal names/cities, and zero IPs.
"""

from __future__ import annotations

import json
from copy import deepcopy
from pathlib import Path
from typing import Any

_PRESETS_PATH = Path(__file__).resolve().parent / "launcher_presets.json"
_RAW: dict[str, Any] = json.loads(_PRESETS_PATH.read_text(encoding="utf-8"))

PRESET_IDS: tuple[str, ...] = tuple(str(pid) for pid in _RAW["presetIds"])
PRESETS: dict[str, dict[str, Any]] = dict(_RAW["presets"])


def normalize_preset_id(raw: str | None) -> str:
    norm = (raw or "").strip().lower()
    return norm if norm in PRESETS else "default"


def get_preset(preset_id: str | None) -> dict[str, Any]:
    return deepcopy(PRESETS[normalize_preset_id(preset_id)])
