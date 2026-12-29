// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.updates

import de.faserf.cevlon.tvui.resolveTvPreviewHandoffSeconds
import de.faserf.desktop.state.DesktopPluginHost
import de.faserf.desktop.state.DesktopPluginStoreState
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.desktop.ui.DesktopPluginSettingsResolver
import de.faserf.desktop.ui.DesktopSettingsGroupId
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginOptionSpec
import de.faserf.plugin.PluginOptionType
import de.faserf.plugin.PluginRepositoryEntry
import de.faserf.plugin.PluginSettingsPlacement
import de.faserf.plugin.StoredPluginConfig
import de.faserf.pluginhub.PluginHubUiState
import de.faserf.updater.UpdateRowItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.file.Files

class DesktopUnifiedUpdateEngineTest {
    @Test
    fun `parses winget upgrade table safely and ignores invalid ids`() {
        val raw = """
            Name                 Id                    Version   Available  Source
            -----------------------------------------------------------------------
            VLC media player     VideoLAN.VLC          3.0.20    3.0.21     winget
            Bad Row              bad id with spaces    1.0       2.0        winget
            PowerToys            Microsoft.PowerToys   0.85.0    0.86.0     winget
            2 upgrades available.
        """.trimIndent()
        val rows = DesktopUpdateAggregator.parseWingetUpgradeOutput(raw)
        assertEquals(2, rows.size)
        assertEquals("winget:VideoLAN.VLC", rows[0].id)
        assertEquals("3.0.21", rows[0].latestVersion)
        assertEquals("winget", rows[0].categoryId)
        assertEquals("winget:Microsoft.PowerToys", rows[1].id)
    }

    @Test
    fun `parses server update items for HA and Jellyfin`() {
        val json = """
            {
              "ok": true,
              "items": [
                {
                  "id": "update.ha_core",
                  "title": "Home Assistant Core",
                  "provider_id": "homeassistant",
                  "installed_version": "2026.11.0",
                  "latest_version": "2026.12.0",
                  "has_update": true,
                  "supports_backup": true
                },
                {
                  "id": "jellyfin:primary:server",
                  "title": "Jellyfin Server",
                  "provider_id": "jellyfin",
                  "installed_version": "10.10.0",
                  "latest_version": "10.10.1",
                  "has_update": true
                }
              ]
            }
        """.trimIndent()
        val rows = DesktopUpdateAggregator.parseServerUpdateItems(json)
        assertEquals(2, rows.size)
        assertEquals("home_assistant", rows[0].categoryId)
        assertTrue(rows[0].supportsBackup)
        assertEquals("jellyfin", rows[1].categoryId)
    }

    @Test
    fun `aggregates plugin updates without double counting pending badge`() {
        val manifest = PluginManifest(
            slug = "sample-plugin",
            name = "Sample Plugin",
            version = "1.0.0",
            description = "Demo",
            builtin = false,
        )
        val store = DesktopPluginStoreState(
            installedPlugins = listOf(manifest),
            configs = mapOf("sample-plugin" to StoredPluginConfig(slug = "sample-plugin", enabled = true, installed = true)),
            fetchedRepoEntries = listOf(
                PluginRepositoryEntry(slug = "sample-plugin", name = "Sample Plugin", version = "1.2.0"),
            ),
        )
        val (installed, _) = DesktopUpdateAggregator.mapPluginEntries(store)
        val pluginRows = DesktopUpdateAggregator.buildPluginUpdateRows(installed)
        val center = DesktopUpdateAggregator.mapSelfOtaState(
            upd = DesktopUpdateState(phase = DesktopUpdatePhase.AVAILABLE),
            prefs = DesktopPreferences(),
            items = pluginRows,
            isCheckingItems = false,
        )
        val uiState = PluginHubUiState(updateCenterState = center, installedPlugins = installed)
        assertEquals(1, pluginRows.size)
        assertEquals(2, uiState.pendingUpdateCount) // 1 Self-OTA + 1 plugin (no double-count)
    }

    @Test
    fun `enforces trust policy on community plugin settings mounts`() {
        val community = PluginManifest(
            slug = "community-ext",
            name = "Community Ext",
            version = "1.0.0",
            description = "Test",
            builtin = false,
            schema = mapOf("flag" to PluginOptionSpec(key = "flag", type = PluginOptionType.BOOL, defaultValue = true)),
            settingsPlacement = PluginSettingsPlacement(targetGroup = "os_settings", order = 5),
        )
        val store = DesktopPluginStoreState(
            installedPlugins = listOf(community),
            configs = mapOf("community-ext" to StoredPluginConfig(slug = "community-ext", enabled = true, installed = true)),
        )
        assertTrue(DesktopPluginSettingsResolver.resolveForGroup(DesktopSettingsGroupId.OS_SETTINGS, store).isEmpty())
        val connMounts = DesktopPluginSettingsResolver.resolveForGroup(DesktopSettingsGroupId.CONNECTIONS, store)
        assertEquals(1, connMounts.size)
        assertEquals("plugin:community-ext:settings", connMounts[0].contribution.id)
        assertTrue(connMounts[0].contribution.placement.order >= 100)
        assertTrue(connMounts[0].contribution.isCommunityPlugin)
    }

