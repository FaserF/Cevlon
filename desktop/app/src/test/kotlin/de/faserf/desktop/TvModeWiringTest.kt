// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.linux.TvOsBootstrapConfig
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.tvshell.AdaptiveUiMode
import de.faserf.tvshell.DeviceCapabilities
import de.faserf.tvshell.ResolvedSurfaceMode
import de.faserf.tvshell.UiModePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class TvModeWiringTest {
    @Test
    fun `cli parses tv-os, oobe, ui-mode, and bootstrap flags`() {
        val parsed = Cli.parse(arrayOf("--tv-os", "--oobe", "--ui-mode=desktop", "--bootstrap=/tmp/bs.json"))
        assertTrue(parsed.tvOs)
        assertTrue(parsed.fullscreen)
        assertTrue(parsed.forceOobe)
        assertEquals("desktop", parsed.uiModeOverride)
        assertEquals(java.nio.file.Path.of("/tmp/bs.json"), parsed.bootstrapPath)
    }

    @Test
    fun `bootstrap config loads hub, ha, mqtt, and skip_oobe`() {
        val tmp = Files.createTempFile("cevlon-bs", ".json")
        try {
            Files.writeString(
                tmp,
                """
                {
                  "hub_url": "https://hub.example.invalid",
                  "ha_url": "http://supervisor/core",
                  "preset": "default",
                  "receiver_name": "Living Room TV",
                  "skip_oobe": true
                }
                """.trimIndent(),
            )
            val cfg = TvOsBootstrapConfig.load(tmp)
            assertNotNull(cfg)
            assertTrue(cfg!!.isProvisioned)
            assertEquals("https://hub.example.invalid", cfg.hubUrl)
            assertEquals("http://supervisor/core", cfg.haUrl)
            assertTrue(cfg.skipOobe)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    @Test
    fun `legacy forceTvMode migrates cleanly to AdaptiveUiMode`() {
        val legacy = DesktopPreferences.importJson("""{"forceTvMode": true}""")
        assertEquals("tv", legacy.uiMode)
        val resolved = UiModePolicy.resolve(
            UiModePolicy.fromLegacyForceTvMode(legacy.forceTvMode, legacy.uiMode),
            DeviceCapabilities(isDesktopOs = true),
        )
        assertEquals(ResolvedSurfaceMode.TV, resolved)
        val defaultPrefs = DesktopPreferences.importJson("""{}""")
        assertEquals("auto", defaultPrefs.uiMode)
        assertFalse(defaultPrefs.forceTvMode)
        assertEquals(AdaptiveUiMode.AUTO, AdaptiveUiMode.fromWire(defaultPrefs.uiMode))
        assertEquals("alpine-dusk", defaultPrefs.tvWallpaperId)
        assertEquals("google_tv_tabs", defaultPrefs.tvHomeLayoutStyle)
        assertEquals(5, defaultPrefs.idleSleepMinutes)
    }

    @Test
    fun `exclusive linux apps catalog excludes switchcraft and respects overrides`() {
        val all = de.faserf.desktop.ui.tv.DesktopExclusiveAppsCatalog.buildCurated()
        assertTrue(all.isNotEmpty())
        assertFalse(all.any { it.id.contains("switchcraft", ignoreCase = true) })
        val firstId = all.first().id
        val filtered = de.faserf.desktop.ui.tv.DesktopExclusiveAppsCatalog.buildCurated(mapOf(firstId to false))
        assertFalse(filtered.any { it.id == firstId })
    }
}
