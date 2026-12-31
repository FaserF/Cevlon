# SPDX-License-Identifier: GPL-3.0-only
"""Tests for centralized Cevlon Scrum Board, internal issues, commit/release mapping & webhooks."""

from __future__ import annotations

import hashlib
import hmac
import json

import pytest
from aiohttp import web
from aiohttp.test_utils import TestClient, TestServer
from server.hermes_hub import scrum_routes, scrum_service, scrum_webhooks


def _make_app(tmp_path, monkeypatch) -> web.Application:
    monkeypatch.setenv("SCRUM_WEBHOOK_TOKEN", "test-scrum-secret")
    monkeypatch.setenv("GITHUB_WEBHOOK_SECRET", "test-gh-secret")
    monkeypatch.setenv("AGY_HEADLESS_URL", "https://agy.example.org")
    monkeypatch.setenv("HA_SENTINEL_URL", "https://ha.example.org/ha-sentinel")
    monkeypatch.setenv("CEVLON_PUBLIC_URL", "https://hub.example.org")
    scrum_service.reset_scrum_store_for_tests(tmp_path / "scrum.db")
    app = web.Application()
    app.router.add_routes(scrum_routes.scrum_routes)
    app.router.add_routes(scrum_webhooks.scrum_webhook_routes)
    return app


@pytest.mark.asyncio
async def test_internal_issue_report_dedup_leak_guard_and_deep_links(tmp_path, monkeypatch):
    app = _make_app(tmp_path, monkeypatch)
    headers = {"Authorization": "Bearer test-scrum-secret"}
    async with TestClient(TestServer(app)) as client:
        # Unauthorized rejected
        r_unauth = await client.get("/api/scrum/state")
        assert r_unauth.status == 401

        # Leak guard blocks private key / token (constructed dynamically to avoid secret scanners)
        fake_tok = "ghp_" + "a" * 30
        r_leak = await client.post(
            "/api/scrum/issues/report",
            headers=headers,
            json={"repo": "FaserF/Cevlon", "title": "Oops", "body": fake_tok},
        )
        assert r_leak.status == 400
        assert (await r_leak.json())["error"] == "leak_guard_blocked"

        # First internal report allocates CEV-1
        r1 = await client.post(
            "/api/scrum/issues/report",
            headers=headers,
            json={
                "repo": "FaserF/Cevlon",
                "title": "Playback stall on seek",
                "body": "Redacted stacktrace",
                "fingerprint": "fp-seek-1",
                "severity": "error",
                "app_version": "0.9.1-dev1",
                "source_app": "Cevlon",
            },
        )
        assert r1.status == 201
        d1 = await r1.json()
        assert d1["issue_key"] == "CEV-1"
        assert d1["scrum_url"] == "https://hub.example.org/#/scrum/CEV-1"

        # Duplicate report appends occurrence comment on CEV-1
        r2 = await client.post(
            "/api/scrum/issues/report",
            headers=headers,
            json={
                "repo": "FaserF/Cevlon",
                "title": "Playback stall on seek",
                "body": "Second occurrence",
                "fingerprint": "fp-seek-1",
                "severity": "error",
                "app_version": "0.9.2-dev0",
                "source_app": "Cevlon",
            },
        )
        assert r2.status == 200
        d2 = await r2.json()
        assert d2["issue_key"] == "CEV-1"
        assert d2["commented"] is True
        assert d2["occurrence_count"] == 2

        # State exposes canonical taxonomy, columns, sanitized links & jump_links
        st = await (await client.get("/api/scrum/state", headers=headers)).json()
        assert "awaiting_release" in st["columns"]
        assert st["links"]["agy_headless_url"] == "https://agy.example.org"
        card = next(t for t in st["tasks"] if t["issue_key"] == "CEV-1")
        assert card["internal_only"] is True
        assert "priority:p1" in card["labels"]
        assert "status:ai-ready" in card["labels"]
        assert card["jump_links"]["cevlon"] == "https://hub.example.org/#/scrum/CEV-1"
        assert "task=CEV-1" in card["jump_links"]["agy"]
        assert "issue=CEV-1" in card["jump_links"]["sentinel"]

        # Open issues endpoint matches GitHub schema shape
        oi = await (await client.get("/api/scrum/issues/open?repo=FaserF/Cevlon", headers=headers)).json()
        assert oi["ok"] is True and oi["issues"][0]["issue_key"] == "CEV-1"


