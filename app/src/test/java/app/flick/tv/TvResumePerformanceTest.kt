// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import app.flick.tv.home.SMART_FEED_TTL_MS
import app.flick.tv.home.computeSmartFeedDelayMs
import app.flick.tv.wallpaper.ActiveHomeBackdropHolder
import app.flick.tv.weather.computeInitialWeatherDelayMs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvResumePerformanceTest {
    @Test
    fun `shouldResetTvHomeOnNewIntent resets only when already started on TV`() {
        assertTrue(shouldResetTvHomeOnNewIntent(isActivityStarted = true, isPhone = false))
        assertFalse(shouldResetTvHomeOnNewIntent(isActivityStarted = false, isPhone = false))
        assertFalse(shouldResetTvHomeOnNewIntent(isActivityStarted = true, isPhone = true))
        assertFalse(shouldResetTvHomeOnNewIntent(isActivityStarted = false, isPhone = true))
    }

    @Test
    fun `computeInitialWeatherDelayMs skips fetch while fresh`() {
        assertEquals(0L, computeInitialWeatherDelayMs(lastUpdatedAtMs = 0L, nowMs = 1_000_000L, intervalMs = 600_000L))
        assertEquals(420_000L, computeInitialWeatherDelayMs(lastUpdatedAtMs = 1_000_000L, nowMs = 1_180_000L, intervalMs = 600_000L))
        assertEquals(0L, computeInitialWeatherDelayMs(lastUpdatedAtMs = 1_000_000L, nowMs = 1_650_000L, intervalMs = 600_000L))
    }

    @Test
    fun `computeSmartFeedDelayMs honors TTL for cached cards`() {
        assertEquals(2_500L, computeSmartFeedDelayMs(lastFetchAtMs = 1_000L, nowMs = 2_000L, hasCachedCards = false))
        assertEquals(
            SMART_FEED_TTL_MS - 60_000L,
            computeSmartFeedDelayMs(lastFetchAtMs = 1_000_000L, nowMs = 1_060_000L, hasCachedCards = true),
        )
        assertEquals(2_500L, computeSmartFeedDelayMs(lastFetchAtMs = 1_000_000L, nowMs = 1_500_000L, hasCachedCards = true))
    }

    @Test
    fun `LauncherPrewarmer cooldown skips repeat warmups inside window`() {
        assertTrue(LauncherPrewarmer.shouldRunWarmup(lastWarmupAtMs = 0L, nowMs = 10_000L))
        assertFalse(LauncherPrewarmer.shouldRunWarmup(lastWarmupAtMs = 10_000L, nowMs = 10_000L + 60_000L))
        assertTrue(LauncherPrewarmer.shouldRunWarmup(lastWarmupAtMs = 10_000L, nowMs = 10_000L + LauncherPrewarmer.WARMUP_COOLDOWN_MS))
    }

    @Test
    fun `ActiveHomeBackdropHolder stores peeks and clears matching key`() {
        ActiveHomeBackdropHolder.clear()
        val key = ActiveHomeBackdropHolder.keyFor("https://example.invalid/bg.jpg", 960, 540, 1018)
        assertNull(ActiveHomeBackdropHolder.peek(key))
        val bmp = object : ImageBitmap {
            override val width: Int = 4
            override val height: Int = 4
            override val config: ImageBitmapConfig = ImageBitmapConfig.Argb8888
            override val colorSpace: ColorSpace = ColorSpaces.Srgb
            override val hasAlpha: Boolean = true
            override fun readPixels(
                buffer: IntArray,
                startX: Int,
                startY: Int,
                width: Int,
                height: Int,
                bufferOffset: Int,
                stride: Int,
            ) = Unit
            override fun prepareToDraw() = Unit
        }
        ActiveHomeBackdropHolder.store(key, bmp)
        assertNotNull(ActiveHomeBackdropHolder.peek(key))
        assertNull(ActiveHomeBackdropHolder.peek("other|960x540|1018"))
        ActiveHomeBackdropHolder.clear()
        assertNull(ActiveHomeBackdropHolder.peek(key))
    }

    @Test
    fun `shouldRefreshContinueOnResume honors cooldown when items exist`() {
        assertTrue(shouldRefreshContinueOnResume(lastRefreshAtMs = 0L, nowMs = 10_000L, hasExistingItems = true))
        assertTrue(shouldRefreshContinueOnResume(lastRefreshAtMs = 10_000L, nowMs = 15_000L, hasExistingItems = false))
        assertFalse(shouldRefreshContinueOnResume(lastRefreshAtMs = 10_000L, nowMs = 10_000L + 5_000L, hasExistingItems = true))
        assertTrue(shouldRefreshContinueOnResume(lastRefreshAtMs = 10_000L, nowMs = 10_000L + CONTINUE_RETURN_COOLDOWN_MS, hasExistingItems = true))
    }

    @Test
    fun `Ambilight interaction pause blocks frames inside quiet window`() {
        assertFalse(app.flick.tv.ambilight.ScreenCaptureService.isInteractionPaused(nowMs = 1_000L, untilMs = 0L))
        assertTrue(app.flick.tv.ambilight.ScreenCaptureService.isInteractionPaused(nowMs = 1_000L, untilMs = 2_500L))
        assertFalse(app.flick.tv.ambilight.ScreenCaptureService.isInteractionPaused(nowMs = 2_500L, untilMs = 2_500L))
    }

    @Test
    fun `EyeCare defers TV foreground overlay detach past Frame 1`() {
        assertEquals(app.flick.tv.eyecare.EYECARE_TV_FOREGROUND_DELAY_MS, app.flick.tv.eyecare.resolveEyeCareForegroundDelayMs(isTv = true, foreground = true))
        assertEquals(0L, app.flick.tv.eyecare.resolveEyeCareForegroundDelayMs(isTv = true, foreground = false))
        assertEquals(0L, app.flick.tv.eyecare.resolveEyeCareForegroundDelayMs(isTv = false, foreground = true))
    }
}
