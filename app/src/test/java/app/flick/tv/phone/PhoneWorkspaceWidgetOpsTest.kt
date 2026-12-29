// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneWorkspaceWidgetOpsTest {
    @Test
    fun dedupesAtAGlanceOnlyWhenTopHeaderActive() {
        val state = PhoneWorkspaceState(
            pageCount = 1,
            items = listOf(
                PhoneGridItem.SmartWidgetTile("aag", "AT_A_GLANCE", page = 0, cellX = 0, cellY = 0, spanX = 4, spanY = 1),
                PhoneGridItem.SmartWidgetTile("wx", "WEATHER", page = 0, cellX = 0, cellY = 1, spanX = 2, spanY = 1),
            ),
        )
        assertEquals(2, PhoneWorkspaceWidgetOps.dedupeRedundantAtAGlance(state, showTopSmartSpace = false).items.size)
        val deduped = PhoneWorkspaceWidgetOps.dedupeRedundantAtAGlance(state, showTopSmartSpace = true)
        assertEquals(1, deduped.items.size)
        assertEquals("wx", deduped.items.first().id)
    }

    @Test
    fun mergesTwoSmartWidgetsIntoStack() {
        val state = PhoneWorkspaceState(
            pageCount = 1,
            items = listOf(
                PhoneGridItem.SmartWidgetTile("w1", "WEATHER", page = 0, cellX = 0, cellY = 0, spanX = 2, spanY = 1),
                PhoneGridItem.SmartWidgetTile("w2", "DBF_DEPARTURES", page = 0, cellX = 2, cellY = 0, spanX = 2, spanY = 1),
            ),
        )
        val merged = PhoneWorkspaceWidgetOps.mergeIntoWidgetStack(state, "w1", "w2")
        assertEquals(1, merged.items.size)
        val tile = merged.items.first() as PhoneGridItem.SmartWidgetTile
        assertTrue(tile.configJson.contains("WEATHER"))
        assertTrue(tile.configJson.contains("DBF_DEPARTURES"))
    }
}
