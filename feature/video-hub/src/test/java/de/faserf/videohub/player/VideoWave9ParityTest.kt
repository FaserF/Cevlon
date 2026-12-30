// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import de.faserf.videoengine.VideoLiveChatMessage

class VideoWave9ParityTest {
    @Test
    fun `autoplay countdown rounds up remaining seconds and respects cancel`() {
        assertEquals(5, VideoAutoplayCountdown.remainingSeconds(0L))
        assertEquals(5, VideoAutoplayCountdown.remainingSeconds(100L))
        assertEquals(4, VideoAutoplayCountdown.remainingSeconds(1_000L))
        assertEquals(1, VideoAutoplayCountdown.remainingSeconds(4_100L))
        assertEquals(0, VideoAutoplayCountdown.remainingSeconds(5_500L))
        assertTrue(VideoAutoplayCountdown.shouldAutoAdvance(0, cancelled = false))
        assertFalse(VideoAutoplayCountdown.shouldAutoAdvance(0, cancelled = true))
        assertFalse(VideoAutoplayCountdown.shouldAutoAdvance(2, cancelled = false))
    }

    @Test
    fun `oled dim alpha clamps cleanly`() {
        assertEquals(0f, VideoPlayerP2Helpers.clampOledDimAlpha(-0.4f), 0.0001f)
        assertEquals(0.45f, VideoPlayerP2Helpers.clampOledDimAlpha(0.45f), 0.0001f)
        assertEquals(0.75f, VideoPlayerP2Helpers.clampOledDimAlpha(0.95f), 0.0001f)
    }

    @Test
    fun `rolling live chat buffer deduplicates and caps at maxCount`() {
        assertTrue(VideoLiveChatBuffer.rollingWindow(emptyList()).isEmpty())
        val msgs = (1..25).map { i -> VideoLiveChatMessage(id = "m$i", author = "u$i", message = "hi $i") } +
            listOf(VideoLiveChatMessage(id = "m5", author = "u5", message = "hi 5 dup"))
        val win = VideoLiveChatBuffer.rollingWindow(msgs, maxCount = 20)
        assertEquals(20, win.size)
        assertEquals("m7", win.first().id)
        assertEquals("m5", win.last().id)
        assertEquals("hi 5 dup", win.last().message)
    }

    @Test
    fun `video zoom math computes finite positive scales for all 6 modes`() {
        val results = VideoZoomMode.entries.associateWith { mode ->
            VideoZoomMath.computeScale(mode, videoWidth = 1920, videoHeight = 1080, viewWidth = 2520, viewHeight = 1080, customPercent = 130)
        }
        results.values.forEach { tf ->
            assertTrue(tf.scaleX.isFinite() && tf.scaleX > 0f)
            assertTrue(tf.scaleY.isFinite() && tf.scaleY > 0f)
        }
        assertTrue(results.getValue(VideoZoomMode.FILL_CROP).scaleX > 1.2f)
        assertTrue(results.getValue(VideoZoomMode.STRETCH).scaleX != results.getValue(VideoZoomMode.STRETCH).scaleY)
        assertEquals(1.3f, results.getValue(VideoZoomMode.CUSTOM_PCT).scaleX, 0.001f)
    }
}
