// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import de.faserf.updater.VersionPrecedence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayStoreVersionNormalizationTest {
    @Test
    fun stripsBuildMetadataAndApiLevelSuffix() {
        assertEquals("55.1.15", normalizePlayStoreVersion("55.1.15-34 [0] [PR] 1047245551"))
        assertEquals("54.8.13", normalizePlayStoreVersion("54.8.13-24 [8] [PR] 1040377673"))
        assertEquals("55.1.15", normalizePlayStoreVersion("55.1.15"))
        assertEquals("", normalizePlayStoreVersion("  "))
    }

    @Test
    fun eliminatesPlayStoreSameVersionFalsePositive() {
        val pixelInstalled = normalizePlayStoreVersion("55.1.15-34 [0] [PR] 1047245551")
        val latest = normalizePlayStoreVersion("55.1.15")
        assertFalse(VersionPrecedence.isNewer(latest, pixelInstalled))
    }

    @Test
    fun stillDetectsGenuinePlayStoreUpdate() {
        val tvInstalled = normalizePlayStoreVersion("54.8.13-24 [8] [PR] 1040377673")
        val latest = normalizePlayStoreVersion("55.1.15")
        assertTrue(VersionPrecedence.isNewer(latest, tvInstalled))
        assertTrue(VersionPrecedence.isNewer("55.2.0", normalizePlayStoreVersion("55.1.15-34")))
    }
}