@pytest.mark.asyncio
async def test_github_webhook_commit_and_release_version_lifecycle(tmp_path, monkeypatch):
    app = _make_app(tmp_path, monkeypatch)
    headers = {"Authorization": "Bearer test-scrum-secret"}
    async with TestClient(TestServer(app)) as client:
        r1 = await client.post(
            "/api/scrum/issues/report",
            headers=headers,
            json={"repo": "FaserF/Cevlon", "title": "Focus glitch", "fingerprint": "fp-focus"},
        )
        key = (await r1.json())["issue_key"]

        # Invalid HMAC rejected
        bad = await client.post(
            "/api/scrum/webhooks/github",
            data=b"{}",
            headers={"X-Hub-Signature-256": "sha256=bad", "X-GitHub-Event": "push"},
        )
        assert bad.status == 401

        # Push webhook referencing Fixes CEV-1 moves card to awaiting_release + fixed:dev
        push_body = json.dumps(
            {
                "ref": "refs/heads/main",
                "repository": {"full_name": "FaserF/Cevlon"},
                "commits": [
                    {
                        "id": "abcdef123456",
                        "message": f"fix(ui): fix focus ring\n\nFixes {key}",
                        "url": "https://github.com/FaserF/Cevlon/commit/abcdef123456",
                        "author": {"username": "FaserF"},
                    }
                ],
            }
        ).encode("utf-8")
        sig = "sha256=" + hmac.new(b"test-gh-secret", push_body, hashlib.sha256).hexdigest()
        pr = await client.post(
            "/api/scrum/webhooks/github", data=push_body, headers={"X-Hub-Signature-256": sig, "X-GitHub-Event": "push"}
        )
        assert pr.status == 200
        assert (await pr.json())["updated"] == [key]

        card = (await (await client.get(f"/api/scrum/tasks/{key}", headers=headers)).json())["task"]
        assert card["status"] == "awaiting_release"
        assert card["fixed_channel"] == "dev"
        assert "fixed:dev" in card["labels"]

        # Beta release promotes to fixed:beta (still awaiting_release)
        rel_beta = json.dumps(
            {
                "action": "published",
                "repository": {"full_name": "FaserF/Cevlon"},
                "release": {
                    "tag_name": "v0.9.2-beta.1",
                    "prerelease": True,
                    "html_url": "https://github.com/FaserF/Cevlon/releases/tag/v0.9.2-beta.1",
                },
            }
        ).encode("utf-8")
        sig_b = "sha256=" + hmac.new(b"test-gh-secret", rel_beta, hashlib.sha256).hexdigest()
        rb = await client.post(
            "/api/scrum/webhooks/github",
            data=rel_beta,
            headers={"X-Hub-Signature-256": sig_b, "X-GitHub-Event": "release"},
        )
        assert rb.status == 200
        card = (await (await client.get(f"/api/scrum/tasks/{key}", headers=headers)).json())["task"]
        assert (
            card["status"] == "awaiting_release" and card["fixed_channel"] == "beta" and "fixed:beta" in card["labels"]
        )

        # Stable release promotes to fixed:stable + done
        rel_stable = json.dumps(
            {
                "action": "published",
                "repository": {"full_name": "FaserF/Cevlon"},
                "release": {
                    "tag_name": "v0.9.2",
                    "prerelease": False,
                    "html_url": "https://github.com/FaserF/Cevlon/releases/tag/v0.9.2",
                },
            }
        ).encode("utf-8")
        sig_s = "sha256=" + hmac.new(b"test-gh-secret", rel_stable, hashlib.sha256).hexdigest()
        rs = await client.post(
            "/api/scrum/webhooks/github",
            data=rel_stable,
            headers={"X-Hub-Signature-256": sig_s, "X-GitHub-Event": "release"},
        )
        assert rs.status == 200
        card = (await (await client.get(f"/api/scrum/tasks/{key}", headers=headers)).json())["task"]
        assert card["status"] == "done" and card["fixed_channel"] == "stable" and "fixed:stable" in card["labels"]


