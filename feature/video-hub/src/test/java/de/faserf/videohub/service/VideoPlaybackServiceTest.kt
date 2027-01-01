// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.service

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
}
