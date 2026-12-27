# SPDX-License-Identifier: MIT
"""Tests for NexScore Super-App discovery, optional indexers & scoped HMAC Couch Controller."""

from __future__ import annotations

from types import SimpleNamespace

from fastapi import FastAPI
from fastapi.testclient import TestClient
from server.nexscore.routes import build_nexscore_router


def _make_client(tmp_path) -> TestClient:
    app = FastAPI()
    state = SimpleNamespace(data_dir=tmp_path, options={"nexscore_enabled": True})
    app.include_router(build_nexscore_router(state=state))
    return TestClient(app)


def test_discover_wishlist_and_env_gated_indexer(tmp_path, monkeypatch) -> None:
    monkeypatch.delenv("PROWLARR_API_KEY", raising=False)
    monkeypatch.delenv("SABNZBD_API_KEY", raising=False)
    client = _make_client(tmp_path)

    status = client.get("/api/v1/nexscore/discover/status").json()
    assert status["ok"] is True
    assert status["indexer_requests_enabled"] is False
    assert status["opensource_count"] >= 6

    added = client.post("/api/v1/nexscore/discover/wishlist", json={"title": "Lichess", "platform": "Android"}).json()
    assert added["ok"] is True
    wid = added["item"]["id"]
    listed = client.get("/api/v1/nexscore/discover/wishlist").json()
    assert len(listed["items"]) == 1
    client.delete(f"/api/v1/nexscore/discover/wishlist/{wid}")
    assert len(client.get("/api/v1/nexscore/discover/wishlist").json()["items"]) == 0

    assert client.post("/api/v1/nexscore/discover/request", json={"title": "Test"}).status_code == 503


def test_couch_room_hmac_isolation_private_hands_and_vip_spectator(tmp_path) -> None:
    client = _make_client(tmp_path)
    created = client.post("/api/v1/nexscore/couch/rooms", json={"game_id": "wizard_digital"}).json()
    assert created["ok"] is True
    code = created["roomCode"]
    tok = created["guestToken"]
    assert created["interactionMode"] == "private_hand_or_move"

    # Cross-room or bad token rejected
    other = client.post("/api/v1/nexscore/couch/rooms", json={"game_id": "sipdeck"}).json()
    other_code = other["roomCode"]
    assert client.get(f"/api/v1/nexscore/couch/rooms/{other_code}/guest-info?guest_token={tok}").status_code == 401
    assert other["interactionMode"] == "vip_remote_and_spectator"

    # Private hand isolation
    client.post(
        f"/api/v1/nexscore/couch/rooms/{code}/seat-claim?guest_token={tok}",
        json={"seat_id": "p1", "display_name": "Alice"},
    )
    client.post(
        f"/api/v1/nexscore/couch/rooms/{code}/seat-claim?guest_token={tok}",
        json={"seat_id": "p2", "display_name": "Bob"},
    )
    client.post(
        f"/api/v1/nexscore/couch/rooms/{code}/state",
        json={"public_state": {"round": 2}, "private_seat_states": {"p1": {"hand": ["F12"]}, "p2": {"hand": ["W"]}}},
    )
    p1_info = client.get(f"/api/v1/nexscore/couch/rooms/{code}/guest-info?seat_id=p1&guest_token={tok}").json()
    assert p1_info["privateSeatState"] == {"hand": ["F12"]}
    assert (
        client.post(
            f"/api/v1/nexscore/couch/rooms/{code}/action?guest_token={tok}",
            json={"seat_id": "p1", "action_type": "play_card"},
        ).status_code
        == 200
    )

    # VIP vs read-only spectator in Party Deck room
    o_tok = other["guestToken"]
    vip = client.post(
        f"/api/v1/nexscore/couch/rooms/{other_code}/seat-claim?guest_token={o_tok}",
        json={"seat_id": "v1", "display_name": "Host"},
    ).json()
    spec = client.post(
        f"/api/v1/nexscore/couch/rooms/{other_code}/seat-claim?guest_token={o_tok}",
        json={"seat_id": "s1", "display_name": "Guest"},
    ).json()
    assert vip["seat"]["role"] == "vip_controller"
    assert spec["seat"]["role"] == "spectator"
    assert (
        client.post(
            f"/api/v1/nexscore/couch/rooms/{other_code}/action?guest_token={o_tok}",
            json={"seat_id": "v1", "action_type": "next_card"},
        ).status_code
        == 200
    )
    assert (
        client.post(
            f"/api/v1/nexscore/couch/rooms/{other_code}/action?guest_token={o_tok}",
            json={"seat_id": "s1", "action_type": "next_card"},
        ).status_code
        == 403
    )

    # Nonce rotation revokes old token immediately
    client.post(f"/api/v1/nexscore/couch/rooms/{code}/rotate-token")
    assert client.get(f"/api/v1/nexscore/couch/rooms/{code}/guest-info?guest_token={tok}").status_code == 401


def test_elo_leaderboard_and_ecosystem_xp_cap(tmp_path) -> None:
    client = _make_client(tmp_path)
    res = client.post(
        "/api/v1/nexscore/gamification/session-complete",
        json={
            "id": "board-elo-1",
            "game_id": "connect4",
            "duration_s": 120,
            "difficulty": "hard",
            "players": [
                {"id": "p1", "name": "Alice", "rank": 1, "won": True},
                {"id": "bot1", "name": "Bot", "rank": 2, "won": False, "is_bot": True},
            ],
        },
    )
    assert res.status_code == 200
    award = res.json()["awards_by_player"]["p1"]
    assert award["elo"] > 1200
    assert award["elo_delta"] > 0

    lb = client.get("/api/v1/nexscore/gamification/leaderboard?mode=elo&requester_id=p1").json()
    assert lb["leaderboard_visible"] is True
    assert lb["mode"] == "elo"
    assert lb["rankings"][0]["player_id"] == "p1"
    assert lb["rankings"][0]["elo"] == award["elo"]

    # Anti-AFK cap: 180 min/day -> max 90 XP/day for external Android games
    e1 = client.post(
        "/api/v1/nexscore/gamification/ecosystem-event",
        json={"player_id": "p1", "domain": "external_android_game", "minutes": 120, "event_id": "ext-1"},
    ).json()
    e2 = client.post(
        "/api/v1/nexscore/gamification/ecosystem-event",
        json={"player_id": "p1", "domain": "external_android_game", "minutes": 120, "event_id": "ext-2"},
    ).json()
    e3 = client.post(
        "/api/v1/nexscore/gamification/ecosystem-event",
        json={"player_id": "p1", "domain": "wellbeing_focus", "event_id": "wb-1"},
    ).json()
    assert e1["xp_gained"] == 60
    assert e2["xp_gained"] == 30
    assert e2["external_game_minutes_today"] == 180
    assert e3["xp_gained"] == 35
