// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.cast

import de.faserf.desktop.Cli
import de.faserf.desktop.linux.TvOsBootstrapConfig
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.desktop.ui.shouldAutoEnterCastOnly
import de.faserf.desktop.windows.WindowsAutostart
import de.faserf.desktop.windows.WindowsLaunchPlan
import de.faserf.tvshell.DesktopStartupMode
import de.faserf.tvshell.FullscreenMonitorTarget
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

    @Test
    fun `desktop preferences roundtrip startup mode monitor and idle auto cast`() {
        val prefs = DesktopPreferences(
            startupMode = "cast_only",
            startFullscreen = true,
            fullscreenMonitorTarget = "remembered",
            rememberedMonitorX = -1920,
            rememberedMonitorY = 0,
            keepDisplayAwakeInTvMode = false,
            idleAutoCastMinutes = 15,
        )
        val restored = DesktopPreferences.importJson(prefs.exportJson())
        assertEquals("cast_only", restored.startupMode)
        assertTrue(restored.startFullscreen)
        assertEquals("remembered", restored.fullscreenMonitorTarget)
        assertEquals(-1920, restored.rememberedMonitorX)
        assertEquals(0, restored.rememberedMonitorY)
        assertFalse(restored.keepDisplayAwakeInTvMode)
        assertEquals(15, restored.idleAutoCastMinutes)
    }

    @Test
    fun `windows launch plan and autostart args respect desktop default and overrides`() {
        val defPlan = WindowsLaunchPlan.resolve(
            cliTvOs = false, cliCastOnly = false, cliFullscreen = false, cliUiModeOverride = null,
            prefStartupMode = "desktop", prefStartFullscreen = false, prefMonitorTarget = "current",
            rememberedX = Int.MIN_VALUE, rememberedY = Int.MIN_VALUE,
        )
        assertEquals(DesktopStartupMode.DESKTOP, defPlan.startupMode)
        assertFalse(defPlan.startFullscreen)
        assertFalse(defPlan.enterCastOnly)
        assertFalse(defPlan.enterTvMode)

        val castPlan = WindowsLaunchPlan.resolve(
            cliTvOs = false, cliCastOnly = false, cliFullscreen = false, cliUiModeOverride = null,
            prefStartupMode = "cast_only", prefStartFullscreen = false, prefMonitorTarget = "primary",
            rememberedX = Int.MIN_VALUE, rememberedY = Int.MIN_VALUE,
        )
        assertEquals(DesktopStartupMode.CAST_ONLY, castPlan.startupMode)
        assertFalse(castPlan.startFullscreen)
        assertTrue(castPlan.enterCastOnly)
        assertEquals(FullscreenMonitorTarget.PRIMARY, castPlan.monitorTarget)

        val castPlanFs = WindowsLaunchPlan.resolve(
            cliTvOs = false, cliCastOnly = false, cliFullscreen = false, cliUiModeOverride = null,
            prefStartupMode = "cast_only", prefStartFullscreen = true, prefMonitorTarget = "primary",
            rememberedX = Int.MIN_VALUE, rememberedY = Int.MIN_VALUE,
        )
        assertTrue(castPlanFs.startFullscreen)

        assertEquals("--cast-only --fullscreen", WindowsAutostart.buildAutostartArgs("cast_only", false, true))
        assertEquals("--tv-os --fullscreen", WindowsAutostart.buildAutostartArgs("tv", true, true))
        assertEquals("--minimized", WindowsAutostart.buildAutostartArgs("desktop", false, true))
        assertEquals("--fullscreen", WindowsAutostart.buildAutostartArgs("desktop", true, true))
    }

    @Test
    fun `idle auto cast policy checks timeout and active playback`() {
        assertFalse(shouldAutoEnterCastOnly(0, 999_999L, false))
        assertFalse(shouldAutoEnterCastOnly(5, 4 * 60_000L, false))
        assertFalse(shouldAutoEnterCastOnly(5, 10 * 60_000L, true))
        assertTrue(shouldAutoEnterCastOnly(5, 5 * 60_000L, false))
    }

    @Test
    fun `desktop preferences roundtrip native virtual app targets and youtube ambient pill`() {
        val prefs = DesktopPreferences(
            youtubeTargetApp = "cinema",
            dlnaTargetApp = "music_hub",
            returnToAmbientOnStopSec = 15,
            returnToAmbientOnPauseSec = 120,
            showYoutubePairingCodeOnAmbient = true,
            youtubeScreenId = "scr-desk-01",
        )
        val restored = DesktopPreferences.importJson(prefs.exportJson())
        assertEquals("cinema", restored.youtubeTargetApp)
        assertEquals("music_hub", restored.dlnaTargetApp)
        assertEquals(15, restored.returnToAmbientOnStopSec)
        assertEquals(120, restored.returnToAmbientOnPauseSec)
        assertTrue(restored.showYoutubePairingCodeOnAmbient)
        assertEquals("scr-desk-01", restored.youtubeScreenId)
    }

    @Test
    fun `return to ambient policy obeys cast only vs desktop defaults`() {
        val policy = de.faserf.cast.receivers.CastIdleReturnPolicy(
            returnToAmbientOnStopSec = 30,
            returnToAmbientOnPauseSec = 300,
            returnInFullTvMode = false,
            returnInDesktopMode = false,
        )
        assertTrue(
            de.faserf.cast.receivers.NativeVirtualAppCastRouter.shouldReturnToAmbient(
                isCastOnlyMode = true,
                isFullTvMode = false,
                isDesktopMode = false,
                isPlaying = false,
                isPaused = false,
                idleMs = 30_000L,
                policy = policy,
            ),
        )
        assertFalse(
            de.faserf.cast.receivers.NativeVirtualAppCastRouter.shouldReturnToAmbient(
                isCastOnlyMode = false,
                isFullTvMode = false,
                isDesktopMode = true,
                isPlaying = false,
                isPaused = false,
                idleMs = 999_000L,
                policy = policy,
            ),
        )
    }
}
