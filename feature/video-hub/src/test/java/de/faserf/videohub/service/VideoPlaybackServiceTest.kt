// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.service

import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoPlaybackServiceTest {

    @Test
    fun shouldStartAsForeground_falseWhenBackgroundAudioDisabled() {
        assertFalse(
            VideoPlaybackService.shouldStartAsForeground(
                hasMedia = true,
                isPlaying = true,
                playWhenReady = true,
                allowBackgroundAudio = false,
            ),
        )
    }

    @Test
    fun shouldStartAsForeground_falseWhenPlayerIsEmptyAndIdle() {
        assertFalse(
            VideoPlaybackService.shouldStartAsForeground(
                hasMedia = false,
                isPlaying = false,
                playWhenReady = false,
                allowBackgroundAudio = true,
            ),
        )
    }

    @Test
    fun shouldStartAsForeground_trueWhenMediaLoadedOrPlaybackActive() {
        assertTrue(
            VideoPlaybackService.shouldStartAsForeground(
                hasMedia = true,
                isPlaying = false,
                playWhenReady = false,
                allowBackgroundAudio = true,
            ),
        )
        assertTrue(
            VideoPlaybackService.shouldStartAsForeground(
                hasMedia = false,
                isPlaying = true,
                playWhenReady = false,
                allowBackgroundAudio = true,
            ),
        )
        assertTrue(
            VideoPlaybackService.shouldStartAsForeground(
                hasMedia = false,
                isPlaying = false,
                playWhenReady = true,
                allowBackgroundAudio = true,
            ),
        )
    }

    @Test
    fun resolveStartMode_usesNormalServiceStartByDefault() {
        val mode = VideoPlaybackService.resolveStartMode(
            allowBackgroundAudio = true,
            hasPlayer = true,
            isActivelyPlaying = false,
            normalStartRejectedByBackgroundRestriction = false,
            sdkInt = 35,
        )
        assertEquals(VideoPlaybackService.ServiceStartMode.NORMAL, mode)
    }

    @Test
    fun resolveStartMode_skipsStartWhenDisabledOrPlayerMissing() {
        assertEquals(
            VideoPlaybackService.ServiceStartMode.NONE,
            VideoPlaybackService.resolveStartMode(
                allowBackgroundAudio = false,
                hasPlayer = true,
                isActivelyPlaying = true,
                normalStartRejectedByBackgroundRestriction = false,
                sdkInt = 35,
            ),
        )
        assertEquals(
            VideoPlaybackService.ServiceStartMode.NONE,
            VideoPlaybackService.resolveStartMode(
                allowBackgroundAudio = true,
                hasPlayer = false,
                isActivelyPlaying = true,
                normalStartRejectedByBackgroundRestriction = false,
                sdkInt = 35,
            ),
        )
    }

    @Test
    fun resolveStartMode_usesForegroundFallbackOnlyWhenRestrictedAndPlayingOnApi26Plus() {
        assertEquals(
            VideoPlaybackService.ServiceStartMode.FOREGROUND_FALLBACK,
            VideoPlaybackService.resolveStartMode(
                allowBackgroundAudio = true,
                hasPlayer = true,
                isActivelyPlaying = true,
                normalStartRejectedByBackgroundRestriction = true,
                sdkInt = 26,
            ),
        )
        assertEquals(
            VideoPlaybackService.ServiceStartMode.NONE,
            VideoPlaybackService.resolveStartMode(
                allowBackgroundAudio = true,
                hasPlayer = true,
                isActivelyPlaying = false,
                normalStartRejectedByBackgroundRestriction = true,
                sdkInt = 35,
            ),
        )
        assertEquals(
            VideoPlaybackService.ServiceStartMode.NONE,
            VideoPlaybackService.resolveStartMode(
                allowBackgroundAudio = true,
                hasPlayer = true,
                isActivelyPlaying = true,
                normalStartRejectedByBackgroundRestriction = true,
                sdkInt = 25,
            ),
        )
    }

    @Test
    fun isPlaybackStateActive_requiresPlayWhenReadyAndNonIdleNonEnded() {
        assertTrue(VideoPlaybackService.isPlaybackStateActive(playWhenReady = true, playbackState = Player.STATE_READY))
        assertTrue(VideoPlaybackService.isPlaybackStateActive(playWhenReady = true, playbackState = Player.STATE_BUFFERING))
        assertFalse(VideoPlaybackService.isPlaybackStateActive(playWhenReady = true, playbackState = Player.STATE_IDLE))
        assertFalse(VideoPlaybackService.isPlaybackStateActive(playWhenReady = true, playbackState = Player.STATE_ENDED))
        assertFalse(VideoPlaybackService.isPlaybackStateActive(playWhenReady = false, playbackState = Player.STATE_READY))
    }

    @Test
    fun shouldPromoteInOnStartCommand_triggersOnlyOnApi26PlusWhenStartedForeground() {
        assertTrue(VideoPlaybackService.shouldPromoteInOnStartCommand(startedForeground = true, sdkInt = 26))
        assertTrue(VideoPlaybackService.shouldPromoteInOnStartCommand(startedForeground = true, sdkInt = 35))
        assertFalse(VideoPlaybackService.shouldPromoteInOnStartCommand(startedForeground = false, sdkInt = 35))
        assertFalse(VideoPlaybackService.shouldPromoteInOnStartCommand(startedForeground = true, sdkInt = 25))
    }

    @Test
    fun shouldKeepAliveOnTaskRemoved_requiresBackgroundAudioAndActiveMedia() {
        assertTrue(
            VideoPlaybackService.shouldKeepAliveOnTaskRemoved(
                backgroundAudioEnabled = true,
                playWhenReady = true,
                mediaItemCount = 1,
                playbackState = Player.STATE_READY,
            ),
        )
        assertFalse(
            VideoPlaybackService.shouldKeepAliveOnTaskRemoved(
                backgroundAudioEnabled = false,
                playWhenReady = true,
                mediaItemCount = 1,
                playbackState = Player.STATE_READY,
            ),
        )
        assertFalse(
            VideoPlaybackService.shouldKeepAliveOnTaskRemoved(
                backgroundAudioEnabled = true,
                playWhenReady = true,
                mediaItemCount = 0,
                playbackState = Player.STATE_READY,
            ),
        )
        assertFalse(
            VideoPlaybackService.shouldKeepAliveOnTaskRemoved(
                backgroundAudioEnabled = true,
                playWhenReady = true,
                mediaItemCount = 1,
                playbackState = Player.STATE_ENDED,
            ),
        )
    }

    @Test
    fun isRecognizedMediaCommand_matchesExpectedTransportActions() {
        listOf("play", "PAUSE", "play_pause", "toggle", "toggle_play", "stop", "seek", "seek_delta", "playback_speed").forEach {
            assertTrue("Expected $it to be recognized", VideoPlaybackService.isRecognizedMediaCommand(it))
        }
        assertFalse(VideoPlaybackService.isRecognizedMediaCommand("unknown_action"))
        assertFalse(VideoPlaybackService.isRecognizedMediaCommand(""))
    }

    @Test
    fun dispatchMediaCommand_returnsFalseWhenNoPlayerAttachedOrUnknown() {
        assertFalse(VideoPlaybackService.dispatchMediaCommand("unknown_action"))
        assertFalse(VideoPlaybackService.dispatchMediaCommand("play"))
        assertFalse(VideoPlaybackService.dispatchMediaCommand("seek_delta", deltaMs = 10_000L))
    }
}
