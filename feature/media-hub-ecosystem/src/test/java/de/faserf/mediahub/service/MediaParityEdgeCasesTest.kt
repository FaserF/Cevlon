// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import de.faserf.mediahub.state.BedtimeSchedulePolicy
import de.faserf.mediahub.state.BestPartDetector
import de.faserf.mediahub.state.PodcastCompletionPolicy
import de.faserf.mediahub.state.SkipAffinityTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaParityEdgeCasesTest {
    @Test
    fun bedtimeScheduleHandlesOvernightWrapAndDisabledMode() {
        assertFalse(BedtimeSchedulePolicy(enabled = false).isActive(23 * 60 + 30))
        val overnight = BedtimeSchedulePolicy(enabled = true, startMinuteOfDay = 22 * 60 + 30, endMinuteOfDay = 6 * 60 + 30)
        assertTrue(overnight.isActive(23 * 60))
        assertTrue(overnight.isActive(2 * 60))
        assertFalse(overnight.isActive(12 * 60))
        assertTrue(BedtimeSchedulePolicy(enabled = true, startMinuteOfDay = 60, endMinuteOfDay = 60).isActive(500))
    }

    @Test
    fun skipAffinityAndPodcastCompletionBoundaries() {
        val tracker = SkipAffinityTracker(earlyThresholdMs = 20_000L, autoSkipAfterCount = 3)
        tracker.recordPlaybackEnd("t1", playedMs = 5_000L, completed = false)
        tracker.recordPlaybackEnd("t1", playedMs = 5_000L, completed = false)
        assertFalse(tracker.shouldAutoSkip("t1"))
        tracker.recordPlaybackEnd("t1", playedMs = 5_000L, completed = false)
        assertTrue(tracker.shouldAutoSkip("t1"))
        tracker.recordPlaybackEnd("t1", playedMs = 25_000L, completed = false)
        assertEquals(0, tracker.skipCount("t1"))

        assertFalse(PodcastCompletionPolicy.isCompleted(969L, 1_000L))
        assertTrue(PodcastCompletionPolicy.isCompleted(970L, 1_000L))
        assertFalse(PodcastCompletionPolicy.isCompleted(100L, 0L))
    }

    @Test
    fun bestPartDetectorAndCrossfadeEndpoints() {
        assertNull(BestPartDetector.fromLyricsLines(emptyList()))
        assertNull(BestPartDetector.fromHeatmap(floatArrayOf(0f, 0f), 60_000L))
        assertEquals(30_000L, BestPartDetector.fromHeatmap(floatArrayOf(0.2f, 0.9f), 60_000L))

        for (curve in CrossfadeCurve.entries) {
            val (o0, i0) = curve.gains(-0.5f)
            val (o1, i1) = curve.gains(1.5f)
            assertEquals(1f, o0, 0.001f)
            assertEquals(0f, i0, 0.001f)
            assertEquals(0f, o1, 0.001f)
            assertEquals(1f, i1, 0.001f)
        }
        val det = PodcastSilenceDetector(thresholdDbfs = -42f, minSilenceMs = 600L)
        assertFalse(det.feedFrame(-50f, -100L))
        assertFalse(det.feedFrame(-50f, 500L))
        assertTrue(det.feedFrame(-50f, 100L))
        assertEquals(1f, det.combinedPower(0.6f, 0.8f), 0.001f)
    }

    @Test
    fun offlineStoragePolicyClampsBudgetAndSplitsPinnedBytes() {
        assertEquals(OfflineStoragePolicy.MIN_BUDGET_BYTES, OfflineStoragePolicy.clampBudgetBytes(1L))
        assertEquals(OfflineStoragePolicy.MAX_BUDGET_BYTES, OfflineStoragePolicy.clampBudgetBytes(Long.MAX_VALUE))
        val mb = 1024L * 1024L
        val snap = OfflineStoragePolicy.summarizeEntries(
            entries = listOf("pin1" to 50L * mb, "tmp1" to 100L * mb, "bad" to -10L),
            pinnedKeys = setOf("pin1"),
            budgetBytes = 200L * mb,
        )
        assertEquals(150L * mb, snap.usedBytes)
        assertEquals(50L * mb, snap.pinnedBytes)
        assertEquals(100L * mb, snap.evictableBytes)
        assertEquals(0.75f, snap.usageFraction, 0.001f)
        assertEquals("50.0 MB", OfflineStorageSnapshot.formatMb(50L * mb))
    }
}
