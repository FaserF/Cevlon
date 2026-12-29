# SPDX-License-Identifier: GPL-3.0-only
"""Focused unit tests for LiveActivity sync/TTL, NCS default IDs, and deep-link/Seerr helpers."""

from __future__ import annotations

import time

from server.media_hub.handoff_models import LiveActivityRecord
from server.media_hub.playback_ws import PlaybackRealtimeHub
from server.media_hub.routes_ecosystem import _normalize_seerr_results
from server.media_hub.routes_library import DEFAULT_NCS_TRACKS


def test_live_activity_preserves_device_and_syncs_paused_state() -> None:
    rec = LiveActivityRecord(
        activity_id="media:tv1",
        title="Episode 1",
        source_device_id="tv1",
        device_name="Wohnzimmer TV",
        device_type="tv",
        app_id="org.jellyfin.androidtv",
        is_playing=False,
        state="active",
        active=True,
    )
    assert rec.device_id == "tv1"
    assert rec.source_device_id == "tv1"
    assert rec.is_playing is False
    assert rec.state == "paused"

    idle = LiveActivityRecord(activity_id="media:tv1", title="", is_playing=True, state="idle")
    assert idle.active is False
    assert idle.is_playing is False


def test_playback_hub_prunes_idle_and_stale_paused_live_activities() -> None:
    hub = PlaybackRealtimeHub(state=object())
    saved = hub.upsert_live_activity(
        {
            "activity_id": "media:tv1",
            "device_id": "tv1",
            "device_name": "Wohnzimmer TV",
            "title": "Paused Show",
            "is_playing": False,
            "state": "paused",
            "active": True,
        }
    )
    assert saved is not None
    assert len(hub.list_live_activities()) == 1

    # Simulate 11 minutes old paused activity -> pruned
    hub._live_activities["media:tv1"]["updated_ts_ms"] = int(time.time() * 1000) - 660_000
    assert hub.list_live_activities() == []

    # Active=False removes immediately
    hub.upsert_live_activity({"activity_id": "media:tv2", "title": "Playing", "is_playing": True, "state": "playing"})
    assert len(hub.list_live_activities()) == 1
    assert hub.upsert_live_activity({"activity_id": "media:tv2", "title": "Playing", "active": False, "state": "idle"}) is None
    assert hub.list_live_activities() == []


def test_default_ncs_tracks_have_playable_youtube_music_ids() -> None:
    for track in DEFAULT_NCS_TRACKS:
        assert track["id"].startswith("yt:")
        assert len(track["video_id"]) == 11
        assert track["provider"] == "youtube_music"
        assert "music.youtube.com/watch?v=" in track["uri"]


def test_normalize_seerr_results_emits_both_raw_and_snake_fields() -> None:
    out = _normalize_seerr_results(
        [{"id": 42, "title": "Test Movie", "mediaType": "movie", "posterPath": "/abc.jpg", "backdropPath": "/bg.jpg"}],
        fallback_type="movie",
    )
    assert len(out) == 1
    assert out[0]["posterPath"] == "/abc.jpg"
    assert out[0]["poster_url"] == "https://image.tmdb.org/t/p/w500/abc.jpg"
    assert out[0]["mediaType"] == "movie"
    assert out[0]["media_type"] == "movie"


def test_together_room_deterministic_id_joins_both_peers() -> None:
    from server.media_hub.together_rooms import TogetherRoomManager

    mgr = TogetherRoomManager()
    r1 = mgr.create_room(host_user_id="alice", name="Spotify Jam", room_id="JAM-TEST123")
    r2 = mgr.join_room("JAM-TEST123", "bob")
    assert r2 is not None
    assert r1.room_id == r2.room_id == "JAM-TEST123"
    assert {"alice", "bob"}.issubset(r2.participants)
    # Second create_room call with same deterministic ID reuses room cleanly
    r3 = mgr.create_room(host_user_id="carol", name="Spotify Jam", room_id="jam-test123")
    assert r3.room_id == "JAM-TEST123"
    assert "carol" in r3.participants
    d = r3.to_dict()
    assert "position_ms" in d and "is_playing" in d and "members" in d