@pytest.mark.asyncio
async def test_scrum_proposal_create_and_approve_route(tmp_path, monkeypatch):
    app = _make_app(tmp_path, monkeypatch)
    headers = {"Authorization": "Bearer test-scrum-secret"}
    async with TestClient(TestServer(app)) as client:
        r_create = await client.post(
            "/api/scrum/tasks",
            headers=headers,
            json={
                "title": "Epic: Smart caching layer",
                "prompt": "Plan ETag delta cache",
                "repo_full_name": "FaserF/Cevlon",
                "kind": "proposal",
                "status": "planned",
                "labels": ["proposal", "area:backend"],
                "complexity_tier": "complex_epic",
                "sanity_score": 0.88,
                "design_spec_md": "## Spec\n- Add ETag map",
                "autopilot_session_id": "ap_route1",
            },
        )
        assert r_create.status == 200
        task = (await r_create.json())["task"]
        key = task["issue_key"]
        assert task["complexity_tier"] == "complex_epic"
        assert task["sanity_score"] == 0.88

        r_app = await client.post(
            f"/api/scrum/tasks/{key}/approve",
            headers=headers,
            json={"reviewer": "fabian", "note": "Looks good", "dispatch": False},
        )
        assert r_app.status == 200
        approved = (await r_app.json())["task"]
        assert approved["status"] == "queued"
        assert approved["kind"] == "feature"
        assert "status:ai-ready" in approved["labels"]
        assert any(c["kind"] == "approval" for c in approved["comments"])

        r_again = await client.post(
            f"/api/scrum/tasks/{key}/approve",
            headers=headers,
            json={"dispatch": False},
        )
        assert r_again.status == 409


@pytest.mark.asyncio
async def test_scrum_task_prompt_and_sandbox_routes(tmp_path, monkeypatch):
    app = _make_app(tmp_path, monkeypatch)
    headers = {"Authorization": "Bearer test-scrum-secret"}
    async with TestClient(TestServer(app)) as client:
        created = await client.post(
            "/api/scrum/tasks",
            headers=headers,
            json={"title": "Wire modal endpoints", "repo_full_name": "FaserF/Cevlon"},
        )
        assert created.status == 200
        key = (await created.json())["task"]["issue_key"]

        bad_prompt = await client.post(f"/api/scrum/tasks/{key}/prompt", headers=headers, json={"prompt": "   "})
        assert bad_prompt.status == 400

        r_prompt = await client.post(
            f"/api/scrum/tasks/{key}/prompt",
            headers=headers,
            json={"prompt": "Check edge case with empty payload"},
        )
        assert r_prompt.status == 201
        assert (await r_prompt.json())["comment"]["kind"] == "followup"

        r_sbx = await client.post(f"/api/scrum/tasks/{key}/sandbox", headers=headers, json={"target": "ci"})
        assert r_sbx.status == 202
        sbx_body = await r_sbx.json()
        assert sbx_body["sandbox"]["status"] == "queued"
        assert sbx_body["comment"]["kind"] == "sandbox"

        task = (await (await client.get(f"/api/scrum/tasks/{key}", headers=headers)).json())["task"]
        assert task["sandbox_status"] == "queued"
        assert any(c["kind"] == "followup" for c in task["comments"])
        assert any(c["kind"] == "sandbox" for c in task["comments"])

