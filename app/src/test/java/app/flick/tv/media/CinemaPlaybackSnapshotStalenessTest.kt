// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaPlaybackSnapshotStalenessTest {
    @Test
    fun isSnapshotStale_detectsDeadPlayerProcessAndExpiredPausedSnapshot() {
        val now = 2_000_000L
        val inactive = CinemaPlaybackSnapshot(active = false)
        assertTrue(CinemaPlaybackBroadcastReceiver.isSnapshotStale(inactive, now, playerProcessAlive = true))

        val deadPlayer = CinemaPlaybackSnapshot(active = true, isPlaying = true, updatedAtMs = now - 1_000L)
        assertTrue(CinemaPlaybackBroadcastReceiver.isSnapshotStale(deadPlayer, now, playerProcessAlive = false))

        val livePlaying = CinemaPlaybackSnapshot(active = true, isPlaying = true, updatedAtMs = now - 60_000L)
        assertFalse(CinemaPlaybackBroadcastReceiver.isSnapshotStale(livePlaying, now, playerProcessAlive = true))
        assertFalse(CinemaPlaybackBroadcastReceiver.isSnapshotStale(livePlaying, now, playerProcessAlive = null))

        val expiredPaused = CinemaPlaybackSnapshot(
            active = true,
            isPlaying = false,
            updatedAtMs = now - CinemaPlaybackBroadcastReceiver.STALE_PAUSED_TTL_MS - 1L,
        )
        assertTrue(CinemaPlaybackBroadcastReceiver.isSnapshotStale(expiredPaused, now, playerProcessAlive = true))

        val freshPaused = CinemaPlaybackSnapshot(
            active = true,
            isPlaying = false,
            updatedAtMs = now - 60_000L,
        )
        assertFalse(CinemaPlaybackBroadcastReceiver.isSnapshotStale(freshPaused, now, playerProcessAlive = true))
    }
}
