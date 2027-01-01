# SPDX-License-Identifier: GPL-3.0-only
"""Tests for unified multi-protocol handoff models, hub deduplication, Trust Zone, and routes."""

from __future__ import annotations

import asyncio
from pathlib import Path
from types import SimpleNamespace
from typing import Any
from unittest.mock import AsyncMock, MagicMock, patch

from fastapi import FastAPI
from fastapi.testclient import TestClient
from server.media_hub.auth import AuthManager, AuthPrincipal
from server.media_hub.cast import HybridCastManager, is_routable_lan_or_public_host
from server.media_hub.handoff_hub import HandoffHub, classify_trust_zone
from server.media_hub.handoff_models import (
    CONNECT_CONTROL_ACTIONS,
    HandoffContentKind,
    HandoffControlRequest,
    HandoffDispatchRequest,
    HandoffProtocol,
    HandoffTargetInfo,
    TrustZone,
    UniversalHandoffPayload,
)
from server.media_hub.playback_ws import PlaybackRealtimeHub, build_playback_ws_router
from server.media_hub.routes_handoff import build_handoff_router
from server.media_hub.routes_public import build_public_router
from server.media_hub.together_rooms import TogetherRoomManager


def _make_state(tmp_path: Path) -> SimpleNamespace:
    auth = AuthManager(tmp_path)
    cast = HybridCastManager(auth, public_url="https://hub.example.org", port=8198)
    audio = MagicMock()
    audio.discover_chromecasts.return_value = []
    audio._cast_devices = {}
    st = SimpleNamespace(
        auth=auth,
        cast=cast,
        audio=audio,
        public_url="https://hub.example.org",
        port=8198,
        options={},
        together_rooms=TogetherRoomManager(),
        pass_receiver=None,
        playback_state=lambda: {"state": "playing", "track": {"id": "t1", "title": "Track 1"}, "position_ms": 12000},
    )
    st.playback_hub = PlaybackRealtimeHub(st)
    st.handoff_hub = HandoffHub(st)
    return st


def _make_client(state: SimpleNamespace) -> TestClient:
    app = FastAPI()

    def _get_user() -> AuthPrincipal:
        return AuthPrincipal(user_id="owner", role="owner", display_name="Owner")

    app.include_router(build_handoff_router(state, _get_user))
    app.include_router(build_playback_ws_router(state))
    app.include_router(build_public_router(state))
    return TestClient(app)


def test_all_universal_payload_kinds_validate() -> None:
    for kind in HandoffContentKind:
        p = UniversalHandoffPayload(kind=kind, title=f"Sample {kind.value}", stream_url="https://example.org/a")
        assert p.kind == kind


def test_connect_control_actions_validate_queue_and_track_fields() -> None:
    for action in ("queue_add", "queue_reorder", "select_quality", "select_subtitle_track", "set_shuffle", "set_repeat", "transfer_output"):
        assert action in CONNECT_CONTROL_ACTIONS
    req = HandoffControlRequest(
        target_id="living-tv",
        action="queue_add",
        target_app="video_hub",
        track_id="dQw4w9WgXcQ",
        queue_item={"video_id": "dQw4w9WgXcQ", "title": "Demo"},
        shuffle=True,
        repeat_mode="all",
    )
    assert req.action == "queue_add"
    assert req.target_app == "video_hub"
    assert req.shuffle is True
    assert req.repeat_mode == "all"


def test_trust_zone_classification_rfc1918_vs_cgnat_and_public() -> None:
    assert classify_trust_zone("127.0.0.1") == TrustZone.HOME_LAN
    assert classify_trust_zone("::1") == TrustZone.HOME_LAN
    assert classify_trust_zone("192." + "168.1.42") == TrustZone.HOME_LAN
    assert classify_trust_zone("10." + "0.0.5") == TrustZone.HOME_LAN
    assert classify_trust_zone("172." + "20.1.9") == TrustZone.HOME_LAN
    assert classify_trust_zone("169.254.1.2") == TrustZone.HOME_LAN
    # RFC 6598 CGNAT range must always require receiver approval
    assert classify_trust_zone("100." + "64.0.1") == TrustZone.REMOTE_WAN
    assert classify_trust_zone("100." + "127.255.254") == TrustZone.REMOTE_WAN
    assert classify_trust_zone("203.0.113.10") == TrustZone.REMOTE_WAN


