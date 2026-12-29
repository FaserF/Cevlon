// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargingAmbientPriorityModelTest {
    @Test
    fun surfacesAlertsAlarmEtaAndGermanLabels() {
        val display = ChargingAmbientPriorityBuilder.build(
            ChargingAmbientInput(
                batteryPct = 62,
                isCharging = true,
                chargeSourceLabel = "USB",
                chargeEtaLabel = "~25 Min.",
                nextAlarmLabel = "06:45",
                weatherWarningText = "Starkregen erwartet",
                agyPendingApprovals = 1,
                breakingNewsHeadline = "Wichtige Nachricht",
                german = true,
            ),
        )
        assertTrue(display.batteryLine.contains("~25 Min."))
        assertFalse(display.isMinimalIdle)
        assertEquals(4, display.priorityItems.size)
        assertEquals("Wetterwarnung", display.priorityItems[0].label)
        assertTrue(display.priorityItems[1].label.contains("1 Freigabe"))
        assertTrue(display.priorityItems.any { it.label == "Wecker 06:45" })
    }

    @Test
    fun standbyNightModeFiltersNoisyPillsAndSurfacesFocusBadge() {
        val display = ChargingAmbientPriorityBuilder.build(
            ChargingAmbientInput(
                batteryPct = 80,
                isCharging = true,
                nextAlarmLabel = "07:00",
                hermesActiveTasks = 3,
                breakingNewsHeadline = "Noisy news",
                mediaTitle = "Late Podcast",
                focusActive = true,
                focusModeLabel = "Sleep",
                focusUntilLabel = "07:00",
                standbyNightMode = true,
                german = false,
            ),
        )
        assertTrue(display.standbyNightMode)
        assertEquals("🌙 Sleep · until 07:00", display.focusLine)
        assertEquals(null, display.mediaLine)
        assertTrue(display.priorityItems.any { it.id == "focus_status" })
        assertTrue(display.priorityItems.any { it.id == "next_alarm" })
        assertFalse(display.priorityItems.any { it.id == "hermes_tasks" })
    }
}
