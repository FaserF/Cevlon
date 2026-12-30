// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaWave8ParityTest {

    @Test
    fun sleepTimerWarnsAtFinal30sAndExtends() {
        var timer = SleepTimerPromptState(remainingSec = 35L, active = true)
        assertEquals(SleepTimerPhase.ARMED, timer.phase)
        timer = timer.tick(10L)
        assertEquals(SleepTimerPhase.WARN_STILL_WATCHING, timer.phase)
        timer = timer.extend()
        assertEquals(SleepTimerPhase.ARMED, timer.phase)
        assertEquals(925L, timer.remainingSec)
        timer = timer.tick(1000L)
        assertEquals(SleepTimerPhase.EXPIRED, timer.phase)
        assertEquals(SleepTimerPhase.IDLE, timer.cancel().phase)
    }

    @Test
    fun watchTogetherPolicyHandlesDeadbandTempoHardSeekAndBarrier() {
        assertEquals(SyncCorrectionKind.NONE, WatchTogetherSyncPolicy.evaluate(10_000L, 10_200L, false).kind)
        val ahead = WatchTogetherSyncPolicy.evaluate(10_000L, 11_000L, false)
        assertEquals(SyncCorrectionKind.TEMPO_CATCHUP, ahead.kind)
        assertTrue(ahead.tempoRatio > 1.0f)
        val behind = WatchTogetherSyncPolicy.evaluate(11_000L, 10_000L, false)
        assertEquals(SyncCorrectionKind.TEMPO_CATCHUP, behind.kind)
        assertTrue(behind.tempoRatio < 1.0f)
        assertEquals(SyncCorrectionKind.HARD_SEEK, WatchTogetherSyncPolicy.evaluate(10_000L, 15_000L, false).kind)
        assertEquals(SyncCorrectionKind.WAIT_FOR_PEERS, WatchTogetherSyncPolicy.evaluate(10_000L, 15_000L, true).kind)
        assertEquals("peer-a", WatchTogetherSyncPolicy.pickNextHost("host", listOf("host", "peer-b", "peer-a")))
        var resetMs: Long? = null
        var appliedSpeed = 0.0
        ahead.applyTo(10_000L, false, 1.0, {}, { appliedSpeed = it }, { resetMs = it })
        assertEquals(1.05, appliedSpeed, 0.001)
        assertEquals(20_000L, resetMs)
        var pausedSeek: Long? = null
        ahead.applyTo(10_000L, true, 1.25, { pausedSeek = it }, { appliedSpeed = it }, {})
        assertEquals(1.25, appliedSpeed, 0.001)
        assertEquals(11_000L, pausedSeek)
        var fastResetMs: Long? = null
        ahead.applyTo(10_000L, false, 2.0, {}, { appliedSpeed = it }, { fastResetMs = it })
        assertEquals(2.10, appliedSpeed, 0.001)
        assertEquals(10_000L, fastResetMs)

        var liveSeeked = false
        handleRemappedCinemaKey(
            CinemaShortcutMap.KEYCODE_MEDIA_FAST_FORWARD,
            CinemaShortcutMap(),
            10,
            10,
            isLive = true,
            onTogglePlayPause = {},
            onSeekByMs = { liveSeeked = true },
            onToggleOsd = {},
            onNext = {},
            onPrev = {},
            onToggleStats = {},
        )
        assertFalse(liveSeeked)
    }

    @Test
    fun syncRuleCooldownAndSmartDeletionProtectPinnedAndLatest() {
        val rule = CinemaSyncRule("r1", SyncRuleScope.SEASON, "s1", keepCount = 2, deleteWatched = true, cooldownMinutes = 60, lastSyncedAtMs = 1_000_000L)
        assertFalse(rule.isDue(1_000_000L + 30 * 60_000L))
        assertTrue(rule.isDue(1_000_000L + 60 * 60_000L))

        val items = listOf(
            SyncedEpisodeState("e1", 1, watched = true, pinned = false),
            SyncedEpisodeState("e2", 2, watched = true, pinned = true),
            SyncedEpisodeState("e3", 3, watched = false, pinned = false),
            SyncedEpisodeState("e4", 4, watched = false, pinned = false),
            SyncedEpisodeState("e5", 5, watched = false, pinned = false),
        )
        val deleted = CinemaSmartDeletionPolicy.selectForDeletion(items, rule)
        assertTrue("e1" in deleted)
        assertFalse("e2" in deleted)
        assertFalse("e3" in deleted)
        assertFalse("e4" in deleted)
        assertTrue("e5" in deleted)

        val keepOnly = CinemaSmartDeletionPolicy.selectForDeletion(items, rule.copy(deleteWatched = false))
        assertFalse("e1" in keepOnly)
        assertTrue("e5" in keepOnly)
    }
}
