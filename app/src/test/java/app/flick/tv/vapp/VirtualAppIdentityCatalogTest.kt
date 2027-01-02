// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.vapp

import app.flick.tv.AliasIconManager
import de.faserf.virtualapps.VirtualAppRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualAppIdentityCatalogTest {
    @Test
    fun allRegisteredSubAppsHaveUniqueDedicatedHostEntries() {
        val entries = VirtualAppIdentityCatalog.allEntries
        assertEquals(33, entries.size)
        assertEquals(entries.size, entries.map { it.canonicalId }.toSet().size)
        assertEquals(entries.size, entries.map { it.activityClass }.toSet().size)
        assertEquals(entries.size, entries.map { it.taskAffinity }.toSet().size)

        VirtualAppRegistry.allSubApps.forEach { app ->
            val resolved = VirtualAppIdentityCatalog.resolve(app.id)
            assertNotNull("Expected catalog entry for ${app.id}", resolved)
            assertEquals(app.id, resolved!!.canonicalId)
            assertTrue("Expected non-blank label for ${app.id}", resolved.label.isNotBlank())
            assertTrue("Expected non-zero iconRes for ${app.id}", resolved.iconRes != 0)
            assertEquals(resolved.iconRes, AliasIconManager.iconResFor(app.id))
        }
    }

    @Test
    fun utilitySurfacesAndLegacyAliasesResolveCleanly() {
        val expected = mapOf(
            "private_dns" to "private_dns",
            "dns" to "private_dns",
            "pc_remote" to "pc_remote",
            "pc-remote" to "pc_remote",
            "notification_blocker" to "notification_blocker",
            "notification_channels" to "notification_blocker",
            "issue_reporter" to "issue_reporter",
            "diagnostics" to "issue_reporter",
            "tailscale" to "tailscale",
            "ai_notifications" to "ai_notifications",
            "cinema" to "media",
            "video" to "media",
            "streaming_hub" to "media",
            "routines" to "automations",
            "dbf_departures" to "transit",
            "pwa_manager" to "pwa_host",
        )
        expected.forEach { (raw, canonical) ->
            val entry = VirtualAppIdentityCatalog.resolve(raw)
            assertNotNull("Expected entry for $raw", entry)
            assertEquals("Mismatch for $raw", canonical, entry!!.canonicalId)
        }
    }
}
