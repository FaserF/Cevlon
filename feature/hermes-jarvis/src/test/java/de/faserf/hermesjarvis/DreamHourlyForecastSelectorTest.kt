// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hermesjarvis

import org.junit.Assert.assertEquals
import org.junit.Test

class DreamHourlyForecastSelectorTest {
    private fun hours(range: IntRange, baseTemp: Int = 10): List<TvDreamHourlyForecast> =
        range.map { h ->
            TvDreamHourlyForecast(
                time = "%02d:00".format(h),
                icon = if (h in 6..18) "☀️" else "🌙",
                temp = "${baseTemp + (h % 5)}°",
            )
        }

    @Test
    fun morningSpreadsFourSlotsAcrossEntireRemainingDay() {
        val selected = DreamHourlyForecastSelector.select(hours(0..23), currentHour = 8, maxSlots = 4)
        assertEquals(listOf("09:00", "14:00", "18:00", "23:00"), selected.map { it.time })
    }

    @Test
    fun middaySpreadsFourSlotsFromNextHourToEndOfDay() {
        val selected = DreamHourlyForecastSelector.select(hours(12..23), currentHour = 14, maxSlots = 4)
        assertEquals(listOf("15:00", "18:00", "20:00", "23:00"), selected.map { it.time })
    }

    @Test
    fun eveningReturnsThreeRemainingSlotsWhenOnlyThreeLeft() {
        val selected = DreamHourlyForecastSelector.select(hours(18..23), currentHour = 20, maxSlots = 4)
        assertEquals(listOf("21:00", "22:00", "23:00"), selected.map { it.time })
    }

    @Test
    fun lateNightRollsOverIntoNextDayToFillFourSlots() {
        val entries = hours(22..23) + hours(0..11)
        val selected = DreamHourlyForecastSelector.select(entries, currentHour = 22, maxSlots = 4)
        assertEquals(listOf("23:00", "00:00", "06:00", "11:00"), selected.map { it.time })
    }

    @Test
    fun deduplicatesAndDropsBlankEntries() {
        val entries = listOf(
            TvDreamHourlyForecast("", "☀️", "10°"),
            TvDreamHourlyForecast("16:00", "☀️", ""),
            TvDreamHourlyForecast("16:00", "☀️", "15°"),
            TvDreamHourlyForecast("16:00", "🌧", "14°"),
            TvDreamHourlyForecast("19:00", "⛅", "12°"),
            TvDreamHourlyForecast("22:00", "🌙", "9°"),
        )
        val selected = DreamHourlyForecastSelector.select(entries, currentHour = 14, maxSlots = 4)
        assertEquals(listOf("16:00", "19:00", "22:00"), selected.map { it.time })
        assertEquals("15°", selected.first().temp)
    }
}
