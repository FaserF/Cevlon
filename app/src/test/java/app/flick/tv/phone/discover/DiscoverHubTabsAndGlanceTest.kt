// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import app.flick.tv.phone.DiscoverModuleId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverHubTabsAndGlanceTest {
    @Test
    fun newsTabOwnsGoogleNewsAndForYouDoesNotDuplicateIt() {
        val all = DiscoverModuleId.entries
        assertEquals(listOf(DiscoverModuleId.GOOGLE_NEWS), modulesForDiscoverTab(DiscoverHubTab.NEWS, all))
        assertTrue(DiscoverModuleId.GOOGLE_NEWS !in modulesForDiscoverTab(DiscoverHubTab.FOR_YOU, all))
    }

    @Test
    fun atAGlanceRanksActiveAlertsAndLightsAbovePassiveModules() {
        val ranked = rankAtAGlanceCards(
            hasLiveUpdates = true,
            activeLightsCount = 3,
            hasWeatherOrTransit = true,
            hasCalendarOrAlarm = true,
            hasMedia = true,
            hasNews = true,
            hasAiOrDevice = true,
        )
        assertEquals(GlanceCardKind.LIVE_UPDATES, ranked.first())
        assertEquals(GlanceCardKind.SMART_HOME, ranked[1])
        assertEquals(GlanceCardKind.AI_TOOLS, ranked.last())
    }
}
