package app.flick.tv.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartWidgetModelsTest {
    @Test fun atAGlanceAnchorsFirstByDefault() {
        val ranked = rankSmartWidgets(SmartWidgetContext(hourOfDay = 14))
        assertEquals(SmartWidgetId.AT_A_GLANCE, ranked.first())
        assertEquals(SmartWidgetId.entries.size, ranked.size)
    }

    @Test fun activeAlertBoostsHomeControlsDirectlyBelowHero() {
        val ranked = rankSmartWidgets(SmartWidgetContext(hourOfDay = 10, hasActiveAlert = true))
        assertEquals(SmartWidgetId.AT_A_GLANCE, ranked[0])
        assertEquals(SmartWidgetId.HOME_CONTROLS, ranked[1])
    }

    @Test fun activeMediaBoostsNowPlayingWidget() {
        val ranked = rankSmartWidgets(SmartWidgetContext(hourOfDay = 14, isMediaPlaying = true))
        assertEquals(SmartWidgetId.AT_A_GLANCE, ranked[0])
        assertEquals(SmartWidgetId.MEDIA_NOW_PLAYING, ranked[1])
    }

    @Test fun pinnedAndManualOrderOverrideContextualRanking() {
        val prefs = SmartWidgetPrefs(
            pinnedIds = setOf(SmartWidgetId.QUICK_ACTIONS, SmartWidgetId.WEATHER),
            manualOrder = listOf(SmartWidgetId.QUICK_ACTIONS, SmartWidgetId.WEATHER),
        )
        val ranked = rankSmartWidgets(SmartWidgetContext(hourOfDay = 20, hasActiveAlert = true), prefs)
        assertEquals(SmartWidgetId.QUICK_ACTIONS, ranked[0])
        assertEquals(SmartWidgetId.WEATHER, ranked[1])
    }

    @Test fun hiddenWidgetsAreExcluded() {
        val prefs = SmartWidgetPrefs(hiddenIds = setOf(SmartWidgetId.CALENDAR, SmartWidgetId.AT_A_GLANCE))
        val ranked = rankSmartWidgets(SmartWidgetContext(hourOfDay = 9, hasUpcomingEvent = true), prefs)
        assertFalse(SmartWidgetId.CALENDAR in ranked)
        assertFalse(SmartWidgetId.AT_A_GLANCE in ranked)
        assertTrue(SmartWidgetId.WEATHER in ranked)
    }

    @Test fun greetingResKeyCoversAllHours() {
        assertEquals("morning", greetingResKey(6))
        assertEquals("afternoon", greetingResKey(13))
        assertEquals("evening", greetingResKey(19))
        assertEquals("night", greetingResKey(23))
        assertEquals("night", greetingResKey(2))
    }

    @Test fun partitionsUnconfiguredIntegrationsAndHonorsPins() {
        val ordered = rankSmartWidgets(SmartWidgetContext(hourOfDay = 14))
        val part = partitionSmartWidgets(
            orderedIds = ordered,
            configuredIds = setOf(SmartWidgetId.OPENWRT),
            pinnedIds = setOf(SmartWidgetId.TAILSCALE),
        )
        assertTrue(SmartWidgetId.AT_A_GLANCE in part.active)
        assertTrue(SmartWidgetId.OPENWRT in part.active)
        assertTrue(SmartWidgetId.TAILSCALE in part.active)
        assertTrue(SmartWidgetId.PAPERLESS_NGX in part.unconfigured)
        assertFalse(SmartWidgetId.PAPERLESS_NGX in part.active)
    }

    @Test fun fallbackLabelsNeverExposeRawEnumNamesOrEmptySubtitles() {
        for (id in SmartWidgetId.entries) {
            val enTitle = widgetFallbackTitle(id, german = false)
            val deTitle = widgetFallbackTitle(id, german = true)
            val enSub = widgetFallbackSubtitle(id, german = false)
            val deSub = widgetFallbackSubtitle(id, german = true)
            assertFalse("Raw enum title for $id", enTitle.contains('_'))
            assertFalse("Raw enum DE title for $id", deTitle.contains('_'))
            assertTrue("Empty EN subtitle for $id", enSub.isNotBlank())
            assertTrue("Empty DE subtitle for $id", deSub.isNotBlank())
        }
    }
}
