# SPDX-License-Identifier: GPL-3.0-only
"""Unit tests for hoisted synchronous file I/O helpers in webhooks and music bookmarks."""

from __future__ import annotations

import json
from pathlib import Path

from server.hermes_hub.webhooks import _append_cloudplow_trigger_sync
from server.hermes_hub.webhooks_extra import _append_trigger_file_sync
from server.hermes_hub.webhooks_whatsapp_bot import _append_whatsapp_jsonl_sync
from server.media_hub.music_bookmarks_store import (
    _mark_legacy_bookmarks_migrated_sync,
    _read_legacy_bookmarks_sync,
)


def test_append_cloudplow_trigger_helpers_append_timestamps(tmp_path: Path) -> None:
    trigger = tmp_path / "cloudplow.trigger"
    _append_cloudplow_trigger_sync(str(trigger))
    _append_trigger_file_sync(str(trigger))
    lines = trigger.read_text(encoding="utf-8").strip().splitlines()
    assert len(lines) == 2
    assert all(float(line) > 0 for line in lines)


def test_append_whatsapp_jsonl_sync_handles_missing_dir_and_unicode(tmp_path: Path) -> None:
    missing = tmp_path / "does_not_exist" / "whatsapp.jsonl"
    assert _append_whatsapp_jsonl_sync(str(missing), {"text": "Hallo"}) is False

    target = tmp_path / "whatsapp.jsonl"
    assert _append_whatsapp_jsonl_sync(str(target), {"sender": "ÄÖÜ", "text": "Grüße"}) is True
    rows = [json.loads(line) for line in target.read_text(encoding="utf-8").splitlines()]
    assert rows == [{"sender": "ÄÖÜ", "text": "Grüße"}]


def test_legacy_bookmarks_read_and_collision_safe_migration_rename(tmp_path: Path) -> None:
    missing = tmp_path / "missing.json"
    assert _read_legacy_bookmarks_sync(missing) is None

    legacy = tmp_path / "music_bookmarks.json"
    legacy.write_text(json.dumps({"bookmarks": [{"id": "b1"}]}), encoding="utf-8")
    assert _read_legacy_bookmarks_sync(legacy) == {"bookmarks": [{"id": "b1"}]}

    _mark_legacy_bookmarks_migrated_sync(legacy)
    first_migrated = tmp_path / "music_bookmarks.json.migrated"
    assert not legacy.exists()
    assert first_migrated.is_file()

    # Second migration must preserve existing .migrated file using timestamped suffix
    legacy.write_text(json.dumps({"bookmarks": [{"id": "b2"}]}), encoding="utf-8")
    _mark_legacy_bookmarks_migrated_sync(legacy)
    assert not legacy.exists()
    assert first_migrated.is_file()
    stamped = [p for p in tmp_path.glob("music_bookmarks.*.json.migrated")]
    assert len(stamped) == 1
