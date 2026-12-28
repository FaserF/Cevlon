# SPDX-License-Identifier: GPL-3.0-only
"""Contract parity tests between server/ JSON snapshots and sibling repo-template/contracts/."""

from __future__ import annotations

import json
from pathlib import Path

from server.presets import PRESET_IDS, PRESETS, get_preset

SERVER_DIR = Path(__file__).resolve().parent.parent
RT_CONTRACTS = SERVER_DIR.parent.parent / "repo-template" / "contracts"


def test_launcher_presets_json_and_api() -> None:
    data = json.loads((SERVER_DIR / "launcher_presets.json").read_text(encoding="utf-8"))
    assert data["schemaVersion"] == 1
    assert tuple(data["presetIds"]) == PRESET_IDS == ("minimal_standalone", "default", "faserf_default")
    for pid in PRESET_IDS:
        assert pid in PRESETS
        preset = get_preset(pid)
        assert preset["id"] == pid
        assert "features" in preset and "client_defaults" in preset


def test_contracts_sync_with_repo_template() -> None:
    if not RT_CONTRACTS.is_dir():
        return

    local_presets = json.loads((SERVER_DIR / "launcher_presets.json").read_text(encoding="utf-8"))
    rt_presets = json.loads((RT_CONTRACTS / "launcher-presets-v1.json").read_text(encoding="utf-8"))
    assert local_presets == rt_presets

    local_subapps = json.loads((SERVER_DIR / "subapps_catalog.json").read_text(encoding="utf-8"))
    rt_subapps = json.loads((RT_CONTRACTS / "virtual-subapps.v1.json").read_text(encoding="utf-8"))
    assert local_subapps == rt_subapps

    for name in (
        "device-mesh-v1.schema.json",
        "shared-session-v1.schema.json",
        "update-engine-v2.schema.json",
        "remote-control-v2.schema.json",
        "jellyfin-library-badge-mapping.v1.json",
    ):
        parsed = json.loads((RT_CONTRACTS / name).read_text(encoding="utf-8"))
        assert isinstance(parsed, dict) and parsed
