# SPDX-License-Identifier: GPL-3.0-only
"""Tests for expanded InnerTube fallback extraction & suggestions."""

from __future__ import annotations

import httpx
import pytest
from server.media_hub.video_innertube_fallback import (
    _extract_captions,
    _extract_storyboard_spec,
    fetch_youtube_suggestions,
    resolve_video_innertube,
)


def test_extract_captions_and_storyboard() -> None:
    payload = {
        "captions": {
            "playerCaptionsTracklistRenderer": {
                "captionTracks": [
                    {
                        "baseUrl": "https://example.invalid/timedtext?v=abc",
                        "languageCode": "en",
                        "name": {"simpleText": "English (auto)"},
                        "kind": "asr",
                    },
                    {"baseUrl": "invalid", "languageCode": "xx"},
                ]
            }
        },
        "storyboards": {"playerStoryboardSpecRenderer": {"spec": "https://example.invalid/sb|$L"}},
    }
    caps = _extract_captions(payload)
    assert len(caps) == 1
    assert caps[0]["lang"] == "en"
    assert caps[0]["is_auto"] is True
    assert _extract_storyboard_spec(payload) == "https://example.invalid/sb|$L"


@pytest.mark.asyncio
async def test_innertube_falls_back_through_ladder() -> None:
    seen_clients: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        if "visitor_id" in str(request.url):
            return httpx.Response(200, json={"responseContext": {"visitorData": "v1"}})
        import json
        body = json.loads(request.content)
        cname = body["context"]["client"]["clientName"]
        seen_clients.append(cname)
        if cname == "VISIONOS":
            return httpx.Response(200, json={"playabilityStatus": {"status": "UNPLAYABLE"}})
        return httpx.Response(
            200,
            json={
                "playabilityStatus": {"status": "OK"},
                "streamingData": {
                    "formats": [
                        {
                            "url": "https://example.invalid/video.mp4",
                            "mimeType": "video/mp4; codecs=avc1",
                            "height": 720,
                            "width": 1280,
                            "audioQuality": "AUDIO_QUALITY_MEDIUM",
                            "bitrate": 1200000,
                            "itag": 22,
                        }
                    ]
                },
                "videoDetails": {
                    "title": "Fallback OK",
                    "author": "Tester",
                    "channelId": "UC123",
                    "lengthSeconds": "120",
                    "shortDescription": "Demo desc",
                },
                "captions": {
                    "playerCaptionsTracklistRenderer": {
                        "captionTracks": [{"baseUrl": "https://example.invalid/sub.vtt", "languageCode": "de", "name": {"simpleText": "Deutsch"}}]
                    }
                },
                "storyboards": {"playerStoryboardSpecRenderer": {"spec": "https://example.invalid/sb"}},
            },
        )

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        res = await resolve_video_innertube("dQw4w9WgXcQ", client=client)
    assert res is not None
    assert seen_clients[:2] == ["VISIONOS", "TVHTML5_SIMPLY_EMBEDDED_PLAYER"]
    assert res["source"] == "innertube_tvhtml5_simply_embedded_player"
    assert res["description"] == "Demo desc"
    assert res["storyboard_spec"] == "https://example.invalid/sb"
    assert res["subtitles"][0]["lang"] == "de"


@pytest.mark.asyncio
async def test_fetch_youtube_suggestions_parses_jsonp() -> None:
    def handler(_: httpx.Request) -> httpx.Response:
        return httpx.Response(200, text='window.google.ac.h(["rust",[["rust tutorial",0],["rust async",0]]])')

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        items = await fetch_youtube_suggestions("rust", client=client)
    assert items == ["rust tutorial", "rust async"]
