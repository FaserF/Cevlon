// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.ui

import de.faserf.mediahub.controller.MusicQueueOperations
import de.faserf.mediahub.service.PortableAudioExporter
import de.faserf.mediahub.state.BedtimeSchedulePolicy
import de.faserf.mediahub.state.BestPartDetector
import de.faserf.mediahub.state.PodcastCompletionPolicy
import de.faserf.mediahub.state.SkipAffinityTracker
import de.faserf.mediacore.sync.PlaybackTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class Wave5MusicParityTest {

    @Test
    fun mediaWindowLayoutBreakpointsAndTvPerf() {
        assertEquals(MediaWindowLayout.WIDE_PANE, MediaWindowLayout.from(1024, 768))
        assertEquals(MediaWindowLayout.SHORT_LANDSCAPE, MediaWindowLayout.from(840, 390))
        assertEquals(MediaWindowLayout.COMPACT_PORTRAIT, MediaWindowLayout.from(412, 915))
        assertFalse(TvDevicePerfProfile.forDevice(isLowRam = true, is32BitAbi = false).animateBackdrop)
        assertTrue(TvDevicePerfProfile.forDevice(isLowRam = false, is32BitAbi = false).animateBackdrop)
    }

    @Test
    fun slewRateClockSmoothsJitterAndSnapsOnSeek() {
        val clock = SlewRatePlaybackClock(deadbandMs = 15L, hardSnapThresholdMs = 600L)
        clock.reset(10_000L, nowNs = 0L)
        val t1 = clock.sample(10_040L, isPlaying = true, nowNs = 50_000_000L)
        assertTrue(t1 >= 10_000L)
        // Small backward jitter must never step backwards while playing
        val t2 = clock.sample(t1 - 30L, isPlaying = true, nowNs = 100_000_000L)
        assertTrue(t2 >= t1)
        // Large seek snaps immediately
        assertEquals(50_000L, clock.sample(50_000L, isPlaying = true, nowNs = 150_000_000L))
    }

    @Test
    fun bedtimeWrapsMidnightAndSkipAffinityTracksEarlySkips() {
        val policy = BedtimeSchedulePolicy(enabled = true, startMinuteOfDay = 23 * 60, endMinuteOfDay = 7 * 60)
        assertTrue(policy.isActive(23 * 60 + 30))
        assertTrue(policy.isActive(2 * 60))
        assertFalse(policy.isActive(12 * 60))

        val skips = SkipAffinityTracker(earlyThresholdMs = 20_000L, autoSkipAfterCount = 3)
        repeat(2) { skips.recordPlaybackEnd("t1", 5_000L, completed = false) }
        assertFalse(skips.shouldAutoSkip("t1"))
        skips.recordPlaybackEnd("t1", 8_000L, completed = false)
        assertTrue(skips.shouldAutoSkip("t1"))
        skips.recordPlaybackEnd("t1", 120_000L, completed = true)
        assertFalse(skips.shouldAutoSkip("t1"))
    }

    @Test
    fun bestPartDetectorAndPodcastCompletion() {
        val lyrics = listOf(
            0L to "Intro line here",
            15_000L to "We shine bright tonight",
            45_000L to "Verse two continues",
            75_000L to "We shine bright tonight",
        )
        assertEquals(15_000L, BestPartDetector.fromLyricsLines(lyrics))
        assertEquals(120_000L, BestPartDetector.fromHeatmap(floatArrayOf(0.1f, 0.2f, 0.9f, 0.3f), 240_000L))
        assertTrue(PodcastCompletionPolicy.isCompleted(970_000L, 1_000_000L))
        assertFalse(PodcastCompletionPolicy.isCompleted(900_000L, 1_000_000L))
    }

    @Test
    fun portableAudioExporterBuildsValidLrcFlacAndId3() {
        val lrc = PortableAudioExporter.buildLrcText(listOf(65_500L to "Chorus line"))
        assertEquals("[01:05.50]Chorus line", lrc)

        val flac = PortableAudioExporter.remuxDashFlacToFlac(ByteArray(34), listOf(byteArrayOf(1, 2, 3)))
        assertEquals('f'.code.toByte(), flac[0])
        assertEquals('C'.code.toByte(), flac[3])
        assertEquals(4 + 4 + 34 + 3, flac.size)

        val vorbis = PortableAudioExporter.buildFlacLyricsBlock("Hello")
        assertEquals(0x84.toByte(), vorbis[0])

        val id3 = PortableAudioExporter.buildId3LyricsTag("Hello world")
        assertEquals('I'.code.toByte(), id3[0])
        assertEquals('D'.code.toByte(), id3[1])
        assertEquals('3'.code.toByte(), id3[2])
    }

    @Test
    fun queueOperationsTransformUpcomingWithoutMovingHistoryOrActive() {
        fun tr(id: String, title: String, artist: String = "Art", dur: Long = 1000L) =
            PlaybackTrack(id, "http://x/$id", title, artist, "Alb", "", dur, "jellyfin")

        val q = listOf(
            tr("h", "History"),
            tr("c", "Current"),
            tr("c", "Current Dup"),
            tr("b", "Bravo", "Zed", 2000L),
            tr("z", "Zulu", "Ana", 4000L),
            tr("a", "Alpha", "Mid", 1000L),
            tr("a", "Alpha", "Mid", 1000L),
        )
        assertEquals(listOf("h", "c", "b", "z", "a"), MusicQueueOperations.deduplicate(q, "c").map { it.id })
        assertEquals(listOf("h", "c", "a", "a", "b", "c", "z"), MusicQueueOperations.sortUpcoming(q, 1, "title").map { it.id })
        assertEquals(listOf("h", "c", "z", "c", "a", "a", "b"), MusicQueueOperations.sortUpcoming(q, 1, "artist").map { it.id })
        assertEquals(listOf("h", "c", "c", "a", "a", "b", "z"), MusicQueueOperations.sortUpcoming(q, 1, "duration").map { it.id })
        assertEquals(listOf("h", "c", "a", "a", "z", "b", "c"), MusicQueueOperations.reverseUpcoming(q, 1).map { it.id })
        val shuffled = MusicQueueOperations.shuffleUpcomingOnly(q, 1, Random(42))
        assertEquals(listOf("h", "c"), shuffled.take(2).map { it.id })
        assertEquals(5, shuffled.drop(2).size)
        assertEquals(listOf("c", "b", "z", "a", "a"), MusicQueueOperations.extractUpcoming(q, 1).map { it.id })
    }
}
