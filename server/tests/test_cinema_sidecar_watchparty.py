# SPDX-License-Identifier: GPL-3.0-only
"""Tests for Live TV aliases, Cinema Jellyfin proxy, plugin passthrough, and Watch Party v2."""

from __future__ import annotations

from pathlib import Path
from typing import Any
from unittest.mock import AsyncMock, MagicMock, patch

from fastapi.testclient import TestClient
from server.media_hub.video_proxy_helpers import build_synthetic_dash_mpd
from server.tests.test_video_cinema_sidecar import _build_app, _mock_resp


def test_livetv_aliases_and_cinema_proxy_and_watch_party_v2(tmp_path: Path) -> None:
    app, _, events = _build_app(
        tmp_path,
        options={"jellyfin_url": "https://jf.example.org", "jellyfin_api_key": "secret-jf-key"},
    )
    client = TestClient(app)

    async def fake_jf_get(url: str, *args: Any, **kwargs: Any) -> MagicMock:
        if url.endswith("/LiveTv/Channels"):
            return _mock_resp(
                200,
                {
                    "Items": [
                        {
                            "Id": "ch1",
                            "Number": "1",
                            "Name": "ARD",
                            "CurrentProgram": {"Name": "News"},
                            "UserData": {"IsFavorite": True},
                        }
                    ]
                },
            )
        if url.endswith("/LiveTv/Programs"):
            return _mock_resp(200, {"Items": [{"Id": "p1", "ChannelId": "ch1", "Name": "News"}]})
        if url.endswith("/Library/VirtualFolders"):
            return _mock_resp(200, [{"ItemId": "lib1", "Name": "Movies", "CollectionType": "movies"}])
        if url.endswith("/Users"):
            return _mock_resp(200, [{"Id": "u_jf"}])
        if "/Items/Resume" in url:
            return _mock_resp(
                200,
                {
                    "Items": [
                        {
                            "Id": "m1",
                            "Name": "Inception",
                            "Type": "Movie",
                            "RunTimeTicks": 1000,
                            "UserData": {"PlaybackPositionTicks": 250},
                        }
                    ]
                },
            )
        if url.endswith("/Items/m1"):
            return _mock_resp(200, {"Id": "m1", "Name": "Inception", "Type": "Movie", "Genres": ["Sci-Fi"]})
        if "/AiSearch/Search" in url:
            return _mock_resp(200, {"Items": [{"Id": "m1", "Name": "Inception", "Type": "Movie"}]})
        if url.endswith("/LiveTv/Timers"):
            return _mock_resp(200, {"Items": [{"Id": "t1", "Name": "Record News"}]})
        return _mock_resp(404, {})

    async def fake_jf_post(url: str, *args: Any, **kwargs: Any) -> MagicMock:
        if "/PlaybackInfo" in url:
            return _mock_resp(
                200,
                {
                    "PlaySessionId": "ps1",
                    "MediaSources": [
                        {"SupportsDirectPlay": True, "MediaStreams": [{"Type": "Audio", "Language": "eng"}]}
                    ],
                },
            )
        if "/Sessions/Playing" in url:
            return _mock_resp(204, {})
        if url.endswith("/LiveTv/Timers"):
            return _mock_resp(200, {"Id": "t2"})
        return _mock_resp(404, {})

    async def fake_jf_request(method: str, url: str, *args: Any, **kwargs: Any) -> MagicMock:
        return _mock_resp(200, {"ok": True, "method": method, "url": url})

    with (
        patch("server.media_hub.routes_ecosystem.httpx.AsyncClient.get", new=AsyncMock(side_effect=fake_jf_get)),
        patch("server.media_hub.routes_cinema.httpx.AsyncClient.get", new=AsyncMock(side_effect=fake_jf_get)),
        patch("server.media_hub.routes_cinema.httpx.AsyncClient.post", new=AsyncMock(side_effect=fake_jf_post)),
        patch(
            "server.media_hub.routes_cinema.httpx.AsyncClient.delete", new=AsyncMock(return_value=_mock_resp(204, {}))
        ),
        patch("server.media_hub.routes_cinema.httpx.AsyncClient.request", new=AsyncMock(side_effect=fake_jf_request)),
    ):
        # Live TV aliases in routes_ecosystem
        for path in ("/api/v1/ecosystem/livetv/channels", "/api/media/livetv/channels"):
            r = client.get(path)
            assert r.status_code == 200
            assert r.json()["channels"][0]["program_title"] == "News"
            assert r.json()["channels"][0]["is_favorite"] is True
        for path in ("/api/v1/ecosystem/livetv/epg", "/api/media/livetv/epg"):
            assert client.get(path).status_code == 200

        # Cinema proxy routes
        srvs = client.get("/api/v1/cinema/servers").json()
        assert srvs["configured"] is True and "api_key" not in srvs["servers"][0]
        assert client.get("/api/v1/cinema/libraries").json()["libraries"][0]["name"] == "Movies"
        cw = client.get("/api/v1/cinema/continue-watching").json()
        assert cw["items"][0]["progress_pct"] == 25.0
        assert client.get("/api/v1/cinema/items/m1").json()["item"]["genres"] == ["Sci-Fi"]
        assert client.get("/api/v1/cinema/search?q=dreams").json()["source"] == "ai_search"
        pb = client.get("/api/v1/cinema/playback/m1").json()
        assert pb["play_session_id"] == "ps1" and len(pb["audio_streams"]) == 1
        assert (
            client.post(
                "/api/v1/cinema/playstate", json={"item_id": "m1", "action": "progress", "position_ticks": 500}
            ).status_code
            == 200
        )
        assert client.get("/api/v1/cinema/dvr/timers").json()["timers"][0]["Id"] == "t1"
        assert client.post("/api/v1/cinema/dvr/timers", json={"ProgramId": "p1"}).status_code == 200
        assert client.delete("/api/v1/cinema/dvr/timers/t1").status_code == 200

        # FaserF plugin passthrough + traversal guard
        for p in (
            "/api/v1/cinema/AiSearch/status",
            "/api/v1/cinema/StreamHub/resolve?tmdbId=1",
            "/api/v1/cinema/api/youtubePlugin/channels",
        ):
            pr = client.get(p)
            assert pr.status_code == 200 and pr.json()["ok"] is True
        assert client.get("/api/v1/cinema/AiSearch/..%2FUsers").status_code == 400

    # Watch Party v2: 6-char code, max 8 peers, atomic host transfer & leave promotion
    created = client.post(
        "/api/v1/cinema/watch-party", json={"item_id": "m1", "title": "Inception", "peer_id": "host1"}
    ).json()
    code = created["room"]["code"]
    assert len(code) == 6 and created["room"]["host_peer_id"] == "host1"

    for i in range(2, 9):
        jr = client.post(f"/api/v1/cinema/watch-party/{code}/join", json={"peer_id": f"peer{i}"})
        assert jr.status_code == 200
    assert client.post(f"/api/v1/cinema/watch-party/{code}/join", json={"peer_id": "peer9"}).status_code == 409

    # Explicit atomic transfer
    tr = client.post(
        f"/api/v1/cinema/watch-party/{code}/transfer-host", json={"peer_id": "host1", "target_peer_id": "peer2"}
    ).json()
    assert tr["room"]["host_peer_id"] == "peer2" and tr["room"]["host_epoch"] == 2

    # Host leaves -> atomic promotion to earliest remaining peer (host1)
    lv = client.post(f"/api/v1/cinema/watch-party/{code}/leave?peer_id=peer2").json()
    assert lv["closed"] is False and lv["room"]["host_peer_id"] == "host1" and lv["room"]["host_epoch"] == 3
    assert any(ev == "cinema_watch_party_updated" for ev, _ in events)
    assert build_synthetic_dash_mpd("dQw4w9WgXcQ", [], []) == ""


def test_cinema_item_detail_requires_resolved_user_id(tmp_path: Path) -> None:
    app, _, _events = _build_app(
        tmp_path,
        options={"jellyfin_url": "https://jf.example.org", "jellyfin_api_key": "secret-jf-key"},
    )
    client = TestClient(app)
    called_urls: list[str] = []

    async def fake_jf_get(url: str, *args: Any, **kwargs: Any) -> MagicMock:
        called_urls.append(url)
        if url.endswith("/Users"):
            return _mock_resp(200, [])
        return _mock_resp(200, {"Id": "m1", "Name": "ShouldNotBeCalled"})

    with patch("server.media_hub.routes_cinema.httpx.AsyncClient.get", new=AsyncMock(side_effect=fake_jf_get)):
        resp = client.get("/api/v1/cinema/items/m1")
    assert resp.status_code == 502
    assert "user id" in resp.json()["detail"].lower()
    assert called_urls == ["https://jf.example.org/Users"]
