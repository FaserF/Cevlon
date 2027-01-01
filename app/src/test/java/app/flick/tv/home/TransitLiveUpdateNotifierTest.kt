// SPDX-License-Identifier: MIT
package app.flick.tv.home

import de.faserf.integration.transit.TransitDeparture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class TransitLiveUpdateNotifierTest {
    private val sample = TransitDeparture(
        train = "S4",
        destination = "Ebersberg",
        platform = "2",
        scheduledDeparture = "18:10",
    )

    private fun resolved(dep: TransitDeparture, minutesUntil: Int) =
        TransitDepartureTimeHelper.ResolvedDeparture(
            departure = dep,
            effectiveClockTime = dep.scheduledDeparture,
            delayMinutes = dep.effectiveDelayMinutes,
            minutesUntil = minutesUntil,
            compactLabel = "${dep.train} · ${dep.scheduledDeparture}",
            delayBadge = "",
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

    @Test
    fun pinnedOnlyModeSuppressesAutomaticDepartures() {
        val nowZoned = ZonedDateTime.of(2027, 1, 4, 8, 0, 0, 0, ZoneId.of("Europe/Berlin")) // Monday 08:00
        val nowMs = nowZoned.toInstant().toEpochMilli()
        val picked = TransitLiveUpdatePolicy.selectDepartureForLiveUpdate(
            mode = TransitLiveUpdateMode.PINNED_ONLY,
            station = "Zorneding",
            upcoming = listOf(resolved(sample, minutesUntil = 10)),
            pinned = null,
            dndActive = false,
            nowZoned = nowZoned,
            dismissedUntilMs = 0L,
            nowMs = nowMs,
        )
        assertNull(picked)
    }

    @Test
    fun pinnedTripPublishesTrackedDepartureAndExpiresAfterDeparture() {
        val nowZoned = ZonedDateTime.of(2027, 1, 2, 14, 0, 0, 0, ZoneId.of("Europe/Berlin")) // Saturday
        val nowMs = nowZoned.toInstant().toEpochMilli()
        val pin = PinnedTransitTrip(
            station = "Zorneding",
            train = "S4",
            destination = "Ebersberg",
            scheduledDeparture = "18:10",
            pinnedAtMs = nowMs,
            expiresAtMs = nowMs + 45 * 60_000L,
        )
        val picked = TransitLiveUpdatePolicy.selectDepartureForLiveUpdate(
            mode = TransitLiveUpdateMode.PINNED_ONLY,
            station = "Zorneding",
            upcoming = listOf(resolved(sample, minutesUntil = 35)),
            pinned = pin,
            dndActive = true,
            nowZoned = nowZoned,
            dismissedUntilMs = nowMs + 3_600_000L,
            nowMs = nowMs,
        )
        assertNotNull(picked)
        assertTrue(picked!!.isPinned)
        assertEquals(35, picked.resolved.minutesUntil)

        val expired = TransitLiveUpdatePolicy.selectDepartureForLiveUpdate(
            mode = TransitLiveUpdateMode.PINNED_ONLY,
            station = "Zorneding",
            upcoming = listOf(resolved(sample, minutesUntil = 35)),
            pinned = pin.copy(expiresAtMs = nowMs - 1_000L),
            dndActive = false,
            nowZoned = nowZoned,
            dismissedUntilMs = 0L,
            nowMs = nowMs,
        )
        assertNull(expired)
    }

    @Test
    fun commuteHoursModeRespectsWeekdayWindowsDndAndDismissCooldown() {
        val berlin = ZoneId.of("Europe/Berlin")
        val monMorning = ZonedDateTime.of(2027, 1, 4, 8, 15, 0, 0, berlin)
        val monMidday = ZonedDateTime.of(2027, 1, 4, 13, 0, 0, 0, berlin)
        val satMorning = ZonedDateTime.of(2027, 1, 2, 8, 15, 0, 0, berlin)

        assertTrue(TransitLiveUpdatePolicy.isCommuteWindow(monMorning))
        assertFalse(TransitLiveUpdatePolicy.isCommuteWindow(monMidday))
        assertFalse(TransitLiveUpdatePolicy.isCommuteWindow(satMorning))

        val ms = monMorning.toInstant().toEpochMilli()
        assertTrue(TransitLiveUpdatePolicy.shouldAutoPublish(TransitLiveUpdateMode.COMMUTE_HOURS, false, monMorning, 0L, ms))
        assertFalse(TransitLiveUpdatePolicy.shouldAutoPublish(TransitLiveUpdateMode.COMMUTE_HOURS, true, monMorning, 0L, ms))
        assertFalse(TransitLiveUpdatePolicy.shouldAutoPublish(TransitLiveUpdateMode.COMMUTE_HOURS, false, monMorning, ms + 60_000L, ms))
        assertFalse(TransitLiveUpdatePolicy.shouldAutoPublish(TransitLiveUpdateMode.OFF, false, monMorning, 0L, ms))
    }
}
