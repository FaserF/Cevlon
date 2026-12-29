// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import app.flick.tv.cast.HandoffDirection
import app.flick.tv.cast.HandoffMediaBridger
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.HandoffDeviceCategory
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.designsystem.media.MediaControlKind
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.NowPlayingSource
import de.faserf.designsystem.media.TargetDeviceKind
import de.faserf.hamqtt.PeerDeviceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteMediaSessionAndHandoffBridgerTest {
    @Test
    fun autoSurfacesActiveTvWhenPhoneIdleAndRespectsExplicitSelection() {
        val tvPeer = PeerDeviceState(
            deviceId = "tv-living",
            deviceName = "Wohnzimmer TV",
            role = "tv",
            inputFocused = false,
            inputHint = "",
            mediaState = "playing",
            mediaTitle = "Some Video",
            mediaArtist = "Creator",
            mediaPackage = "org.smarttube.stable",
            isMusic = false,
            updatedAtMs = 1_000L,
        )
        val targets = RemoteMediaSessionRepository.buildAllTargets(
            localRaw = NowPlayingEnvelope.Empty,
            remotePeers = mapOf("tv-living" to tvPeer),
            liveActivities = emptyList(),
            localDeviceId = "pixel-10",
            localDeviceName = "Pixel",
        )
        assertEquals(1, targets.size)
        val selected = RemoteMediaSessionRepository.selectActiveEnvelope(targets, null)
        assertEquals(TargetDeviceKind.TV, selected.targetDeviceKind)
        assertEquals(MediaControlKind.VIDEO_YT, selected.controlKind)
        assertEquals("SmartTube", selected.appLabel)

        val localPlaying = NowPlayingEnvelope(
            source = NowPlayingSource.MUSIC,
            title = "Local Song",
            isPlaying = true,
            sessionFingerprint = "music:1",
        )
        val both = RemoteMediaSessionRepository.buildAllTargets(
            localRaw = localPlaying,
            remotePeers = mapOf("tv-living" to tvPeer),
            liveActivities = emptyList(),
            localDeviceId = "pixel-10",
            localDeviceName = "Pixel",
        )
        assertEquals(2, both.size)
        assertEquals(TargetDeviceKind.LOCAL, RemoteMediaSessionRepository.selectActiveEnvelope(both, null).targetDeviceKind)
        assertEquals("tv-living", RemoteMediaSessionRepository.selectActiveEnvelope(both, "tv-living").targetDeviceId)
    }

    @Test
    fun handoffBridgerMapsThirdPartyAppsAndComputesSuggestions() {
        val cinemaEnv = NowPlayingEnvelope(
            source = NowPlayingSource.REMOTE_DEVICE,
            title = "Dune",
            packageName = "org.jellyfin.androidtv",
            isPlaying = true,
            targetDeviceId = "tv-living",
            targetDeviceName = "Wohnzimmer TV",
            targetDeviceKind = TargetDeviceKind.TV,
            controlKind = MediaControlKind.MOVIE_SERIES,
            sessionFingerprint = "peer:tv-living:Dune",
        )
        val payload = HandoffMediaBridger.buildPayloadFromEnvelope(cinemaEnv, "tv-living", "Wohnzimmer TV")
        assertEquals(HandoffContentKind.CINEMA_VIDEO, payload.kind)
        assertTrue(payload.pauseSourceOnSuccess)

        val pullSug = HandoffMediaBridger.computeProactiveSuggestion(
            localEnv = NowPlayingEnvelope.Empty,
            remoteEnv = cinemaEnv,
            targets = emptyList(),
            liveActivities = emptyList(),
            localDeviceId = "pixel-10",
            localDeviceName = "Pixel",
            isTvLocal = false,
            dismissedIds = emptySet(),
        )
        assertNotNull(pullSug)
        assertEquals(HandoffDirection.PULL, pullSug!!.direction)

        val localMusic = NowPlayingEnvelope(
            source = NowPlayingSource.MUSIC,
            title = "Song A",
            isPlaying = true,
            controlKind = MediaControlKind.MUSIC,
            sessionFingerprint = "music:a",
        )
        val tvTarget = HandoffTarget(
            id = "tv-living",
            name = "Wohnzimmer TV",
            protocol = HandoffProtocol.FASERF_PEER,
            category = HandoffDeviceCategory.TV_DISPLAY,
            supportsAudio = true,
            supportsVideo = true,
        )
        val pushSug = HandoffMediaBridger.computeProactiveSuggestion(
            localEnv = localMusic,
            remoteEnv = null,
            targets = listOf(tvTarget),
            liveActivities = emptyList(),
            localDeviceId = "pixel-10",
            localDeviceName = "Pixel",
            isTvLocal = false,
            dismissedIds = emptySet(),
        )
        assertNotNull(pushSug)
        assertEquals(HandoffDirection.PUSH, pushSug!!.direction)
    }
}