def test_deduplicate_and_rank_protocol_priority_and_video_filter(tmp_path: Path) -> None:
    hub = _make_state(tmp_path).handoff_hub
    tv_host = "192.0.2.50"
    spk_host = "192.0.2.60"
    targets = [
        HandoffTargetInfo(
            target_id="media_player.living_tv", name="Living TV", protocol=HandoffProtocol.HOME_ASSISTANT, host=tv_host
        ),
        HandoffTargetInfo(
            target_id="dlna:tv-1", name="Living TV", protocol=HandoffProtocol.DLNA_UPNP, host=tv_host
        ),
        HandoffTargetInfo(
            target_id="airplay:tv-1", name="Living TV", protocol=HandoffProtocol.AIRPLAY_2, host=tv_host
        ),
        HandoffTargetInfo(
            target_id="matter:tv-1", name="Living TV", protocol=HandoffProtocol.MATTER_CASTING, host=tv_host
        ),
        HandoffTargetInfo(
            target_id="cast-uuid-1", name="Living TV", protocol=HandoffProtocol.GOOGLE_CAST, host=tv_host
        ),
        HandoffTargetInfo(
            target_id="tv-peer-1", name="Living TV", protocol=HandoffProtocol.FASERF_PEER, host=tv_host
        ),
        HandoffTargetInfo(
            target_id="dlna:kitchen-spk",
            name="Kitchen Speaker",
            protocol=HandoffProtocol.DLNA_UPNP,
            host=spk_host,
            supports_video=False,
        ),
    ]
    all_groups = hub.deduplicate_and_rank(targets)
    assert len(all_groups) == 2
    tv = all_groups[0]
    assert tv.preferred_protocol == HandoffProtocol.FASERF_PEER
    assert [r.protocol for r in tv.routes] == [
        HandoffProtocol.FASERF_PEER,
        HandoffProtocol.GOOGLE_CAST,
        HandoffProtocol.MATTER_CASTING,
        HandoffProtocol.AIRPLAY_2,
        HandoffProtocol.DLNA_UPNP,
        HandoffProtocol.HOME_ASSISTANT,
    ]

    video_groups = hub.deduplicate_and_rank(targets, kind=HandoffContentKind.CINEMA_VIDEO)
    assert [g.name for g in video_groups] == ["Living TV"]


def test_routable_url_resolver_rejects_loopback_and_supervisor_internal(tmp_path: Path) -> None:
    auth = AuthManager(tmp_path)
    assert not is_routable_lan_or_public_host("127.0.0.1")
    assert not is_routable_lan_or_public_host("localhost")
    assert not is_routable_lan_or_public_host("172." + "30.32.2")
    lan_ip = "198.51.100.25"
    assert is_routable_lan_or_public_host("198.51.100.10")

    cast = HybridCastManager(auth, public_url="", port=8198)
    with patch("server.media_hub.cast.detect_lan_ipv4", return_value=lan_ip):
        assert cast.resolve_external_base_url("http://127.0.0.1:8198") == f"http://{lan_ip}:8198"
        assert cast.resolve_external_base_url("http://172." + "30.32.1:8198") == f"http://{lan_ip}:8198"
        signed = cast.create_signed_stream_url(
            user_id="owner", track_url="https://example.org/song.mp3", base_url="http://127.0.0.1:8198"
        )
        assert f"{lan_ip}:8198" in signed["stream_url"]
        assert "127.0.0.1" not in signed["stream_url"]


