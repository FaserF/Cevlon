// SPDX-License-Identifier: MIT
package app.flick.tv.home

import de.faserf.integration.transit.TransitDeparture
import de.faserf.integration.transit.TransitStationBoard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class TransitDepartureTimeHelperTest {
    private val berlin = ZoneId.of("Europe/Berlin")

    private fun epochAt(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, berlin).toInstant().toEpochMilli()

    @Test
    fun filtersOutPastDepartureWithoutDelay() {
        val now = epochAt(2026, 12, 30, 9, 59)
        val deps = listOf(
            TransitDeparture(train = "S6", destination = "Köln-Nippes", scheduledDeparture = "09:58", minutesUntilDeparture = null),
            TransitDeparture(train = "S6", destination = "Essen Hbf", scheduledDeparture = "10:05", minutesUntilDeparture = null),
        )
        val resolved = TransitDepartureTimeHelper.resolveUpcoming(deps, fetchedAtMs = now, nowMs = now, zoneId = berlin)
        assertEquals(1, resolved.size)
        assertEquals("10:05", resolved.first().effectiveClockTime)
        assertEquals(6, resolved.first().minutesUntil)
        assertEquals("S6 · 10:05", resolved.first().compactLabel)
        assertEquals("", resolved.first().delayBadge)
    }

    @Test
    fun keepsDelayedDepartureWhoseScheduledTimeIsPast() {
        val now = epochAt(2026, 12, 30, 9, 59)
        val deps = listOf(
            TransitDeparture(
                train = "S6",
                destination = "Düsseldorf Hbf",
                scheduledDeparture = "09:58",
                delayDepartureMinutes = 5,
                minutesUntilDeparture = null,
            ),
        )
        val resolved = TransitDepartureTimeHelper.resolveUpcoming(deps, fetchedAtMs = now, nowMs = now, zoneId = berlin)
        assertEquals(1, resolved.size)
        assertEquals("10:03", resolved.first().effectiveClockTime)
        assertEquals(4, resolved.first().minutesUntil)
        assertEquals("+5", resolved.first().delayBadge)
        assertEquals(4, resolved.first().departure.minutesUntilDeparture)
    }

    @Test
    fun handlesMidnightWraparoundForUpcomingAndPastTrains() {
        val lateNight = epochAt(2026, 12, 30, 23, 58)
        val delayedPastMidnight = TransitDeparture(
            train = "RE1",
            destination = "Aachen",
            scheduledDeparture = "23:55",
            delayDepartureMinutes = 10,
        )
        val upcoming = TransitDepartureTimeHelper.resolveUpcoming(
            listOf(delayedPastMidnight),
            fetchedAtMs = lateNight,
            nowMs = lateNight,
            zoneId = berlin,
        )
        assertEquals(1, upcoming.size)
        assertEquals("00:05", upcoming.first().effectiveClockTime)
        assertEquals(7, upcoming.first().minutesUntil)

        val afterMidnight = epochAt(2026, 12, 31, 0, 5)
        val staleBeforeMidnight = TransitDeparture(train = "RE1", destination = "Aachen", scheduledDeparture = "23:55")
        val afterResolved = TransitDepartureTimeHelper.resolveUpcoming(
            listOf(staleBeforeMidnight),
            fetchedAtMs = lateNight,
            nowMs = afterMidnight,
            zoneId = berlin,
        )
        assertTrue(afterResolved.isEmpty())
    }

    @Test
    fun dropsStaleCachedBoardOlderThanMaxAge() {
        val now = epochAt(2026, 12, 30, 10, 0)
        val staleFetch = now - (2 * 60 * 60_000L)
        val deps = listOf(TransitDeparture(train = "S6", destination = "Köln", scheduledDeparture = "10:15"))
        assertTrue(TransitDepartureTimeHelper.isBoardCacheExpired(staleFetch, now))
        assertTrue(TransitDepartureTimeHelper.resolveUpcoming(deps, fetchedAtMs = staleFetch, nowMs = now, zoneId = berlin).isEmpty())
    }

    @Test
    fun subtractsElapsedMinutesForCountdownOnlyFallback() {
        val fetched = epochAt(2026, 12, 30, 9, 50)
        val now = epochAt(2026, 12, 30, 9, 59)
        val deps = listOf(
            TransitDeparture(train = "S1", destination = "Past", scheduledDeparture = "", minutesUntilDeparture = 5),
            TransitDeparture(train = "S6", destination = "Upcoming", scheduledDeparture = "", minutesUntilDeparture = 15),
        )
        val resolved = TransitDepartureTimeHelper.resolveUpcoming(deps, fetchedAtMs = fetched, nowMs = now, zoneId = berlin)
        assertEquals(1, resolved.size)
        assertEquals("S6", resolved.first().departure.train)
        assertEquals(6, resolved.first().minutesUntil)
        assertEquals("10:05", resolved.first().effectiveClockTime)
    }

    @Test
    fun pickPrimaryNextSkipsCancelledDepartureWhenAlternativeExists() {
        val now = epochAt(2026, 12, 30, 9, 59)
        val deps = listOf(
            TransitDeparture(train = "S6", destination = "Köln", scheduledDeparture = "10:01", isCancelled = true),
            TransitDeparture(train = "S6", destination = "Köln", scheduledDeparture = "10:11", isCancelled = false),
        )
        val resolved = TransitDepartureTimeHelper.resolveUpcoming(deps, fetchedAtMs = now, nowMs = now, zoneId = berlin, german = true)
        assertEquals("Ausfall", resolved.first().delayBadge)
        val primary = TransitDepartureTimeHelper.pickPrimaryNext(resolved)
        assertEquals("10:11", primary?.effectiveClockTime)
    }

    @Test
    fun selectDisplayDeparturesReturnsLiveReachableSubset() {
        val now = epochAt(2026, 12, 30, 9, 59)
        val board = TransitStationBoard(
            station = "Testbahnhof",
            departures = listOf(
                TransitDeparture(train = "S6", destination = "Köln", scheduledDeparture = "09:58"),
                TransitDeparture(train = "S6", destination = "Köln", scheduledDeparture = "10:01"),
                TransitDeparture(train = "S6", destination = "Köln", scheduledDeparture = "10:09"),
                TransitDeparture(train = "S1", destination = "Düsseldorf", scheduledDeparture = "10:12"),
            ),
            fetchedAtMs = now,
        )
        val selected = TransitDepartureTimeHelper.selectDisplayDepartures(board, walkMinutes = 5, german = true, nowMs = now, zoneId = berlin)
        assertEquals(listOf("10:09", "10:12"), selected.map { it.scheduledDeparture })
    }
}
