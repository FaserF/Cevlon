// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoWave3ParityTest {

    @Test
    fun rollingCueDeduplicatorCollapsesRepeatedLines() {
        val raw = listOf("Hello world", "Hello world this is", "this is", "a test")
        val deduped = VideoCueDeduplicator.dedupRollingLines(raw)
        assertEquals(listOf("Hello world this is", "a test"), deduped)
    }

    @Test
    fun storyboardCropBoundsClampSafely() {
        val r = StoryboardCropBounds.clampBox(x = 900, y = 450, width = 200, height = 100, bitmapWidth = 1000, bitmapHeight = 500)
        assertEquals(900, r.left)
        assertEquals(450, r.top)
        assertEquals(100, r.width)
        assertEquals(50, r.height)
    }

    @Test
    fun streamExpiryAndStallWatchdogWorkCorrectly() {
        val url = "https://example.invalid/videoplayback?expire=1700000900&itag=18"
        assertEquals(1700000900L, VideoStreamExpiryMonitor.parseExpireEpochSeconds(url))
        assertFalse(VideoStreamExpiryMonitor.shouldRefreshSoon(url, nowEpochSeconds = 1699999900L))
        assertTrue(VideoStreamExpiryMonitor.shouldRefreshSoon(url, nowEpochSeconds = 1700000100L))
        assertNull(VideoStreamExpiryMonitor.parseExpireEpochSeconds("https://example.invalid/plain"))

        val dog = VideoBufferingStallWatchdog(timeoutMs = 15_000L)
        assertFalse(dog.onState(isBuffering = true, isPlayingIntent = true, nowMs = 0L))
        assertFalse(dog.onState(isBuffering = true, isPlayingIntent = true, nowMs = 14_000L))
        assertTrue(dog.onState(isBuffering = true, isPlayingIntent = true, nowMs = 15_500L))
        assertFalse(dog.onState(isBuffering = true, isPlayingIntent = true, nowMs = 20_000L))
        assertFalse(dog.onState(isBuffering = false, isPlayingIntent = true, nowMs = 21_000L))
    }

    @Test
    fun zoomMathAndAcceleratedSeekStepAreAccurate() {
        val fit = VideoZoomMath.computeScale(VideoZoomMode.FIT, 1920, 1080, 1920, 1080)
        assertEquals(1f, fit.scaleX, 0.001f)
        val crop = VideoZoomMath.computeScale(VideoZoomMode.FILL_CROP, 1920, 1080, 2560, 1080)
        assertTrue(crop.scaleX > 1.3f)
        val stretch = VideoZoomMath.computeScale(VideoZoomMode.STRETCH, 1080, 1080, 1920, 1080)
        assertTrue(stretch.scaleX > stretch.scaleY)
        assertEquals(10_000L, VideoZoomMath.acceleratedSeekStepMs(10, repeatCount = 0))
        assertEquals(30_000L, VideoZoomMath.acceleratedSeekStepMs(10, repeatCount = 5))
        assertEquals(60_000L, VideoZoomMath.acceleratedSeekStepMs(10, repeatCount = 12))
    }

    @Test
    fun loadControlBudgetAndErrorPolicyCodes() {
        val cap = VideoLoadControlFactory.targetBufferBytes(VideoBufferPreset.HIGHEST, 4L * 1024 * 1024 * 1024)
        assertTrue(cap in (16 * 1024 * 1024)..(192 * 1024 * 1024))
        assertTrue(VideoLoadErrorHandlingPolicy.isTrackBlacklistCode(404))
        assertTrue(VideoLoadErrorHandlingPolicy.isTrackBlacklistCode(410))
        assertTrue(VideoLoadErrorHandlingPolicy.isTrackBlacklistCode(503))
        assertFalse(VideoLoadErrorHandlingPolicy.isTrackBlacklistCode(200))
        assertEquals(5_000L, VideoLoadErrorHandlingPolicy.linearRetryBackoffMs(9))
    }
}