def test_remote_wan_handoff_requires_approval_then_approve_and_remember(tmp_path: Path) -> None:
    state = _make_state(tmp_path)
    client = _make_client(state)

    resp = client.post(
        "/api/v1/handoff",
        json={"target_ids": ["living-tv"], "title": "Movie", "kind": "cinema_video", "client_ip": "203.0.113.55"},
    )
    assert resp.status_code == 200
    body = resp.json()
    assert body["status"] == "pending_approval"
    assert body["trust_zone"] == "remote_wan"
    hid = body["handoff_id"]

    approve = client.post(f"/api/v1/handoff/{hid}/approve", json={"remember_device": True, "reason": "ok"})
    assert approve.status_code == 200
    assert approve.json()["handoff"]["approval_status"] == "approved"

    # Remembered remote device now dispatches without approval prompt.
    resp2 = client.post(
        "/api/v1/handoff",
        json={"target_ids": ["living-tv"], "title": "Next", "kind": "music_audio", "client_ip": "203.0.113.55"},
    )
    assert resp2.status_code == 200
    assert resp2.json()["status"] == "dispatched"


def test_dispatch_fallback_chain_and_multi_room(tmp_path: Path) -> None:
    state = _make_state(tmp_path)
    hub = state.handoff_hub
    tv_ip = "192.0.2.5"
    spk_ip = "192.0.2.9"
    hub._last_targets = {
        "cast:tv": HandoffTargetInfo(target_id="cast:tv", name="TV", protocol=HandoffProtocol.GOOGLE_CAST, host=tv_ip),
        "dlna:tv": HandoffTargetInfo(target_id="dlna:tv", name="TV", protocol=HandoffProtocol.DLNA_UPNP, host=tv_ip),
        "airplay:spk": HandoffTargetInfo(target_id="airplay:spk", name="SPK", protocol=HandoffProtocol.AIRPLAY_2, host=spk_ip),
    }
    hub.google_extra.cast_media = AsyncMock(return_value={"ok": False, "error": "cast timeout"})
    hub.dlna.play_uri = AsyncMock(return_value={"ok": True, "protocol": "dlna_upnp"})
    hub.airplay.play_url = AsyncMock(return_value={"ok": True, "protocol": "airplay_2"})

    req = HandoffDispatchRequest(
        target_ids=["cast:tv", "airplay:spk"],
        payload=UniversalHandoffPayload(
            kind=HandoffContentKind.MUSIC_AUDIO,
            title="Song",
            stream_url="https://example.org/song.mp3",
        ),
        client_ip="169.254.1.2",
    )
    res = asyncio.run(hub.dispatch(req, user_id="owner", base_url="https://hub.example.org"))
    assert res["ok"] is True
    assert len(res["results"]) == 2
    assert res["results"][0]["protocol"] == "dlna_upnp"
    assert res["results"][1]["protocol"] == "airplay_2"


def test_receiver_session_token_is_single_use(tmp_path: Path) -> None:
    state = _make_state(tmp_path)
    client = _make_client(state)
    mint = client.post("/api/v1/handoff/receiver-session", json={"title": "Demo", "stream_url": "https://example.org/v.mp4"})
    assert mint.status_code == 200
    tok = mint.json()["token"]
    ex1 = client.get(f"/api/v1/handoff/receiver-session/{tok}")
    assert ex1.status_code == 200
    assert ex1.json()["payload"]["title"] == "Demo"
    ex2 = client.get(f"/api/v1/handoff/receiver-session/{tok}")
    assert ex2.status_code == 404


def test_signed_cast_stream_range_options_and_dlna_headers(tmp_path: Path) -> None:
    state = _make_state(tmp_path)
    client = _make_client(state)
    signed = state.cast.create_signed_stream_url(
        user_id="owner",
        track_url="https://example.org/audio.mp3",
        base_url="https://hub.example.org",
    )
    tok = signed["token"]

    opt = client.options(f"/api/v1/cast/stream/{tok}")
    assert opt.status_code == 204
    assert opt.headers["access-control-allow-origin"] == "*"
    assert opt.headers["transfermode.dlna.org"] == "Streaming"
    assert opt.headers.get("content-features.dlna.org")

    class _FakeResp:
        status_code = 206

        def __init__(self) -> None:
            self.headers = {"content-type": "audio/mpeg", "content-range": "bytes 0-3/10", "content-length": "4"}

        async def aiter_bytes(self, chunk_size: int = 65536) -> Any:
            yield b"abcd"

        async def aclose(self) -> None:
            return

    fake_client = MagicMock()
    fake_client.build_request.return_value = MagicMock()
    fake_client.send = AsyncMock(return_value=_FakeResp())
    fake_client.aclose = AsyncMock()
    with patch("httpx.AsyncClient", return_value=fake_client):
        resp = client.get(f"/api/v1/cast/stream/{tok}", headers={"Range": "bytes=0-3"})
    assert resp.status_code == 206
    assert resp.content == b"abcd"
    assert resp.headers["content-range"] == "bytes 0-3/10"
    assert resp.headers["transfermode.dlna.org"] == "Streaming"


