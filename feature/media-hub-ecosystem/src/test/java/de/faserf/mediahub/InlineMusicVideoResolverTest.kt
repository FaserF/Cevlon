// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub

import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.extractYouTubeVideoId
import de.faserf.mediahub.controller.isDirectVideoStreamUrl
import de.faserf.mediahub.controller.isEligibleForInlineVideo
import de.faserf.mediahub.controller.parseInnerTubeSearchVideoId
import de.faserf.mediahub.controller.parseInnerTubeVideoStream
import de.faserf.mediahub.controller.parseResolvedVideoStream
import de.faserf.mediahub.controller.pickBestSearchVideoId
import de.faserf.mediahub.controller.resolveHubVideoUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineMusicVideoResolverTest {
    @Test
    fun extractsYouTubeIdsFromRawAndUrls() {
        assertEquals("dQw4w9WgXcQ", extractYouTubeVideoId("dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", extractYouTubeVideoId("yt:dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", extractYouTubeVideoId("t1", "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=RD1"))
        assertEquals("dQw4w9WgXcQ", extractYouTubeVideoId("t1", "https://youtu.be/dQw4w9WgXcQ"))
        assertNull(extractYouTubeVideoId("spotify:track:12345", ""))
    }

    @Test
    fun rejectsLiveRadioAndDetectsDirectVideoUrls() {
        assertFalse(isEligibleForInlineVideo(PlaybackTrack(id = "r1", source = "radio", title = "FM")))
        assertTrue(isEligibleForInlineVideo(PlaybackTrack(id = "yt:dQw4w9WgXcQ", source = "youtube_music", title = "Song")))
        assertTrue(isDirectVideoStreamUrl("https://cdn.example/clip.mp4?token=1"))
        assertTrue(isDirectVideoStreamUrl("https://cdn.example/master.m3u8"))
        assertFalse(isDirectVideoStreamUrl("https://cdn.example/track.mp3"))
    }

    @Test
    fun expandsRelativeRecommendedStreamUrlWithBearerAuth() {
        val resolved = resolveHubVideoUrl(
            recommendedOrRaw = "/api/v1/video/proxy?url=https%3A%2F%2Fexample.com%2Fv.mp4",
            mediaHubUrl = "https://hub.example/",
            mediaHubToken = "tok-123",
        )
        assertNotNull(resolved)
        assertEquals("https://hub.example/api/v1/video/proxy?url=https%3A%2F%2Fexample.com%2Fv.mp4", resolved!!.first)
        assertEquals("Bearer tok-123", resolved.second["Authorization"])
    }

    @Test
    fun prefersRecommendedStreamUrlOverIpBoundStreamUrl() {
        val json = """
            {
              "stream_url": "https://rr1---sn.googlevideo.com/videoplayback?ip=1.2.3.4",
              "recommended_stream_url": "/api/v1/video/proxy?url=https%3A%2F%2Frr1.googlevideo.com%2Fabc",
              "headers": {"User-Agent": "TestAgent"}
            }
        """.trimIndent()
        val parsed = parseResolvedVideoStream(json, "https://hub.example", "tok-9")
        assertNotNull(parsed)
        assertEquals("https://hub.example/api/v1/video/proxy?url=https%3A%2F%2Frr1.googlevideo.com%2Fabc", parsed!!.first)
        assertEquals("Bearer tok-9", parsed.second["Authorization"])
        assertEquals("TestAgent", parsed.second["User-Agent"])
    }

    @Test
    fun picksClosestDurationMatchFromSearchResults() {
        val json = """
            {
              "items": [
                {"video_id": "aaaaaaaaaaa", "duration_ms": 600000},
                {"video_id": "bbbbbbbbbbb", "duration_ms": 212000}
              ]
            }
        """.trimIndent()
        assertEquals("bbbbbbbbbbb", pickBestSearchVideoId(json, 210_000L))
    }

    @Test
    fun acceptsVideoOnlyPipedStreamForMutedInlinePlayback() {
        val json = """
            {
              "audioStreams": [{"url": "https://cdn.example/a.m4a", "mimeType": "audio/mp4"}],
              "videoStreams": [{"url": "https://cdn.example/720p.mp4", "mimeType": "video/mp4", "videoOnly": true}]
            }
        """.trimIndent()
        val parsed = parseResolvedVideoStream(json, "", "")
        assertNotNull(parsed)
        assertEquals("https://cdn.example/720p.mp4", parsed!!.first)
    }

    @Test
    fun innerTubePrefers720pAvc1Over1080pAv01AndAudio() {
        val json = """
            {
              "playabilityStatus": {"status": "OK"},
              "streamingData": {
                "adaptiveFormats": [
                  {"url": "https://cdn.example/audio.m4a", "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": 128000},
                  {"url": "https://cdn.example/1080-av01.mp4", "mimeType": "video/mp4; codecs=\"av01.0.08M.08\"", "height": 1080, "bitrate": 2500000},
                  {"url": "https://cdn.example/720-vp9.webm", "mimeType": "video/webm; codecs=\"vp9\"", "height": 720, "bitrate": 1500000},
                  {"url": "https://cdn.example/720-avc1.mp4", "mimeType": "video/mp4; codecs=\"avc1.64001f\"", "height": 720, "bitrate": 1200000}
                ]
              }
            }
        """.trimIndent()
        val parsed = parseInnerTubeVideoStream(json, "TestUA/1.0", maxHeight = 720)
        assertNotNull(parsed)
        assertEquals("https://cdn.example/720-avc1.mp4", parsed!!.first)
        assertEquals("TestUA/1.0", parsed.second["User-Agent"])
    }

    @Test
    fun innerTubeFallsBackToHlsAndRejectsLoginRequired() {
        val hlsJson = """
            {
              "playabilityStatus": {"status": "OK"},
              "streamingData": {"hlsManifestUrl": "https://cdn.example/live/index.m3u8"}
            }
        """.trimIndent()
        val hls = parseInnerTubeVideoStream(hlsJson, "TestUA/2.0", maxHeight = 720)
        assertNotNull(hls)
        assertEquals("https://cdn.example/live/index.m3u8", hls!!.first)

        val blockedJson = """
            {
              "playabilityStatus": {"status": "LOGIN_REQUIRED"},
              "streamingData": {"hlsManifestUrl": "https://cdn.example/live/index.m3u8"}
            }
        """.trimIndent()
        assertNull(parseInnerTubeVideoStream(blockedJson, "TestUA/2.0", maxHeight = 720))
    }

    @Test
    fun innerTubeSearchPicksClosestDurationVideoRenderer() {
        val json = """
            {
              "contents": {
                "twoColumnSearchResultsRenderer": {
                  "primaryContents": {
                    "sectionListRenderer": {
                      "contents": [
                        {"videoRenderer": {"videoId": "11111111111", "lengthText": {"simpleText": "10:00"}}},
                        {"videoRenderer": {"videoId": "22222222222", "lengthText": {"simpleText": "3:32"}}},
                        {"videoRenderer": {"videoId": "33333333333", "lengthText": {"simpleText": "1:02:10"}}}
                      ]
                    }
                  }
                }
              }
            }
        """.trimIndent()
        assertEquals("22222222222", parseInnerTubeSearchVideoId(json, 210_000L))
        assertEquals("33333333333", parseInnerTubeSearchVideoId(json, 3_730_000L))
        assertEquals("11111111111", parseInnerTubeSearchVideoId(json, 0L))
    }
}
