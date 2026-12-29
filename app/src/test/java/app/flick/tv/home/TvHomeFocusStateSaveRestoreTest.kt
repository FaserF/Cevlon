// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import org.junit.Assert.assertEquals
import org.junit.Test

class TvHomeFocusStateSaveRestoreTest {
    @Test
    fun serializeAndRestorePreservesActiveRowAndPerRowKeys() {
        val state = TvHomeFocusState("your_apps")
        state.onItemFocused("your_apps", "app:org.jellyfin.androidtv", 2, recordReturn = true)
        state.onItemFocused("continue_watching", "show:42", 1, recordReturn = true)
        state.onItemFocused("jellyfin_recs", "jfrec:abc", 0, recordReturn = true)

        val serialized = state.serializeForSave()
        val restored = TvHomeFocusState.restoreFromSaved(serialized)

        assertEquals("jellyfin_recs", restored.activeRowKey)
        assertEquals("app:org.jellyfin.androidtv", restored.lastFocusedKeyByRow["your_apps"])
        assertEquals("show:42", restored.lastFocusedKeyByRow["continue_watching"])
        assertEquals("jfrec:abc", restored.lastFocusedKeyByRow["jellyfin_recs"])
    }

    @Test
    fun restoreHandlesNullOrMalformedPayload() {
        assertEquals("your_apps", TvHomeFocusState.restoreFromSaved(null).activeRowKey)
        assertEquals("your_apps", TvHomeFocusState.restoreFromSaved("   ").activeRowKey)
        val partial = TvHomeFocusState.restoreFromSaved("continue_watching|badentry|your_apps=app:com.test")
        assertEquals("continue_watching", partial.activeRowKey)
        assertEquals("app:com.test", partial.lastFocusedKeyByRow["your_apps"])
    }
}
