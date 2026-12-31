// SPDX-License-Identifier: MIT
package app.flick.tv.home

import de.faserf.integration.transit.TransitDeparture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransitLiveUpdateNotifierTest {
    private val sample = TransitDeparture(
        train = "S4",
        destination = "Ebersberg",
        platform = "2",
        scheduledDeparture = "18:10",
    )

    @Test
    fun triggersInsideWalkPlus15MinuteWindow() {
        val snap = TransitLiveUpdateNotifier.evaluate(
            station = "Zorneding",
            departure = sample,
            minutesUntil = 12,
            walkMinutes = 7,
            delayMinutes = 2,
        )
        assertNotNull(snap)
        assertEquals("S4", snap!!.lineLabel)
        assertEquals("12m", snap.chipText)
        assertTrue(snap.chipText.length <= 7)
        assertTrue(snap.progressPercent in 5..100)
    }

    @Test
    fun suppressesOutsideWindowOrDepartedOrCancelled() {
        assertNull(TransitLiveUpdateNotifier.evaluate("Zorneding", sample, minutesUntil = -1, walkMinutes = 7, delayMinutes = 0))
        assertNull(TransitLiveUpdateNotifier.evaluate("Zorneding", sample, minutesUntil = 30, walkMinutes = 7, delayMinutes = 0))
        assertNull(
            TransitLiveUpdateNotifier.evaluate(
                "Zorneding",
                sample.copy(isCancelled = true),
                minutesUntil = 5,
                walkMinutes = 7,
                delayMinutes = 0,
            ),
        )
    }
}
