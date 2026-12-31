// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.pluginstore

import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginPlatform
import de.faserf.plugin.PluginRegistry
import de.faserf.plugin.SandboxedLauncherPlugin
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BundledJsPluginsFacetsTest {

    private fun resolveRepoPluginsDir(): File {
        val candidates = listOf(
            File("plugins"),
            File("../plugins"),
            File("../../plugins"),
            File("/root/workspaces/Cevlon/plugins"),
        )
        return candidates.first { File(it, "repository.json").isFile }
    }

    @Test
    fun all18BundledJsPluginsBindAsSandboxedLauncherPluginsAndExecuteHooks() = runBlocking {
        val pluginsDir = resolveRepoPluginsDir()
        val catalog = BundledOfficialPluginsLoader.loadFromDirectory(pluginsDir)
        assertNotNull("Bundled catalog must load", catalog)

        val storageDir = Files.createTempDirectory("android-bundled-js-test").toFile()
        val controller = PluginStoreController(
            registry = PluginRegistry(),
            configStore = PluginConfigStore(storageDir),
            thirdPartyStorageDir = File(storageDir, "installed"),
            currentPlatform = PluginPlatform.ANDROID_PHONE,
        )
        controller.bootstrapCatalog(catalog!!)

        val jsAssets = catalog.officialPlugins.filter { !it.pluginJs.isNullOrBlank() }
        assertEquals("Expected all 18 bundled plugin.js modules", 18, jsAssets.size)

        for (asset in jsAssets) {
            val registered = controller.registry.get(asset.manifest.slug)
            assertTrue(
                "Plugin '${asset.manifest.slug}' must be registered as SandboxedLauncherPlugin",
                registered is SandboxedLauncherPlugin,
            )
            // Ensure enabled so kernel facet discovery includes opt-in plugins too
            controller.configStore.setEnabled(registered!!.manifest, true)
        }
        controller.kernel.refreshState()

        // 1. Connector facets (4 plugins: calendar-sync, nextcloud, vaultwarden, wiki-js)
        val connectors = controller.kernel.connectorInterfaces()
        val connectorSlugs = connectors.map { it.first }.toSet()
        for (slug in listOf("calendar-sync", "nextcloud", "vaultwarden", "wiki-js")) {
            assertTrue("Missing connector facet for '$slug'", slug in connectorSlugs)
            val facet = connectors.first { it.first == slug }.second
            val cards = facet.summaryCards()
            assertTrue("Connector '$slug' must return summary cards", cards.isNotEmpty())
        }

        // 2. Notification assistant facets (4 plugins)
        val assistants = controller.kernel.notificationAssistants()
        val assistantSlugs = assistants.map { it.first }.toSet()
        for (slug in listOf("action-loop-assistant", "noise-janitor-digest", "otp-parcel-extractor", "smart-reply-drafter")) {
            assertTrue("Missing notification_assistant facet for '$slug'", slug in assistantSlugs)
            val facet = assistants.first { it.first == slug }.second
            val triage = facet.triageNotification(
                JSONObject()
                    .put("title", "Your verification code is 123456, deadline tomorrow at 10:00")
                    .put("body", "Please reply by tomorrow to confirm appointment.")
                    .toString(),
            )
            assertNotNull("Assistant '$slug' triage must execute", triage)
        }

        // 3. Notification source facets (9 active on ANDROID_PHONE + source-windows-os platform-gated to WINDOWS)
        val sources = controller.kernel.notificationSources()
        val sourceSlugs = sources.map { it.first }.toSet()
        val expectedAndroidSources = listOf(
            "ha-foodsharing-alerts",
            "ha-kadermanager-events",
            "ha-mail-hub-notify",
            "ha-mydealz-deals",
            "source-android-os",
            "source-ha-notifications",
            "source-redroid",
            "source-system-live",
            "source-wellbeing",
        )
        for (slug in expectedAndroidSources) {
            assertTrue("Missing notification_source facet for '$slug'", slug in sourceSlugs)
            val facet = sources.first { it.first == slug }.second
            val dismissRes = facet.dismissRemote("item-1", "os-1")
            assertTrue("Source '$slug' dismiss hook failed: ${dismissRes.error}", dismissRes.ok)
        }
        val winSourceFacet = controller.registry.get("source-windows-os")?.notificationSourceFacet()
        assertNotNull("source-windows-os must bind notificationSourceFacet", winSourceFacet)
        assertTrue(winSourceFacet!!.dismissRemote("win-1", "os-win-1").ok)

        // 4. executeAction honors JS ok=false when unconfigured
        val unconfiguredAction = controller.registry.get("calendar-sync")!!.executeAction("refresh")
        assertFalse("Unconfigured calendar-sync refresh must report ok=false", unconfiguredAction.success)
    }
}
