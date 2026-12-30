// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaStreamResilienceTest {

    @Test
    fun spuriousEofRetriesTwiceAndResetsAfterProgress() {
        val recovery = SpuriousEofRecovery(maxAttempts = 2, progressResetSeconds = 30.0)
        val first = recovery.onEof(positionSeconds = 120.0, durationSeconds = 3600.0, isLive = false, isDirectPlay = true, isLocalFile = false)
        assertTrue(first is SpuriousEofRecovery.Decision.ReloadInPlace)
        assertEquals(1, (first as SpuriousEofRecovery.Decision.ReloadInPlace).attempt)

        val second = recovery.onEof(positionSeconds = 125.0, durationSeconds = 3600.0, isLive = false, isDirectPlay = true, isLocalFile = false)
        assertTrue(second is SpuriousEofRecovery.Decision.ReloadInPlace)
        assertEquals(2, (second as SpuriousEofRecovery.Decision.ReloadInPlace).attempt)

        val third = recovery.onEof(positionSeconds = 130.0, durationSeconds = 3600.0, isLive = false, isDirectPlay = true, isLocalFile = false)
        assertEquals(SpuriousEofRecovery.Decision.RealEof, third)

        // Progress >= 30s resets budget
        recovery.onProgress(170.0)
        val afterReset = recovery.onEof(positionSeconds = 175.0, durationSeconds = 3600.0, isLive = false, isDirectPlay = true, isLocalFile = false)
        assertTrue(afterReset is SpuriousEofRecovery.Decision.ReloadInPlace)
    }

    @Test
    fun spuriousEofIgnoresNearEndLiveAndLocal() {
        val recovery = SpuriousEofRecovery()
        assertEquals(SpuriousEofRecovery.Decision.RealEof, recovery.onEof(3590.0, 3600.0, isLive = false, isDirectPlay = true, isLocalFile = false))
        assertEquals(SpuriousEofRecovery.Decision.RealEof, recovery.onEof(40.0, 3600.0, isLive = true, isDirectPlay = true, isLocalFile = false))
        assertEquals(SpuriousEofRecovery.Decision.RealEof, recovery.onEof(40.0, 3600.0, isLive = false, isDirectPlay = true, isLocalFile = true))
    }

    @Test
    fun http503WatchdogTripsAfterTimeoutBeforeFirstFrameOnly() {
        var now = 1_000L
        val watchdog = Http503Watchdog(timeoutMs = 20_000L, nowMs = { now })
        assertFalse(watchdog.onLogLine("HTTP error 503 Service Unavailable"))
        now = 19_000L
        assertFalse(watchdog.onLogLine("HTTP error 503 Service Unavailable"))
        now = 21_500L
        assertTrue(watchdog.onLogLine("HTTP error 503 Service Unavailable"))

        watchdog.reset()
        watchdog.onFirstFrame()
        now = 50_000L
        assertFalse(watchdog.onLogLine("HTTP error 503 Service Unavailable"))
    }

    @Test
    fun failurePolicyClassifiesAndOffersSingleTranscodeFallback() {
        val c1 = PlaybackFailurePolicy.classify("HTTP error 503 Service Unavailable", isDirectPlay = true, transcodeAlreadyOffered = false)
        assertEquals(PlaybackFailurePolicy.Kind.RATE_LIMITED, c1.kind)
        assertTrue(c1.offerTranscodeFallback)

        val c2 = PlaybackFailurePolicy.classify("HTTP error 503", isDirectPlay = true, transcodeAlreadyOffered = true)
        assertFalse(c2.offerTranscodeFallback)

        val c3 = PlaybackFailurePolicy.classify("HTTP error 403 Forbidden", isDirectPlay = true, transcodeAlreadyOffered = false)
        assertEquals(PlaybackFailurePolicy.Kind.AUTH_EXPIRED, c3.kind)
        assertFalse(c3.offerTranscodeFallback)
    }

    @Test
    fun liveZapTunesBeforeCloseAndFallsBackForSingleTuner() = runTest {
        val events = mutableListOf<String>()
        val ok = LiveZapCoordinator.zap(
            previous = "ch1",
            openTarget = { events += "open:ch2"; "ch2" },
            closeStream = { events += "close:$it" },
            reopenPrevious = { events += "reopen:ch1"; "ch1" },
        )
        assertEquals(LiveZapCoordinator.Result.Tuned("ch2", closedPreviousFirst = false), ok)
        assertEquals(listOf("open:ch2", "close:ch1"), events)

        val singleEvents = mutableListOf<String>()
        var attempts = 0
        val singleTuner = LiveZapCoordinator.zap(
            previous = "ch1",
            openTarget = {
                attempts++
                singleEvents += "open:ch2#$attempts"
                if (attempts == 1) error("tuner busy")
                "ch2"
            },
            closeStream = { singleEvents += "close:$it" },
            reopenPrevious = { singleEvents += "reopen:ch1"; "ch1" },
        )
        assertEquals(LiveZapCoordinator.Result.Tuned("ch2", closedPreviousFirst = true), singleTuner)
        assertEquals(listOf("open:ch2#1", "close:ch1", "open:ch2#2"), singleEvents)

        var restored = false
        val restoreRes = LiveZapCoordinator.zap(
            previous = "ch1",
            openTarget = { error("offline") },
            closeStream = {},
            reopenPrevious = { restored = true; "ch1-restored" },
        )
        assertTrue(restoreRes is LiveZapCoordinator.Result.RestoredPrevious)
        assertTrue(restored)
    }
}
