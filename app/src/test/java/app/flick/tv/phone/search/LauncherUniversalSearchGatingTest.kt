// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.phone.search

import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.search.QueryIntentRouter
import de.faserf.search.SearchActionKind
import de.faserf.search.UniversalSearchEngine
import de.faserf.search.UniversalSearchEngineConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherUniversalSearchGatingTest {
    @Test
    fun defaultConfigEnforcesFourCharExternalGateAndDebounce() {
        val cfg = UniversalSearchEngineConfig()
        assertEquals(4, cfg.externalMinQueryLength)
        assertEquals(280L, cfg.externalDebounceMs)
        assertEquals(2, cfg.explicitExternalMinQueryLength)
        assertEquals(200L, cfg.explicitExternalDebounceMs)
    }

    @Test
    fun phoneSmartHomeFilterStrictlyExcludesHiddenConfigDiagnosticAndInfisical() {
        val sample = listOf(
            HaLiveEntity("light.kitchen", "light", "Küche", "on", "100%", areaName = "Küche"),
            HaLiveEntity("switch.infisical_prod", "switch", "Infisical (prod:/homeassistant)", "on", "ON"),
            HaLiveEntity("light.hidden", "light", "Hidden", "on", "ON", hiddenBy = "user"),
            HaLiveEntity("switch.cfg", "switch", "Config Switch", "on", "ON", entityCategory = "config"),
            HaLiveEntity("switch.diag", "switch", "Diag Switch", "on", "ON", entityCategory = "diagnostic"),
            HaLiveEntity("scene.relax", "scene", "Entspannen", "scening", "READY"),
        )
        val filtered = PhoneSmartHomeSearchProvider.filterInteractiveDevices(sample, showHidden = true)
        val ids = filtered.map { it.entityId }.toSet()
        assertTrue("light.kitchen" in ids)
        assertTrue("scene.relax" in ids)
        assertFalse("switch.infisical_prod" in ids)
        assertFalse("light.hidden" in ids)
        assertFalse("switch.cfg" in ids)
        assertFalse("switch.diag" in ids)
    }

    @Test
    fun actionRouterHidesBarBelowFourCharsAndSuppressesGeminiForShortOrFreshQueries() {
        assertFalse(QueryIntentRouter.recommend("hom", "hom").showBar)
        val short = QueryIntentRouter.recommend("maps", "maps")
        assertTrue(short.showBar)
        assertFalse(SearchActionKind.GEMINI in short.allActions)
        assertEquals(SearchActionKind.GOOGLE_WEB, QueryIntentRouter.recommend("wetter heute", "wetter heute").primary)
        assertEquals(SearchActionKind.HA_ASSIST, QueryIntentRouter.recommend("schalte licht an", "schalte licht an").primary)
        assertEquals(
            SearchActionKind.GEMINI,
            QueryIntentRouter.recommend(
                "erkläre den unterschied zwischen kotlin coroutines und threads ausführlich",
                "erkläre den unterschied zwischen kotlin coroutines und threads ausführlich",
            ).primary,
        )
    }

    @Test
    fun topHitThresholdIsStrict() {
        assertTrue(UniversalSearchEngine.TOP_HIT_THRESHOLD >= 112.0)
    }
}
