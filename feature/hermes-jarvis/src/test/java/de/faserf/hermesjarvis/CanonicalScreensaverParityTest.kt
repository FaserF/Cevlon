// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hermesjarvis

import de.faserf.common.screensaver.CanonicalScreensaverFormat
import de.faserf.common.screensaver.CanonicalScreensaverModel
import de.faserf.common.screensaver.CanonicalScreensaverSnapshot
import de.faserf.common.screensaver.ScreensaverKpiSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalScreensaverParityTest {
    @Test
    fun fallbackAndLiveSnapshotsKeepIdenticalCanonicalSlotCounts() {
        val offline = CanonicalScreensaverModel.withPlaceholders(null, german = true)
        val online = CanonicalScreensaverModel.withPlaceholders(
            CanonicalScreensaverSnapshot(
                timeText = "04:20",
                dateText = "Montag, 28. Dez.",
                haConnected = true,
                statusLabel = "LIVE",
                weatherTemp = "6°C",
                weatherCondition = "Bewölkt",
                kpis = listOf(ScreensaverKpiSlot("power", "Leistung", "410 W", "Solar 0 W")),
            ),
            german = true,
        )
        assertEquals(offline.hourlySlots.size, online.hourlySlots.size)
        assertEquals(offline.homeTiles.size, online.homeTiles.size)
        assertEquals(offline.kpis.size, online.kpis.size)
        assertEquals("-", offline.weatherTemp)
        assertEquals("6°C", online.weatherTemp)
        assertEquals("-", online.kpis[1].value)
        assertTrue(offline.homeTiles.all { it.value == "-" })
    }

    @Test
    fun sharedFormatHelpersProduceSafeBurnInOffsets() {
        val (dx, dy) = CanonicalScreensaverFormat.burnInShiftPx(3L, 8f)
        assertTrue(kotlin.math.abs(dx) <= 8f && kotlin.math.abs(dy) <= 8f)
        assertEquals("-", CanonicalScreensaverFormat.valueOrPlaceholder("unavailable"))
    }
}
