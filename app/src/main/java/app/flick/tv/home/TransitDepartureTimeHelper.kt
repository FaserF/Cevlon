// SPDX-License-Identifier: MIT
package app.flick.tv.home

import de.faserf.integration.transit.TransitDeparture
import de.faserf.integration.transit.TransitLocationResolver
import de.faserf.integration.transit.TransitReachability
import de.faserf.integration.transit.TransitStationBoard
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/**
 * Pure JVM helper computing exact effective departure clock times (`scheduled + delay`),
 * live countdown minutes against wall clock (with midnight wraparound), and strict eviction
 * of past departures and stale cached station boards.
 */
internal object TransitDepartureTimeHelper {
    const val MAX_BOARD_CACHE_AGE_MS = 90 * 60_000L
    private const val MINUTES_PER_DAY = 24 * 60
    private const val HALF_DAY_MINUTES = 12 * 60
    private val HHMM_REGEX = Regex("""^(\d{1,2}):(\d{2})$""")

    data class ResolvedDeparture(
        val departure: TransitDeparture,
        val effectiveClockTime: String,
        val delayMinutes: Int,
        val minutesUntil: Int,
        val compactLabel: String,
        val delayBadge: String,
    )

    fun isBoardCacheExpired(
        fetchedAtMs: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean = fetchedAtMs > 0L && (nowMs - fetchedAtMs) > MAX_BOARD_CACHE_AGE_MS

    fun resolveUpcoming(
        departures: List<TransitDeparture>,
        fetchedAtMs: Long = 0L,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        german: Boolean = false,
    ): List<ResolvedDeparture> {
        if (departures.isEmpty() || isBoardCacheExpired(fetchedAtMs, nowMs)) {
            return emptyList()
        }
        val nowZoned = Instant.ofEpochMilli(nowMs).atZone(zoneId)
        val nowMinOfDay = nowZoned.hour * 60 + nowZoned.minute
        val elapsedSinceFetchMin = if (fetchedAtMs > 0L && nowMs >= fetchedAtMs) {
            ((nowMs - fetchedAtMs) / 60_000L).toInt()
        } else {
            0
        }

        return departures.mapNotNull { dep ->
            val delayMin = dep.delayDepartureMinutes.coerceAtLeast(0)
            val schedMinOfDay = parseHourMinute(dep.scheduledDeparture)
            val computed: Pair<String, Int>? = when {
                schedMinOfDay != null -> {
                    val effectiveMinOfDay = (schedMinOfDay + delayMin) % MINUTES_PER_DAY
                    val clock = formatHourMinute(effectiveMinOfDay)
                    val rawDelta = effectiveMinOfDay - nowMinOfDay
                    val delta = when {
                        rawDelta < -HALF_DAY_MINUTES -> rawDelta + MINUTES_PER_DAY
                        rawDelta > HALF_DAY_MINUTES -> rawDelta - MINUTES_PER_DAY
                        else -> rawDelta
                    }
                    clock to delta
                }
                dep.minutesUntilDeparture != null -> {
                    val delta = (dep.minutesUntilDeparture ?: 0) - elapsedSinceFetchMin
                    val targetZoned = Instant.ofEpochMilli(nowMs + delta * 60_000L).atZone(zoneId)
                    val clock = formatHourMinute(targetZoned.hour * 60 + targetZoned.minute)
                    clock to delta
                }
                else -> null
            }
            val (clockTime, minutesUntil) = computed ?: return@mapNotNull null
            if (minutesUntil < 0) return@mapNotNull null

            val train = dep.train.trim()
            val compactLabel = listOf(train, clockTime).filter(String::isNotBlank).joinToString(" · ")
            val delayBadge = when {
                dep.isCancelled -> if (german) "Ausfall" else "Cancelled"
                delayMin > 0 -> "+$delayMin"
                else -> ""
            }
            ResolvedDeparture(
                departure = dep.copy(minutesUntilDeparture = minutesUntil),
                effectiveClockTime = clockTime,
                delayMinutes = delayMin,
                minutesUntil = minutesUntil,
                compactLabel = compactLabel,
                delayBadge = delayBadge,
            )
        }.sortedBy { it.minutesUntil }
    }

    fun pickPrimaryNext(upcoming: List<ResolvedDeparture>): ResolvedDeparture? =
        upcoming.firstOrNull { !it.departure.isCancelled } ?: upcoming.firstOrNull()

    fun selectDisplayDepartures(
        board: TransitStationBoard,
        walkMinutes: Int,
        german: Boolean,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        maxItems: Int = 3,
    ): List<TransitDeparture> {
        val upcoming = resolveUpcoming(board.departures, board.fetchedAtMs, nowMs, zoneId, german)
        if (upcoming.isEmpty()) return emptyList()
        val liveDeps = upcoming.map { it.departure }
        val groups = TransitLocationResolver.groupByDirection(liveDeps, german)
        val reachableByDir = groups.mapNotNull { group ->
            group.departures.firstOrNull { dep ->
                val reach = TransitLocationResolver.computeWalkAdvice(dep, walkMinutes, german).reachability
                reach != TransitReachability.UNREACHABLE
            }
        }.take(maxItems)
        if (reachableByDir.isNotEmpty()) return reachableByDir
        return liveDeps.filterNot { it.isCancelled }.ifEmpty { liveDeps }.take(maxItems)
    }

    private fun parseHourMinute(raw: String): Int? {
        val trimmed = raw.trim()
        val match = HHMM_REGEX.matchEntire(trimmed) ?: return null
        val hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour * 60 + minute
    }

    private fun formatHourMinute(totalMinutes: Int): String {
        val norm = ((totalMinutes % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY
        return String.format(Locale.US, "%02d:%02d", norm / 60, norm % 60)
    }
}
