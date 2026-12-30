// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneWorkspaceConsolidationTest {
    @Test
    fun consolidatesRedundantWidgetGroupsAndDropsDuplicateMediaWidget() {
        val state = PhoneWorkspaceState(
            pageCount = 3,
            items = listOf(
                PhoneGridItem.SmartWidgetTile("w1", "WEATHER", page = 0, cellX = 0, cellY = 1, spanX = 2, spanY = 1),
                PhoneGridItem.SmartWidgetTile("w2", "DBF_DEPARTURES", page = 0, cellX = 2, cellY = 1, spanX = 2, spanY = 1),
                PhoneGridItem.SmartWidgetTile("m1", "MEDIA_NOW_PLAYING", page = 1, cellX = 0, cellY = 1, spanX = 4, spanY = 1),
                PhoneGridItem.SmartWidgetTile("i1", "SHIELD_DNS", page = 2, cellX = 0, cellY = 2, spanX = 2, spanY = 1),
                PhoneGridItem.SmartWidgetTile("i2", "OPENWRT", page = 2, cellX = 2, cellY = 2, spanX = 2, spanY = 1),
                PhoneGridItem.SmartWidgetTile("i3", "FLEET_STATUS", page = 2, cellX = 0, cellY = 3, spanX = 4, spanY = 1),
                PhoneGridItem.SmartWidgetTile("d1", "CALENDAR", titleOverride = "Termine", page = 2, cellX = 0, cellY = 0, spanX = 4, spanY = 1),
                PhoneGridItem.SmartWidgetTile("d2", "PAPERLESS_NGX", page = 2, cellX = 2, cellY = 1, spanX = 2, spanY = 1),
            ),
        )

        val result = PhoneWorkspaceWidgetOps.consolidateRedundantWidgets(state, cols = 4, miniPlayerActive = true)
        val ids = result.items.filterIsInstance<PhoneGridItem.SmartWidgetTile>().map { it.widgetId }.toSet()

        assertTrue("WEATHER_TRANSIT" in ids)
        assertTrue("INFRA_STATUS" in ids)
        assertTrue("DOCS_FINANCE" in ids)
        assertFalse("MEDIA_NOW_PLAYING" in ids)
        assertFalse("WEATHER" in ids)
        assertFalse("DBF_DEPARTURES" in ids)
        assertFalse("SHIELD_DNS" in ids)
        assertFalse("OPENWRT" in ids)
        assertFalse("FLEET_STATUS" in ids)
        assertFalse("CALENDAR" in ids)
        assertFalse("PAPERLESS_NGX" in ids)

        val docs = result.items.filterIsInstance<PhoneGridItem.SmartWidgetTile>().first { it.widgetId == "DOCS_FINANCE" }
        assertEquals("", docs.titleOverride)
        assertEquals(4, docs.spanX)
    }

    @Test
    fun leavesSingleWidgetsAlone() {
        val state = PhoneWorkspaceState(
            pageCount = 1,
            items = listOf(
                PhoneGridItem.SmartWidgetTile("w1", "WEATHER", page = 0, cellX = 0, cellY = 0, spanX = 2, spanY = 1),
                PhoneGridItem.SmartWidgetTile("i1", "OPENWRT", page = 0, cellX = 2, cellY = 0, spanX = 2, spanY = 1),
            ),
        )
        val result = PhoneWorkspaceWidgetOps.consolidateRedundantWidgets(state, cols = 4, miniPlayerActive = false)
        assertEquals(state.items, result.items)
    }
}
