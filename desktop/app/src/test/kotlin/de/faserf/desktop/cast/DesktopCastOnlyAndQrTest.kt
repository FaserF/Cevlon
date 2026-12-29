// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.cast

import de.faserf.desktop.Cli
import de.faserf.desktop.linux.TvOsBootstrapConfig
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.tvshell.TvOperatingMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DesktopCastOnlyAndQrTest {
    @Test
    fun `cli parses cast only flag and implies tv os fullscreen`() {
        val cli = Cli.parse(arrayOf("--cast-only"))
        assertTrue(cli.castOnly)
        assertTrue(cli.tvOs)
        assertTrue(cli.fullscreen)
    }

    @Test
    fun `bootstrap config parses cast only and receiver flags`() {
        val tmp = Files.createTempFile("cevlon-bootstrap-", ".json")
        try {
            Files.writeString(
                tmp,
                JSONObject()
                    .put("cast_only_mode", true)
                    .put("enable_spotify_connect", false)
                    .put("enable_youtube_lounge", true)
                    .put("enable_dlna_dmr", false)
                    .put("enable_airplay", true)
                    .toString(),
            )
            val cfg = TvOsBootstrapConfig.parseFile(tmp)!!
            assertTrue(cfg.castOnlyMode)
            assertFalse(cfg.spotifyConnectEnabled)
            assertTrue(cfg.youtubeLoungeEnabled)
            assertFalse(cfg.dlnaDmrEnabled)
            assertTrue(cfg.airplayEnabled)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    @Test
    fun `desktop preferences roundtrip cast only fields`() {
        val prefs = DesktopPreferences(
            castOnlyMode = true,
            spotifyConnectEnabled = false,
            airplayEnabled = true,
        )
        val restored = DesktopPreferences.importJson(prefs.exportJson())
        assertTrue(restored.castOnlyMode)
        assertFalse(restored.spotifyConnectEnabled)
        assertTrue(restored.youtubeLoungeEnabled)
        assertTrue(restored.airplayEnabled)
    }

    @Test
    fun `qr pairing controller auto selects cast only without remote and full tv with remote`() {
        var captured: QrProvisionResult? = null
        val ctl = DesktopQrPairingController(
            hubUrlProvider = { "" },
            companionPortProvider = { 8765 },
            deviceNameProvider = { "Test TV" },
            onProvisioned = { captured = it },
        )
        ctl.applyLocalProvision(JSONObject().put("hub_url", "http://hub.local:8198"))
        assertEquals(TvOperatingMode.CAST_ONLY, captured?.operatingMode)

        ctl.recordLocalRemoteInteraction()
        ctl.applyLocalProvision(JSONObject().put("hub_url", "http://hub.local:8198"))
        assertEquals(TvOperatingMode.FULL_TV, captured?.operatingMode)

        ctl.applyLocalProvision(JSONObject().put("operating_mode", "cast_only"))
        assertEquals(TvOperatingMode.CAST_ONLY, captured?.operatingMode)
    }
}
