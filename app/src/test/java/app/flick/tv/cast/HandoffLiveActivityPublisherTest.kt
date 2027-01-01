// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import de.faserf.common.FaserfRuntimeConfig
import de.faserf.designsystem.media.MediaControlKind
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.NowPlayingSource
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandoffLiveActivityPublisherTest {
    private val sampleConfig = FaserfRuntimeConfig(
        deviceId = "tv-living",
        deviceName = "Wohnzimmer TV",
        mediaHubUrl = "https://hub.example.test",
        mediaHubToken = "tok-123",
    )

    @Test
    fun activeLocalEnvelopePostsLiveActivityAndMqttOverride() = runBlocking {
        val posted = mutableListOf<JSONObject>()
        var mqttState = ""
        var mqttTitle = ""
        var mqttPkg = ""

        val pub = HandoffLiveActivityPublisher(
            configProvider = { sampleConfig },
            isTvDevice = true,
            localEnvelopeFlow = emptyFlow(),
            postLiveActivityFn = { posted += it; true },
            mqttOverridePublisher = { _, _, _, state, title, _, pkg, _, _ ->
                mqttState = state
                mqttTitle = title
                mqttPkg = pkg
                true
            },
        )
        pub.publishEnvelope(
            NowPlayingEnvelope(
                source = NowPlayingSource.SYSTEM_MEDIA,
                title = "Dune: Part Two",
                subtitle = "Jellyfin",
                packageName = "org.jellyfin.androidtv",
                appLabel = "Jellyfin",
                isPlaying = true,
                positionMs = 12_000L,
                durationMs = 600_000L,
                controlKind = MediaControlKind.MOVIE_SERIES,
            ),
        )

        assertEquals("playing", mqttState)
        assertEquals("Dune: Part Two", mqttTitle)
        assertEquals("org.jellyfin.androidtv", mqttPkg)
        assertEquals(1, posted.size)
        val payload = posted.single()
        assertEquals("playing", payload.optString("state"))
        assertTrue(payload.optBoolean("active"))
        assertTrue(payload.optBoolean("is_playing"))
        assertEquals("tv", payload.optString("device_type"))
        assertEquals("media:tv-living", payload.optString("activity_id"))
    }

    @Test
    fun inactiveLocalEnvelopePostsIdleClear() = runBlocking {
        val posted = mutableListOf<JSONObject>()
        var mqttState = ""
        var mqttTitle = "stale"

        val pub = HandoffLiveActivityPublisher(
            configProvider = { sampleConfig },
            isTvDevice = true,
            localEnvelopeFlow = emptyFlow(),
            postLiveActivityFn = { posted += it; true },
            mqttOverridePublisher = { _, _, _, state, title, _, _, _, _ ->
                mqttState = state
                mqttTitle = title
                true
            },
        )
        pub.publishEnvelope(NowPlayingEnvelope.Empty)

        assertEquals("idle", mqttState)
        assertEquals("", mqttTitle)
        assertEquals(1, posted.size)
        val payload = posted.single()
        assertEquals("idle", payload.optString("state"))
        assertFalse(payload.optBoolean("active"))
        assertFalse(payload.optBoolean("is_playing"))
    }

    @Test
    fun remoteDeviceEnvelopeIsIgnoredWithoutEcho() = runBlocking {
        val posted = mutableListOf<JSONObject>()
        var mqttCalled = false

        val pub = HandoffLiveActivityPublisher(
            configProvider = { sampleConfig },
            isTvDevice = false,
            localEnvelopeFlow = emptyFlow(),
            postLiveActivityFn = { posted += it; true },
            mqttOverridePublisher = { _, _, _, _, _, _, _, _, _ ->
                mqttCalled = true
                true
            },
        )
        pub.publishEnvelope(
            NowPlayingEnvelope(
                source = NowPlayingSource.REMOTE_DEVICE,
                title = "Other TV Show",
                isPlaying = true,
            ),
        )

        assertFalse(mqttCalled)
        assertTrue(posted.isEmpty())
    }

    @Test
    fun fallsBackToHermesHubUrlAndTokenWhenMediaHubBlank() = runBlocking {
        val posted = mutableListOf<JSONObject>()
        val cfg = FaserfRuntimeConfig(
            deviceId = "tv-living",
            deviceName = "Wohnzimmer TV",
            mediaHubUrl = "",
            mediaHubToken = "",
            hermesHubUrl = "https://hermes.example.test",
            hermesToken = "hermes-tok-1",
        )
        val pub = HandoffLiveActivityPublisher(
            configProvider = { cfg },
            isTvDevice = true,
            localEnvelopeFlow = emptyFlow(),
            postLiveActivityFn = { posted += it; true },
            mqttOverridePublisher = { _, _, _, _, _, _, _, _, _ -> true },
        )
        pub.publishEnvelope(
            NowPlayingEnvelope(
                source = NowPlayingSource.SYSTEM_MEDIA,
                title = "KonoSuba",
                packageName = "com.edde746.player",
                appLabel = "CinemaClient",
                isPlaying = true,
                controlKind = MediaControlKind.MOVIE_SERIES,
            ),
        )
        assertEquals(1, posted.size)
        assertEquals("video_cinema", posted.single().optString("kind"))
        assertEquals("CinemaClient", posted.single().optString("app_label"))
    }
}
