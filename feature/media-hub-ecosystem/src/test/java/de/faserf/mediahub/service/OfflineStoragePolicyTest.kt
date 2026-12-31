// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import org.junit.Assert.assertEquals
import org.junit.Test

class OfflineStoragePolicyTest {
    private val mb = 1024L * 1024L

    @Test
    fun `clamps budget between 256MB and 5120MB with zero unlimited`() {
        assertEquals(0L, OfflineStoragePolicy.clampBudgetBytes(0L))
        assertEquals(0L, OfflineStoragePolicy.clampBudgetBytes(-1L))
        assertEquals(256L * mb, OfflineStoragePolicy.clampBudgetBytes(10L * mb))
        assertEquals(512L * mb, OfflineStoragePolicy.clampBudgetBytes(512L * mb))
        assertEquals(5120L * mb, OfflineStoragePolicy.clampBudgetBytes(9999L * mb))
    }

    @Test
    fun `summarizes pinned vs evictable bytes and formats MB`() {
        val snap = OfflineStoragePolicy.summarizeEntries(
            entries = listOf("a" to 64L * mb, "b" to 32L * mb, "c" to -5L),
            pinnedKeys = setOf("a"),
            budgetBytes = 256L * mb,
        )
        assertEquals(96L * mb, snap.usedBytes)
        assertEquals(64L * mb, snap.pinnedBytes)
        assertEquals(32L * mb, snap.evictableBytes)
        assertEquals(3, snap.entryCount)
        assertEquals(0.375f, snap.usageFraction, 0.001f)
        assertEquals("64.0 MB", OfflineStorageSnapshot.formatMb(snap.pinnedBytes))
        assertEquals("0.0 MB", OfflineStorageSnapshot.formatMb(-100L))
        assertEquals("Unlimited", OfflineStorageSnapshot.formatBudgetMb(0L))
        assertEquals("1.0 GB", OfflineStorageSnapshot.formatBudgetMb(1024L * mb))
    }
}
