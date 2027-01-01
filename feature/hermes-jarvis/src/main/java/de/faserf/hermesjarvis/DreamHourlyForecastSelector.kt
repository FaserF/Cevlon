// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hermesjarvis

import kotlin.math.roundToInt

/**
 * Selects 3–4 upcoming hourly weather forecast slots dynamically distributed across the
 * remaining hours of the current day, rolling smoothly into next-day hours late at night.
 */
object DreamHourlyForecastSelector {
    private val HOUR_REGEX = Regex("^\\s*(\\d{1,2}):\\d{2}")

    fun select(
        entries: List<TvDreamHourlyForecast>,
        currentHour: Int,
        maxSlots: Int = 4,
    ): List<TvDreamHourlyForecast> {
        if (maxSlots <= 0 || entries.isEmpty()) return emptyList()
        val cleaned = entries
            .map { it.copy(time = it.time.trim(), icon = it.icon.trim(), temp = it.temp.trim()) }
            .filter { it.time.isNotEmpty() && it.temp.isNotEmpty() }
            .distinctBy { it.time }
        if (cleaned.isEmpty()) return emptyList()

        val parsed = cleaned.mapNotNull { entry ->
            val hour = HOUR_REGEX.find(entry.time)?.groupValues?.get(1)?.toIntOrNull()
            if (hour != null && hour in 0..23) hour to entry else null
        }
        if (parsed.isEmpty()) return cleaned.take(maxSlots)

        val safeCur = currentHour.coerceIn(0, 23)
        val remainingToday = parsed.filter { it.first > safeCur }
            .sortedBy { it.first }
            .distinctBy { it.first }
        val nextDay = parsed.filter { it.first < safeCur }
            .sortedBy { it.first }
            .distinctBy { it.first }

        val picked = when {
            remainingToday.size >= maxSlots -> pickEvenly(remainingToday, maxSlots)
            remainingToday.size >= 3 -> remainingToday
            else -> remainingToday + pickEvenly(nextDay, (maxSlots - remainingToday.size).coerceAtLeast(0))
        }
        return picked.map { it.second }
    }

    private fun <T> pickEvenly(items: List<T>, count: Int): List<T> {
        if (count <= 0 || items.isEmpty()) return emptyList()
        if (count >= items.size) return items
        if (count == 1) return listOf(items.first())
        return (0 until count).map { i ->
            val idx = (i * (items.size - 1).toDouble() / (count - 1))
                .roundToInt()
                .coerceIn(0, items.lastIndex)
            items[idx]
        }
    }
}
