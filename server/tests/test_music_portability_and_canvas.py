# SPDX-License-Identifier: GPL-3.0-only
"""Tests for playlist portability (CSV/JSON/M3U/merge), Canvas lookup cache, podcast policy, and matcher."""

from __future__ import annotations

import asyncio
from types import SimpleNamespace

from server.media_hub import title_matcher
from server.media_hub.playlist_portability import (
    UTF8_BOM,
    export_exportify_csv,
    export_m3u,
    export_playlist_json,
    parse_exportify_csv,
    parse_m3u,
    parse_playlist_json,
    plan_playlist_merge,
)
from server.media_hub.podcast_download_policy import (
    MIN_EPISODE_BYTES,
    build_podcast_download_policy_router,
    is_clear_audio_content_type,
    is_drm_indicator,
    matches_audio_magic,
    validate_clear_stream_url,
)
from server.media_hub.routes_music_canvas import (
    HIT_TTL_SEC,
    MISS_TTL_SEC,
    CanvasLookupCache,
    build_music_canvas_router,
)
from server.media_hub.routes_music_portability import build_music_portability_router


def test_exportify_csv_roundtrip_bom_quotes_commas_semicolons() -> None:
    tracks = [
        {
            "uri": "track:1",
            "title": 'Hello, "World"',
            "album": "Line1\nLine2",
            "artists": ["Alice", "Bob"],
            "duration_ms": 215000,
            "explicit": True,
        }
    ]
    csv_text = export_exportify_csv(tracks)
    assert csv_text.startswith(UTF8_BOM)
    parsed = parse_exportify_csv(csv_text)
    assert len(parsed) == 1
    assert parsed[0]["uri"] == "track:1"
    assert parsed[0]["title"] == 'Hello, "World"'
    assert parsed[0]["album"] == "Line1\nLine2"
    assert parsed[0]["artists"] == ["Alice", "Bob"]
    assert parsed[0]["artist"] == "Alice, Bob"
    assert parsed[0]["duration_ms"] == 215000
    assert parsed[0]["explicit"] is True


def test_json_and_m3u_roundtrip() -> None:
    tracks = [{"id": "https://example.org/a.mp3", "title": "Track A", "artist": "Artist A", "duration_s": 180}]
    exported = export_playlist_json("Road Trip", tracks)
    name, decoded = parse_playlist_json(exported)
    assert name == "Road Trip"
    assert decoded[0]["title"] == "Track A"
    assert decoded[0]["duration_ms"] == 180000

    m3u = export_m3u(tracks)
    parsed_m3u = parse_m3u(m3u)
    assert parsed_m3u[0]["artist"] == "Artist A"
    assert parsed_m3u[0]["title"] == "Track A"


def test_playlist_merge_plan_duplicates() -> None:
    plan = plan_playlist_merge(["a", "b"], ["b", "c", "d"])
    assert plan["all"] == ["b", "c", "d"]
    assert plan["fresh"] == ["c", "d"]
    assert plan["duplicate_count"] == 1
    assert plan["has_duplicates"] is True
    assert plan["some_duplicate"] is True
    assert plan["all_duplicate"] is False

    all_dup = plan_playlist_merge(["a"], ["a"])
    assert all_dup["all_duplicate"] is True
    assert all_dup["some_duplicate"] is False


def test_podcast_download_policy_magic_bytes_and_drm() -> None:
    assert MIN_EPISODE_BYTES == 100_000
    assert is_clear_audio_content_type("audio/mpeg; charset=binary") is True
    assert is_clear_audio_content_type("text/html; charset=utf-8") is False
    assert is_clear_audio_content_type("application/dash+xml") is False
    assert matches_audio_magic(b"ID3\x04\x00\x00") is True
    assert matches_audio_magic(b"\xff\xfb\x90\x00") is True
    assert matches_audio_magic(b"\x00\x00\x00\x18ftypM4A ") is True
    assert matches_audio_magic(b"OggS\x00\x02") is True
    assert matches_audio_magic(b"RIFF\x00\x00\x00\x00WAVE") is True
    assert matches_audio_magic(b"fLaC\x00\x00\x00\x22") is True
    assert matches_audio_magic(b"<html>bad") is False

    assert is_drm_indicator("https://cdn.example.org/ep.mpd") is True
    assert validate_clear_stream_url("http://cdn.example.org/ep.mp3") == (False, "https_required")
    assert validate_clear_stream_url("https://cdn.example.org/widevine/ep.mp3") == (False, "drm_or_protected_stream")
    assert validate_clear_stream_url("https://cdn.example.org/ep.mp3") == (True, "ok")


def test_title_matcher_word_boundaries_no_false_rejects() -> None:
    for word in ("Alive", "Oliver", "Believe", "Discover", "Recover"):
        verdict = title_matcher.evaluate(word, "Artist", 200, word, "Artist", 200)
        assert verdict.accepted is True, f"Unexpectedly rejected {word}: {verdict}"
        assert title_matcher.detect_version_tags(word) == set()

    remastered = title_matcher.evaluate("Bohemian Rhapsody - Remastered 2011", "Queen", 354, "Bohemian Rhapsody", "Queen", 355)
    assert remastered.accepted is True

    cover = title_matcher.evaluate("Yesterday", "Beatles", 125, "Yesterday (Cover)", "Beatles", 125)
    assert cover.accepted is False
    assert cover.reason == "version_tag_mismatch"

    assert title_matcher.uploader_has_version_mismatch("Artist", "Artist Karaoke") is True
    assert title_matcher.uploader_has_version_mismatch("Artist", "Oliver Music") is False


def test_canvas_cache_ttls_and_router_registered() -> None:
    cache = CanvasLookupCache(max_entries=2)
    cache.put("hit", {"found": True, "canvas_url": "https://cdn.example.org/c.mp4"}, now=100.0)
    cache.put("miss", {"found": False, "canvas_url": ""}, now=100.0)
    assert cache.get("hit", now=100.0 + HIT_TTL_SEC - 1) is not None
    assert cache.get("hit", now=100.0 + HIT_TTL_SEC) is None
    assert cache.get("miss", now=100.0 + MISS_TTL_SEC - 1) is not None
    assert cache.get("miss", now=100.0 + MISS_TTL_SEC) is None

    dummy_state = SimpleNamespace(extensions=SimpleNamespace(extensions={}))
    router = build_music_canvas_router(dummy_state, lambda: None)
    endpoint = next(r.endpoint for r in router.routes if getattr(r, "path", "") == "/api/v1/music/canvas")
    res = asyncio.run(endpoint(track_id="t1", title="Song", artist="Artist", provider="test"))
    assert res["found"] is False
    assert res["cached"] is False
    res2 = asyncio.run(endpoint(track_id="t1", title="Song", artist="Artist", provider="test"))
    assert res2["cached"] is True

    routers = (
        build_music_portability_router(dummy_state, lambda: None),
        build_music_canvas_router(dummy_state, lambda: None),
        build_podcast_download_policy_router(lambda: None),
    )
    flat = {getattr(r, "path", "") for router in routers for r in router.routes}
    for expected in (
        "/api/v1/playlists/csv/export",
        "/api/v1/playlists/csv/import",
        "/api/v1/playlists/json/export",
        "/api/v1/playlists/json/import",
        "/api/v1/playlists/merge/plan",
        "/api/v1/music/canvas",
        "/api/v1/podcasts/download-info",
    ):
        assert expected in flat, f"Missing route {expected}"