def test_spotify_tier_info_defaults_free_and_skips_spotify_connect() -> None:
    from server.media_hub.routes_connect import _spotify_tier_info

    class _DummyVault:
        def __init__(self, prod: str) -> None:
            self._prod = prod

        def get_provider(self, name: str) -> dict[str, str]:
            return {"product": self._prod} if name == "spotify" else {}

    class _State:
        def __init__(self, prod: str) -> None:
            self.vault = _DummyVault(prod)

    assert _spotify_tier_info(_State("free")) == ("free", False, "cevlon_connect")
    assert _spotify_tier_info(_State("premium")) == ("premium", True, "hybrid_spotify_and_cevlon")


def test_handoff_dispatch_preserves_full_queue_metadata_and_subtitle() -> None:
    import json

    from server.media_hub.handoff_models import HandoffDispatchRequest

    queue_meta = json.dumps([
        {"id": "yt:aaa11122233", "title": "First", "artist": "Art1", "durationMs": 120000},
        {"id": "yt:bbb44455566", "title": "Second", "artist": "Art2", "durationMs": 180000},
    ])
    req = HandoffDispatchRequest(
        target_ids=["web-1"],
        source_device_id="phone-1",
        title="Second",
        subtitle="Art2",
        item_id="yt:bbb44455566",
        position_ms=25000,
        duration_ms=180000,
        is_playing=True,
        track_ids=["yt:aaa11122233", "yt:bbb44455566"],
        start_index=1,
        shuffle=True,
        repeat_mode="all",
        provider="youtube_music",
        tracks_meta_json=queue_meta,
    )
    payload = req.resolved_payload()
    assert payload.artist == "Art2"
    assert payload.subtitle == "Art2"
    assert payload.start_index == 1
    assert payload.shuffle is True
    assert payload.repeat_mode == "all"
    assert payload.track_ids == ["yt:aaa11122233", "yt:bbb44455566"]
    assert json.loads(payload.tracks_meta_json)[1]["title"] == "Second"


def test_together_ws_bidirectional_sync_and_reaction() -> None:
    from fastapi import FastAPI
    from fastapi.testclient import TestClient
    from server.media_hub.routes_synthesis import build_synthesis_router
    from server.media_hub.together_rooms import TogetherRoomManager

    class _DummyState:
        def __init__(self) -> None:
            self.together_rooms = TogetherRoomManager()
            self.lyrics_offsets = type("LO", (), {"get_offset": lambda *_: 0, "set_offset": lambda *_: 0})()

    app = FastAPI()
    state = _DummyState()
    app.include_router(build_synthesis_router(state, lambda: None, lambda: None))
    with TestClient(app) as client:
        with client.websocket_connect("/api/ws/together/JAM-E2ETEST?client_id=phone-a") as ws_a:
            init_a = ws_a.receive_json()
            assert init_a["room"]["room_id"] == "JAM-E2ETEST"
            with client.websocket_connect("/api/ws/together/JAM-E2ETEST?client_id=web-b") as ws_b:
                init_b = ws_b.receive_json()
                assert init_b["room"]["room_id"] == "JAM-E2ETEST"
                join_a = ws_a.receive_json()
                assert join_a["room"]["room_id"] == "JAM-E2ETEST"

                ws_a.send_json({
                    "action": "sync",
                    "track_id": "yt:K4DyBUG242c",
                    "track_title": "On & On",
                    "position_ms": 45000,
                    "is_playing": True,
                })
                sync_b = ws_b.receive_json()
                while sync_b.get("type") != "sync":
                    sync_b = ws_b.receive_json()
                assert sync_b["room"]["position_ms"] == 45000
                assert sync_b["room"]["is_playing"] is True
                assert sync_b["sender"] == "phone-a"

                ws_b.send_json({"type": "react", "emoji": "🔥", "user_id": "web-b"})
                react_a = ws_a.receive_json()
                while react_a.get("type") != "react":
                    react_a = ws_a.receive_json()
                assert react_a["event"]["emoji"] == "🔥"
