# SPDX-License-Identifier: GPL-3.0-only
"""Regression tests for action_receipts thread safety/clamping and webhook input guards."""

from __future__ import annotations

import hashlib
import hmac
import json
from pathlib import Path

import pytest
from aiohttp.test_utils import make_mocked_request
from server.hermes_hub import action_receipts, webhooks, webhooks_extra


@pytest.mark.asyncio
async def test_action_receipts_limit_clamps_and_rollback_atomic(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    receipts_file = tmp_path / "action_receipts.jsonl"
    monkeypatch.setattr(action_receipts, "DATA_DIR", str(tmp_path))
    monkeypatch.setattr(action_receipts, "RECEIPTS_FILE", str(receipts_file))
    monkeypatch.setattr(action_receipts, "_receipts_cache", [])

    r1 = action_receipts.record_receipt("test.one", "first")
    r2 = action_receipts.record_receipt("test.two", "second")

    # Negative limit clamps to 1 (returns most recent receipt only)
    req = make_mocked_request("GET", "/api/receipts?limit=-5")
    resp = await action_receipts.get_receipts(req)
    assert resp.status == 200
    items = json.loads(resp.text)["receipts"]
    assert len(items) == 1
    assert items[0]["receipt_id"] == r2["receipt_id"]

    # Rollback atomically persists status and leaves ledger intact
    rb_req = make_mocked_request("POST", f"/api/receipts/{r1['receipt_id']}/rollback", match_info={"receipt_id": r1["receipt_id"]})
    rb_resp = await action_receipts.rollback_receipt_route(rb_req)
    assert rb_resp.status == 200
    body = json.loads(rb_resp.text)
    assert body["ok"] is True
    assert body["receipt"]["status"] == "rolled_back"
    disk_lines = [json.loads(line) for line in receipts_file.read_text(encoding="utf-8").splitlines() if line.strip()]
    assert len(disk_lines) == 2
    assert disk_lines[0]["status"] == "rolled_back"


@pytest.mark.asyncio
async def test_arr_and_ha_and_oci_webhooks_tolerate_malformed_fields(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(webhooks, "_check_webhook_guard", lambda _req, _src: None)
    monkeypatch.setattr(webhooks, "verify_webhook_secret", lambda *_a, **_kw: None)
    monkeypatch.setattr(webhooks, "_send_telegram", lambda *_a, **_kw: None)
    monkeypatch.setattr(webhooks, "_trigger_world_state_refresh", lambda: None)

    async def _fake_json(payload: dict) -> bytes:
        return json.dumps(payload).encode("utf-8")

    # arr_webhook with non-dict movie/series/movieFile
    arr_req = make_mocked_request("POST", "/api/webhook/arr")
    arr_req._read_bytes = await _fake_json({"eventType": "Download", "movie": "bad-str", "movieFile": 123})
    assert (await webhooks.arr_webhook(arr_req)).status == 200

    # homeassistant_webhook with null severity/event/title
    ha_req = make_mocked_request("POST", "/api/webhook/homeassistant")
    ha_req._read_bytes = await _fake_json({"event": None, "title": None, "message": None, "severity": None})
    assert (await webhooks.homeassistant_webhook(ha_req)).status == 200

    # oci_webhook with empty alarmMetaData list
    oci_req = make_mocked_request("POST", "/api/webhook/oci")
    oci_req._read_bytes = await _fake_json({"Subject": "Alarm", "Message": json.dumps({"alarmMetaData": []})})
    assert (await webhooks.oci_webhook(oci_req)).status == 200


@pytest.mark.asyncio
async def test_github_bad_pr_number_and_youtube_raw_bytes_hmac(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(webhooks_extra, "_check_webhook_guard", lambda _req, _src: None)
    monkeypatch.setenv("GITHUB_WEBHOOK_SECRET", "gh-sec")
    monkeypatch.setenv("YOUTUBE_WEBHOOK_SECRET", "yt-sec")
    monkeypatch.setattr(webhooks_extra, "_send_telegram", lambda *_a, **_kw: None)

    gh_body = json.dumps({"action": "opened", "pr": "not-a-number"}).encode("utf-8")
    gh_sig = "sha256=" + hmac.new(b"gh-sec", gh_body, hashlib.sha256).hexdigest()
    gh_req = make_mocked_request(
        "POST",
        "/api/webhook/github",
        headers={"X-GitHub-Event": "issues", "X-Hub-Signature-256": gh_sig},
    )
    gh_req._read_bytes = gh_body
    gh_resp = await webhooks_extra.github_pr_webhook(gh_req)
    assert gh_resp.status == 200
    assert json.loads(gh_resp.text)["triggered"] is False

    # Bad signature rejected
    bad_req = make_mocked_request("POST", "/api/webhook/youtube", headers={"X-Hub-Signature-256": "sha256=deadbeef"})
    bad_req._read_bytes = b"{}"
    assert (await webhooks_extra.youtube_webhook(bad_req)).status == 401

    # Valid raw-byte HMAC accepted
    raw = b'{"videoId":"abc","title":"Demo"}'
    sig = "sha256=" + hmac.new(b"yt-sec", raw, hashlib.sha256).hexdigest()
    ok_req = make_mocked_request("POST", "/api/webhook/youtube", headers={"X-Hub-Signature-256": sig})
    ok_req._read_bytes = raw
    ok_resp = await webhooks_extra.youtube_webhook(ok_req)
    assert ok_resp.status == 200
