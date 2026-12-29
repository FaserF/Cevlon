// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.LiveActivityRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinuityDockFilterTest {
    @Test
    fun filtersOutSelfEchoStaleAndGenericMatchingLocalPlayback() {
        val now = System.currentTimeMillis()
        val items = listOf(
            LiveActivityRecord(activityId = "a1", deviceId = "self-id", deviceName = "Pixel 10 Pro", kind = HandoffContentKind.MUSIC_AUDIO, title = "Self Track", isPlaying = true, updatedAtMs = now),
            LiveActivityRecord(activityId = "a2", deviceId = "other-id", deviceName = "Device", kind = HandoffContentKind.MUSIC_AUDIO, title = "On & On (feat. Daniel Levi)", isPlaying = true, updatedAtMs = now),
            LiveActivityRecord(activityId = "a3", deviceId = "tv-id", deviceName = "Living Room TV", kind = HandoffContentKind.CINEMA_VIDEO, title = "Movie Night", isPlaying = true, updatedAtMs = now),
            LiveActivityRecord(activityId = "a4", deviceId = "pc-id", deviceName = "Desktop", kind = HandoffContentKind.MUSIC_AUDIO, title = "Old Track", isPlaying = false, updatedAtMs = now - 3_600_000L * 48),
        )
        val filtered = filterRemoteContinuityActivities(
            activities = items,
            localDeviceId = "self-id",
            localDeviceName = "Pixel 10 Pro",
            localActiveMediaTitle = "On & On (feat. Daniel Levi)",
            nowMs = now,
        )
        assertEquals(1, filtered.size)
        assertEquals("tv-id", filtered.first().deviceId)
        assertTrue(filtered.first().title == "Movie Night")
    }
}