def test_signed_cast_pulse_audio_stream_without_auth(tmp_path: Path) -> None:
    state = _make_state(tmp_path)
    state.audio = MagicMock()
    state.audio.default_format = "mp3"
    state.audio.stream_pulse_audio = lambda fmt: iter([b"pulse-bytes"])
    client = _make_client(state)
    signed = state.cast.create_signed_stream_url(
        user_id="owner",
        track_url="pulse://default",
        base_url="https://hub.example.org",
        source_kind="pulse_audio",
    )
    tok = signed["token"]
    h = client.head(f"/api/v1/cast/stream/{tok}")
    assert h.status_code == 200
    assert h.headers["content-type"].startswith("audio/mpeg")
    g = client.get(f"/api/v1/cast/stream/{tok}")
    assert g.status_code == 200
    assert g.content == b"pulse-bytes"


def test_deduplicate_keeps_distinct_web_tabs_separate(tmp_path: Path) -> None:
    state = _make_state(tmp_path)
    hub = state.handoff_hub
    targets = [
        HandoffTargetInfo(
            target_id="web-a",
            name="Web Hub",
            protocol=HandoffProtocol.FASERF_PEER,
            device_type="web",
            supports_video=True,
            supports_audio=True,
            supports_virtual_app=True,
        ),
        HandoffTargetInfo(
            target_id="web-b",
            name="Web Hub",
            protocol=HandoffProtocol.FASERF_PEER,
            device_type="web",
            supports_video=True,
            supports_audio=True,
            supports_virtual_app=True,
        ),
    ]
    groups = hub.deduplicate_and_rank(targets)
    assert len(groups) == 2
    assert {g.preferred_target_id for g in groups} == {"web-a", "web-b"}


def test_handoff_control_forwards_full_connect_envelope_and_server_relay(tmp_path: Path) -> None:
    state = _make_state(tmp_path)
    captured: list[tuple[str, dict[str, Any]]] = []

    async def _fake_broadcast(event: str, data: dict[str, Any]) -> int:
        captured.append((event, data))
        return 2

    state.playback_hub.broadcast_event = _fake_broadcast  # type: ignore[method-assign]

    async def _run() -> None:
        for proto in (HandoffProtocol.FASERF_PEER, HandoffProtocol.SERVER_RELAY):
            req = HandoffControlRequest(
                target_id="living-tv",
                protocol=proto,
                action="queue_add",
                target_app="video_hub",
                track_id="abc123",
                queue_item={"video_id": "abc123", "title": "Clip"},
                from_index=0,
                to_index=2,
                shuffle=True,
                repeat_mode="all",
                volume_delta=0.05,
                extra={"quality": "1080p"},
            )
            res = await state.handoff_hub.control(req)
            assert res["ok"] is True
            assert res["ws_broadcast_clients"] == 2

    asyncio.run(_run())
    assert len(captured) == 2
    for ev_name, payload in captured:
        assert ev_name == "remote_control"
        assert payload["target_device"] == "living-tv"
        assert payload["action"] == "queue_add"
        assert payload["target_app"] == "video_hub"
        assert payload["queue_item"] == {"video_id": "abc123", "title": "Clip"}
        assert payload["shuffle"] is True
        assert payload["repeat_mode"] == "all"
        assert payload["volume_delta"] == 0.05
        assert payload["extra"] == {"quality": "1080p"}


