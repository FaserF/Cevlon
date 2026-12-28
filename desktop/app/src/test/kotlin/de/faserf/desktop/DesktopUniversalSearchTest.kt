// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.search.DesktopUniversalSearchFactory
import de.faserf.search.CusmSearchScorer
import de.faserf.search.SearchResultKind
import de.faserf.search.SearchScope
import de.faserf.search.UniversalSearchEngine
import de.faserf.search.UniversalSearchEngineConfig
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchProvider
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopUniversalSearchTest {
    @Test
    fun externalSearchGatedBelowFourCharsAndPersistsHabits() = runTest {
        val tmp = File.createTempFile("cevlon_search_test_", ".json").apply { deleteOnExit() }
        val p = DesktopUniversalSearchFactory.loadPersonalizer(tmp)
        val item = UniversalSearchItem("desk:route:Settings", SearchResultKind.APP, SearchScope.APPS, "Settings", baseScore = 100.0)
        p.recordSelection(item, "settings")

        val reloaded = DesktopUniversalSearchFactory.loadPersonalizer(tmp)
        assertTrue(reloaded.recentQueries().contains("settings"))
        tmp.delete()

        var remoteCalls = 0
        val remote = object : UniversalSearchProvider {
            override val id = "remote"
            override val scope = SearchScope.MEDIA
            override val isAsync = true
            override suspend fun search(query: de.faserf.search.ParsedSearchQuery): List<UniversalSearchItem> {
                remoteCalls++
                return emptyList()
            }
        }
        val engine = UniversalSearchEngine(
            providers = listOf(remote),
            personalizer = reloaded,
            config = UniversalSearchEngineConfig(
                externalMinQueryLength = 4,
                externalDebounceMs = 1L,
                explicitExternalMinQueryLength = 2,
                explicitExternalDebounceMs = 1L,
            ),
        )
        val shortRes = engine.searchStream("hom").toList()
        assertEquals(0, remoteCalls)
        assertFalse(shortRes[0].isLoadingLive)

        engine.searchStream("home").toList()
        assertEquals(1, remoteCalls)

        engine.searchStream("/med ho").toList()
        assertEquals(2, remoteCalls)
    }

    @Test
    fun cusmScorerHandlesBilingualAliases() {
        assertTrue(CusmSearchScorer.scoreNormalized("einstellungen", "Settings") > 0.0)
        assertTrue(CusmSearchScorer.scoreNormalized("scrum", "Kanban Board") > 0.0)
    }
}
