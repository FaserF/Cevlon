// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NsdResolveCompatTest {
    @Test fun sanitizeAttributesReturnsEmptyForNullMap() {
        assertTrue(NsdResolveCompat.sanitizeAttributes(null).isEmpty())
    }

    @Test fun sanitizeAttributesStripsNullKeysAndNullValues() {
        val raw = LinkedHashMap<String?, ByteArray?>().apply {
            put("fn", "Living Room".toByteArray(Charsets.UTF_8))
            put("flag", null)
            put(null, "orphan".toByteArray(Charsets.UTF_8))
            put("rm", "Bedroom".toByteArray(Charsets.UTF_8))
        }
        val clean = NsdResolveCompat.sanitizeAttributes(raw)
        assertEquals(setOf("fn", "rm"), clean.keys)
        assertEquals("Living Room", clean["fn"]?.toString(Charsets.UTF_8))
        assertEquals("Bedroom", clean["rm"]?.toString(Charsets.UTF_8))
    }
}
