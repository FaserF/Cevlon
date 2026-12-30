# SPDX-License-Identifier: GPL-3.0-only
"""Tests for Wave 5 server extensions: Replay poster stats, podcast completion & lyrics provider preference."""

from __future__ import annotations

import asyncio
from pathlib import Path

from fastapi import FastAPI
from fastapi.testclient import TestClient
from server.media_hub import lyrics_aggregator
from server.media_hub.listening_stats import ListeningStatsService
from server.media_hub.routes_podcasts import build_podcasts_router


def test_listening_stats_replay_poster_and_peak_hour(tmp_path: Path) -> None:
    svc = ListeningStatsService(data_dir=tmp_path)
    svc.record(track_id="t1", title="Midnight Run", artist="Synthwave", listened_sec=210.0, played_at=1_700_000_000.0)
    svc.record(track_id="t1", title="Midnight Run", artist="Synthwave", listened_sec=210.0, played_at=1_700_000_120.0)
    svc.record(track_id="t2", title="Coastline", artist="Pulse", listened_sec=180.0, played_at=1_700_000_240.0)

    summary = svc.summary("all_time")
    assert summary["play_count"] == 3
    assert summary["total_minutes"] == 10.0
    assert summary["peak_hour"] is not None
    poster = summary["replay_poster"]
    assert poster["total_minutes"] == 10
    assert poster["total_plays"] == 3
    assert poster["top_tracks"][0] == "Midnight Run — Synthwave"
    assert poster["top_artists"][0] == "Synthwave"


def test_podcast_progress_97_percent_threshold_and_dai_guard(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("DATA_DIR", str(tmp_path))
    app = FastAPI()
    app.include_router(build_podcasts_router(lambda: {"user": "tester"}))
    client = TestClient(app)

    r96 = client.post("/api/v1/podcasts/progress", json={"episode_id": "ep1", "position_ms": 960, "duration_ms": 1000})
    assert r96.status_code == 200
    assert r96.json()["completed"] is False

    r97 = client.post("/api/v1/podcasts/progress", json={"episode_id": "ep1", "position_ms": 970, "duration_ms": 1000})
    assert r97.status_code == 200
    assert r97.json()["completed"] is True

    bad_dai = client.post(
        "/api/v1/podcasts/dai/detect",
        json={"episode_a_url": "http://127.0.0.1/a.mp3", "episode_b_url": "https://example.com/b.mp3"},
    )
    assert bad_dai.status_code == 400


def test_lyrics_aggregator_preferred_provider(monkeypatch) -> None:
    async def fake_lrclib(title: str, artist: str, duration_s: float):
        return {"lines": [{"start_ms": 0, "end_ms": 1000, "original": "from lrclib"}]}

    async def fake_netease(title: str, artist: str):
        return {"lines": [{"start_ms": 0, "end_ms": 1000, "original": "from netease"}]}

    monkeypatch.setattr(lyrics_aggregator, "lrclib_fetch", fake_lrclib)
    monkeypatch.setattr(lyrics_aggregator, "netease_fetch", fake_netease)

    bundle = asyncio.run(
        lyrics_aggregator.fetch_and_select_lyrics(
            track_id="t1", title="Test", artist="Art", preferred_provider="netease"
        )
    )
    assert bundle.provider == "netease"
    assert bundle.lines[0].original == "from netease"
