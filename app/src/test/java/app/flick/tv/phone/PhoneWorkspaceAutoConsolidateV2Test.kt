// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneWorkspaceAutoConsolidateV2Test {
    @Test
    fun mergesLegacyPairsPrunesUnconfiguredAndPreservesApps() {
        val state = PhoneWorkspaceState(
            pageCount = 1,
            gridCols = 4,
            gridRows = 5,
            layoutSchemaVersion = 1,
            items = listOf(
                PhoneGridItem.SmartWidgetTile("w1", "WEATHER", page = 0, cellX = 0, cellY = 0, spanX = 2, spanY = 1),
                PhoneGridItem.SmartWidgetTile("w2", "DBF_DEPARTURES", page = 0, cellX = 2, cellY = 0, spanX = 2, spanY = 1),
                PhoneGridItem.SmartWidgetTile("w3", "FINANCE_HUB", page = 0, cellX = 0, cellY = 1, spanX = 2, spanY = 1),
                PhoneGridItem.SmartWidgetTile("w4", "AT_A_GLANCE", page = 0, cellX = 0, cellY = 2, spanX = 4, spanY = 2),
                PhoneGridItem.AppTile("a1", "com.example.chat", page = 0, cellX = 0, cellY = 4),
            ),
        )
        val migrated = PhoneWorkspaceWidgetOps.autoConsolidateAndPruneV2(
            state = state,
            cols = 4,
            rows = 5,
            unconfiguredWidgetIds = setOf("FINANCE_HUB"),
            showTopSmartSpace = true,
            miniPlayerActive = true,
        )
        assertEquals(PhoneWorkspaceWidgetOps.LAYOUT_SCHEMA_V2, migrated.layoutSchemaVersion)
        assertTrue(migrated.items.any { it is PhoneGridItem.SmartWidgetTile && it.widgetId == "WEATHER_TRANSIT" })
        assertFalse(migrated.items.any { it is PhoneGridItem.SmartWidgetTile && it.widgetId == "FINANCE_HUB" })
        assertFalse(migrated.items.any { it is PhoneGridItem.SmartWidgetTile && it.widgetId == "AT_A_GLANCE" })
        assertTrue(migrated.items.any { it is PhoneGridItem.AppTile && it.packageName == "com.example.chat" })

        // Idempotent: second run returns state untouched.
        val modified = migrated.copy(
            items = migrated.items + PhoneGridItem.SmartWidgetTile("w5", "FINANCE_HUB", page = 0, cellX = 2, cellY = 4, spanX = 2, spanY = 1),
        )
        val secondPass = PhoneWorkspaceWidgetOps.autoConsolidateAndPruneV2(
            state = modified,
            cols = 4,
            rows = 5,
            unconfiguredWidgetIds = setOf("FINANCE_HUB"),
            showTopSmartSpace = true,
            miniPlayerActive = true,
        )
        assertEquals(modified.items.size, secondPass.items.size)
    }
}
