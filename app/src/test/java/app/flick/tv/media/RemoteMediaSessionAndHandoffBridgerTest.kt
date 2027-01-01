// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import app.flick.tv.cast.HandoffDirection
import app.flick.tv.cast.HandoffMediaBridger
import app.flick.tv.cast.ServerHandoffEvent
import app.flick.tv.cast.ServerHandoffJsonParser
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.HandoffDeviceCategory
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.handoff.LiveActivityRecord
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
            updatedAtMs = System.currentTimeMillis(),
        )
        val targets = RemoteMediaSessionRepository.buildAllTargets(
            localRaw = NowPlayingEnvelope.Empty,
            remotePeers = mapOf("tv-living" to tvPeer),
            liveActivities = emptyList(),
            localDeviceId = "pixel-10",
            localDeviceName = "Pixel",
            nowMs = 1_500L,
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
            nowMs = 1_500L,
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

    @Test
    fun handoffBridgerMapsThirdPartyCinemaAndPrefersCleanSubtitleOverSceneFilename() {
        val cinemaEnv = NowPlayingEnvelope(
            source = NowPlayingSource.SYSTEM_MEDIA,
            title = "KonoSuba.Gods.Blessing.On.This.Wonderful.World.S01E06.v2.1080p.BluRay.Dual-Audio.Opus.2.0.x265-YURASUKA",
            subtitle = "KonoSuba – God’s blessing on this wonderful world!! • S1 E6 · CinemaClient",
            packageName = "com.edde746.player",
            appLabel = "CinemaClient",
            isPlaying = true,
            controlKind = MediaControlKind.MOVIE_SERIES,
            sessionFingerprint = "sys:cinema:konosuba",
        )
        val payload = HandoffMediaBridger.buildPayloadFromEnvelope(cinemaEnv, "tv-living", "Wohnzimmer TV")
        assertEquals(HandoffContentKind.CINEMA_VIDEO, payload.kind)
        assertEquals("KonoSuba – God’s blessing on this wonderful world!! • S1 E6", HandoffMediaBridger.resolveThirdPartyBridgeQuery(payload))
        val pulled = app.flick.tv.media.MusicHandoffResumeHelper.exportFromLocalEnvelope(cinemaEnv, "tv-living", "Wohnzimmer TV")
        assertNotNull(pulled)
        assertEquals(HandoffContentKind.CINEMA_VIDEO, pulled!!.kind)
        assertEquals("tv-living", pulled.pullFromDeviceId)
    }

    @Test
    fun suppressesSelfEchoLiveActivityWithGenericDeviceName() {
        val localMusic = NowPlayingEnvelope(
            source = NowPlayingSource.MUSIC,
            title = "On & On (feat. Daniel Levi)",
            packageName = "de.fabiseitz.launcher",
            isPlaying = true,
            sessionFingerprint = "music:on-and-on",
        )
        val echo = LiveActivityRecord(
            activityId = "media:other-id",
            deviceId = "other-id",
            deviceName = "Device",
            kind = HandoffContentKind.MUSIC_AUDIO,
            title = "On & On (feat. Daniel Levi)",
            appId = "de.fabiseitz.launcher",
            deviceType = "phone",
            isPlaying = true,
            active = true,
            updatedAtMs = System.currentTimeMillis(),
        )
        val blankUnknownEcho = echo.copy(activityId = "media:unknown", deviceId = "unknown", deviceType = "")
        val targets = RemoteMediaSessionRepository.buildAllTargets(
            localRaw = localMusic,
            remotePeers = emptyMap(),
            liveActivities = listOf(echo, blankUnknownEcho),
            localDeviceId = "pixel-10",
            localDeviceName = "Pixel 10 Pro",
            localModel = "Pixel 10 Pro",
        )
        assertEquals(1, targets.size)
        assertEquals(TargetDeviceKind.LOCAL, targets.first().targetDeviceKind)
    }

    @Test
    fun includesIdleTvAndHaTargetsWhileKeepingLocalActiveSelected() {
        val localMusic = NowPlayingEnvelope(
            source = NowPlayingSource.MUSIC,
            title = "Local Track",
            isPlaying = true,
            sessionFingerprint = "music:local",
        )
        val tvTarget = HandoffTarget(
            id = "tv-cast-1",
            name = "Living Room TV",
            protocol = HandoffProtocol.GOOGLE_CAST,
            category = HandoffDeviceCategory.TV_DISPLAY,
            supportsAudio = true,
            supportsVideo = true,
            isOnline = true,
        )
        val haTarget = HandoffTarget(
            id = "media_player.addon_player",
            name = "HA Media Addon",
            protocol = HandoffProtocol.HOME_ASSISTANT,
            category = HandoffDeviceCategory.SPEAKER,
            supportsAudio = true,
            supportsVideo = false,
            haEntityId = "media_player.addon_player",
            isOnline = true,
        )
        val targets = RemoteMediaSessionRepository.buildAllTargets(
            localRaw = localMusic,
            remotePeers = emptyMap(),
            liveActivities = emptyList(),
            localDeviceId = "pixel-10",
            localDeviceName = "Pixel 10 Pro",
            handoffTargets = listOf(tvTarget, haTarget),
            pairedTvDeviceId = "paired-tv-99",
            localModel = "Pixel 10 Pro",
        )
        val ids = targets.map { it.targetDeviceId }.toSet()
        assertTrue("pixel-10" in ids)
        assertTrue("tv-cast-1" in ids)
        assertTrue("media_player.addon_player" in ids)
        assertTrue("paired-tv-99" in ids)
        assertEquals(TargetDeviceKind.LOCAL, RemoteMediaSessionRepository.selectActiveEnvelope(targets, null).targetDeviceKind)
        assertEquals("media_player.addon_player", RemoteMediaSessionRepository.selectActiveEnvelope(targets, "media_player.addon_player").targetDeviceId)
    }

    @Test
    fun hidesIdleRemoteTargetsWhenNothingPlayingAndNoExplicitTargetSelected() {
        val tvTarget = HandoffTarget(
            id = "tv-cast-1",
            name = "Living Room TV",
            protocol = HandoffProtocol.GOOGLE_CAST,
            category = HandoffDeviceCategory.TV_DISPLAY,
            supportsAudio = true,
            supportsVideo = true,
            isOnline = true,
        )
        val targets = RemoteMediaSessionRepository.buildAllTargets(
            localRaw = NowPlayingEnvelope.Empty,
            remotePeers = emptyMap(),
            liveActivities = emptyList(),
            localDeviceId = "pixel-10",
            localDeviceName = "Pixel 10 Pro",
            handoffTargets = listOf(tvTarget),
            pairedTvDeviceId = "paired-tv-99",
            localModel = "Pixel 10 Pro",
        )
        assertTrue(targets.any { it.targetDeviceId == "tv-cast-1" })
        assertTrue(targets.any { it.targetDeviceId == "paired-tv-99" })
        val selected = RemoteMediaSessionRepository.selectActiveEnvelope(targets, null)
        assertEquals(NowPlayingEnvelope.Empty, selected)
        assertTrue(!selected.isActive)
    }

    @Test
    fun parsesRemoteControlWsEventWithActionAndKey() {
        val json = """{"type":"remote_control","data":{"target_device":"tv-1","action":"key","key":"DPAD_CENTER","delta_ms":10000,"speed":1.25,"volume_step":1}}"""
        val ev = ServerHandoffJsonParser.parseWsEvent(json) as? ServerHandoffEvent.RemoteControlReceived
        assertNotNull(ev)
        assertEquals("tv-1", ev!!.targetDeviceId)
        assertEquals("key", ev.action)
        assertEquals("DPAD_CENTER", ev.key)
        assertEquals(10_000L, ev.deltaMs)
        assertEquals(1.25f, ev.speed!!, 0.001f)
        assertEquals(1, ev.volumeStep)
    }

    @Test
    fun excludesWhatsAppAndTelegramVoiceMessagesFromRemotePeersAndLiveActivities() {
        val now = 10_000L
        val waPeer = PeerDeviceState(
            deviceId = "phone-2",
            deviceName = "Tablet",
            role = "phone",
            inputFocused = false,
            inputHint = "",
            mediaState = "playing",
            mediaTitle = "Voice message",
            mediaArtist = "Max",
            mediaPackage = "com.whatsapp",
            isMusic = false,
            updatedAtMs = now,
        )
        val tgLa = LiveActivityRecord(
            activityId = "tg-voice-1",
            deviceId = "tv-2",
            deviceName = "Guest TV",
            deviceType = "tv",
            kind = HandoffContentKind.MUSIC_AUDIO,
            appId = "org.telegram.messenger",
            title = "Max Mustermann",
            subtitle = "Heute um 14:23",
            isPlaying = true,
            active = true,
            updatedAtMs = now,
        )
        val targets = RemoteMediaSessionRepository.buildAllTargets(
            localRaw = NowPlayingEnvelope.Empty,
            remotePeers = mapOf("phone-2" to waPeer),
            liveActivities = listOf(tgLa),
            localDeviceId = "pixel-10",
            localDeviceName = "Pixel",
            nowMs = now,
        )
        assertTrue(targets.isEmpty())
    }

    @Test
    fun surfacesActiveHomeAssistantMediaPlayersAndDeduplicates() {
        val now = 10_000L
        val playingWithTitle = de.faserf.ecosystem.ha.HaLiveEntity(
            entityId = "media_player.living_room_tv",
            domain = "media_player",
            name = "Living Room TV",
            state = "playing",
            detail = "Dune: Part Two",
        )
        val playingNoTitle = de.faserf.ecosystem.ha.HaLiveEntity(
            entityId = "media_player.bedroom_tv",
            domain = "media_player",
            name = "Bedroom TV",
            state = "playing",
            detail = "playing",
        )
        val pausedNoTitle = de.faserf.ecosystem.ha.HaLiveEntity(
            entityId = "media_player.kitchen_tv",
            domain = "media_player",
            name = "Kitchen TV",
            state = "paused",
            detail = "",
        )
        val pausedWithTitle = de.faserf.ecosystem.ha.HaLiveEntity(
            entityId = "media_player.office_tv",
            domain = "media_player",
            name = "Office TV",
            state = "paused",
            detail = "Severance S02E01",
        )
        val targets = RemoteMediaSessionRepository.buildAllTargets(
            localRaw = NowPlayingEnvelope.Empty,
            remotePeers = emptyMap(),
            liveActivities = emptyList(),
            localDeviceId = "pixel-10",
            localDeviceName = "Pixel",
            nowMs = now,
            haMediaPlayers = listOf(playingWithTitle, playingNoTitle, pausedNoTitle, pausedWithTitle),
        )
        assertEquals(3, targets.size)
        val living = targets.first { it.targetDeviceId == "media_player.living_room_tv" }
        assertEquals("Dune: Part Two", living.title)
        assertTrue(living.isPlaying)
        assertEquals(TargetDeviceKind.TV, living.targetDeviceKind)
        assertEquals("Home Assistant", living.appLabel)
        val bedroom = targets.first { it.targetDeviceId == "media_player.bedroom_tv" }
        assertEquals("Bedroom TV", bedroom.title)
        assertTrue(bedroom.isPlaying)
        val office = targets.first { it.targetDeviceId == "media_player.office_tv" }
        assertEquals("Severance S02E01", office.title)
        assertEquals(false, office.isPlaying)

        val dupPeer = PeerDeviceState(
            deviceId = "tv-living",
            deviceName = "Living Room TV",
            role = "tv",
            inputFocused = false,
            inputHint = "",
            mediaState = "playing",
            mediaTitle = "Dune: Part Two (Jellyfin)",
            mediaArtist = "Denis Villeneuve",
            mediaPackage = "org.jellyfin.androidtv",
            isMusic = false,
            updatedAtMs = now,
        )
        val deduped = RemoteMediaSessionRepository.buildAllTargets(
            localRaw = NowPlayingEnvelope.Empty,
            remotePeers = mapOf("tv-living" to dupPeer),
            liveActivities = emptyList(),
            localDeviceId = "pixel-10",
            localDeviceName = "Pixel",
            nowMs = now,
            haMediaPlayers = listOf(playingWithTitle),
        )
        assertEquals(1, deduped.size)
        assertEquals("tv-living", deduped.single().targetDeviceId)
    }
}