def test_cast_device_prefs_sqlite_db_and_routes_roundtrip(tmp_path: Path) -> None:
    from server.media_hub.db import DatabaseManager

    async def _run_db() -> DatabaseManager:
        db = DatabaseManager(tmp_path / "hub.sqlite3")
        await db.initialize()
        saved = await db.upsert_cast_device_prefs(
            "tv-living",
            {"cast_only_mode": True, "youtube_target_app": "video_hub", "return_to_ambient_on_stop_sec": 30},
            youtube_screen_id="scr-12345",
        )
        assert saved["device_id"] == "tv-living"
        got = await db.get_cast_device_prefs("tv-living")
        assert got is not None
        assert got["prefs"]["cast_only_mode"] is True
        assert got["youtube_screen_id"] == "scr-12345"
        rows = await db.list_cast_device_prefs()
        assert len(rows) == 1
        return db

    db = asyncio.run(_run_db())
    state = _make_state(tmp_path)
    state.db = db
    client = _make_client(state)
    put_resp = client.put(
        "/api/v1/handoff/device-prefs/pc-bedroom",
        json={
            "cast_only_mode": True,
            "youtube_target_app": "cinema",
            "dlna_target_app": "music_hub",
            "return_to_ambient_on_pause_sec": 120,
            "show_youtube_code_on_ambient": True,
            "youtube_screen_id": "scr-pc-99",
            "ignored_unknown_key": "should-drop",
        },
    )
    assert put_resp.status_code == 200
    body = put_resp.json()
    assert body["ok"] is True
    assert body["prefs"]["youtube_target_app"] == "cinema"
    assert "ignored_unknown_key" not in body["prefs"]
    get_resp = client.get("/api/v1/handoff/device-prefs/pc-bedroom")
    assert get_resp.status_code == 200
    assert get_resp.json()["youtube_screen_id"] == "scr-pc-99"
    list_resp = client.get("/api/v1/handoff/device-prefs")
    assert list_resp.status_code == 200
    assert {d["device_id"] for d in list_resp.json()["devices"]} == {"tv-living", "pc-bedroom"}
    asyncio.run(db.close())


def test_upsert_live_activity_strips_placeholder_device_name(tmp_path: Path) -> None:
    hub = _make_state(tmp_path).playback_hub
    hub._devices["pixel-10"] = {"device_id": "pixel-10", "device_name": "Pixel 10 Pro"}
    saved_known = hub.upsert_live_activity(
        {"activity_id": "media:pixel-10", "source_device_id": "pixel-10", "device_name": "Device", "title": "Song", "is_playing": True}
    )
    assert saved_known is not None
    assert saved_known["device_id"] == "pixel-10"
    assert saved_known["device_name"] == "Pixel 10 Pro"

    saved_unknown = hub.upsert_live_activity(
        {"activity_id": "media:other", "device_id": "other", "device_name": "Device", "title": "Song 2", "is_playing": True}
    )
    assert saved_unknown is not None
    assert saved_unknown["device_name"] == ""


def test_control_request_relays_key_delta_speed_and_volume_step(tmp_path: Path) -> None:
    state = _make_state(tmp_path)
    captured: list[tuple[str, dict[str, Any]]] = []

    async def _fake_broadcast(ev: str, payload: dict[str, Any]) -> int:
        captured.append((ev, payload))
        return 1

    state.playback_hub.broadcast_event = _fake_broadcast  # type: ignore[method-assign]

    async def _run() -> None:
        req = HandoffControlRequest(
            target_id="living-tv",
            protocol=HandoffProtocol.FASERF_PEER,
            action="key",
            key="DPAD_CENTER",
            delta_ms=-10000,
            speed=1.5,
            volume_step=1,
        )
        res = await state.handoff_hub.control(req)
        assert res["ok"] is True
        assert res["key"] == "DPAD_CENTER"

    asyncio.run(_run())
    assert len(captured) == 1
    ev, payload = captured[0]
    assert ev == "remote_control"
    assert payload["key"] == "DPAD_CENTER"
    assert payload["delta_ms"] == -10000
    assert payload["speed"] == 1.5
    assert payload["volume_step"] == 1