    @Test
    fun `tv preview handoff falls back cleanly to resume position`() {
        assertEquals(42.5, resolveTvPreviewHandoffSeconds(null, "item-1", 42_500L), 0.001)
        assertEquals(0.0, resolveTvPreviewHandoffSeconds(null, "item-1", 0L), 0.001)
    }

    @Test
    fun `installItem for plugin row invokes real upgrader and updates status`() = runBlocking {
        val tempDir = Files.createTempDirectory("cevlon-upd-test-ok")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val http = OkHttpClient()
        try {
            val updateMgr = DesktopUpdateManager(
                scope = scope,
                http = http,
                preferencesProvider = { DesktopPreferences() },
                onUpdatePreferences = {},
                isPlaybackActive = { false },
            )
            val upgradedSlugs = mutableListOf<String>()
            val engine = DesktopUnifiedUpdateEngine(
                http = http,
                updateManager = updateMgr,
                pluginHost = DesktopPluginHost(dataDir = tempDir, http = http),
                prefsProvider = { DesktopPreferences() },
                tokenProvider = { "" },
                pluginUpgrader = { slug ->
                    upgradedSlugs += slug
                    Result.success("Updated 'Sample Plugin' to 1.2.0")
                },
            )
            val row = UpdateRowItem(
                id = "plugin:sample-plugin",
                title = "Sample Plugin",
                categoryId = "plugins",
                installedVersion = "1.0.0",
                latestVersion = "1.2.0",
                hasUpdate = true,
                payload = "sample-plugin",
            )
            val res = engine.installItem(row)
            assertTrue(res.isSuccess)
            assertEquals(listOf("sample-plugin"), upgradedSlugs)
            assertEquals("Updated 'Sample Plugin' to 1.2.0", res.getOrNull())
            val ui = engine.buildUiState(DesktopUpdateState(), DesktopPreferences(), DesktopPluginStoreState())
            assertEquals("Updated 'Sample Plugin' to 1.2.0", ui.updateCenterState.statusMessage)
        } finally {
            scope.cancel()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `installItem for plugin row propagates failure instead of queueing stub`() = runBlocking {
        val tempDir = Files.createTempDirectory("cevlon-upd-test-fail")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val http = OkHttpClient()
        try {
            val updateMgr = DesktopUpdateManager(
                scope = scope,
                http = http,
                preferencesProvider = { DesktopPreferences() },
                onUpdatePreferences = {},
                isPlaybackActive = { false },
            )
            val engine = DesktopUnifiedUpdateEngine(
                http = http,
                updateManager = updateMgr,
                pluginHost = DesktopPluginHost(dataDir = tempDir, http = http),
                prefsProvider = { DesktopPreferences() },
                tokenProvider = { "" },
                pluginUpgrader = { Result.failure(IOException("network down")) },
            )
            val row = UpdateRowItem(
                id = "plugin:sample-plugin",
                title = "Sample Plugin",
                categoryId = "plugins",
                installedVersion = "1.0.0",
                latestVersion = "1.2.0",
                hasUpdate = true,
                payload = "sample-plugin",
            )
            val res = engine.installItem(row)
            assertTrue(res.isFailure)
            assertFalse(res.getOrNull()?.startsWith("Queued") == true)
            assertEquals("network down", res.exceptionOrNull()?.message)
            val ui = engine.buildUiState(DesktopUpdateState(), DesktopPreferences(), DesktopPluginStoreState())
            assertEquals("network down", ui.errorMessage)
        } finally {
            scope.cancel()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `installItem for plugin without callback fails when no update source exists`() = runBlocking {
        val tempDir = Files.createTempDirectory("cevlon-upd-test-nosrc")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val http = OkHttpClient()
        try {
            val updateMgr = DesktopUpdateManager(
                scope = scope,
                http = http,
                preferencesProvider = { DesktopPreferences() },
                onUpdatePreferences = {},
                isPlaybackActive = { false },
            )
            val engine = DesktopUnifiedUpdateEngine(
                http = http,
                updateManager = updateMgr,
                pluginHost = DesktopPluginHost(dataDir = tempDir, http = http),
                prefsProvider = { DesktopPreferences() },
                tokenProvider = { "" },
            )
            val row = UpdateRowItem(
                id = "plugin:missing-src",
                title = "Missing Source",
                categoryId = "plugins",
                installedVersion = "1.0.0",
                latestVersion = "1.1.0",
                hasUpdate = true,
                payload = "missing-src",
            )
            val res = engine.installItem(row)
            assertTrue(res.isFailure)
            assertTrue(res.exceptionOrNull()?.message?.contains("missing-src") == true)
        } finally {
            scope.cancel()
            tempDir.toFile().deleteRecursively()
        }
    }
}
