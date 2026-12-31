// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.pluginstore

import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginSecretVault
import de.faserf.plugin.PluginYamlParser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SandboxedPluginFacetBinderTest {

    private class MemoryVault : PluginSecretVault {
        private val map = HashMap<String, String>()
        override fun putSecret(slug: String, key: String, value: String) { map["$slug:$key"] = value }
        override fun getSecret(slug: String, key: String): String? = map["$slug:$key"]
        override fun removeSecret(slug: String, key: String) { map.remove("$slug:$key") }
        override fun listSecretKeys(slug: String): Set<String> =
            map.keys.filter { it.startsWith("$slug:") }.map { it.substringAfter(':') }.toSet()
    }

    private fun resolvePluginsDir(): File {
        val candidates = listOf(
            File(System.getProperty("user.dir") ?: ".", "../../plugins").canonicalFile,
            File(System.getProperty("user.dir") ?: ".", "../plugins").canonicalFile,
            File("plugins").canonicalFile,
        )
        return candidates.firstOrNull { it.isDirectory && File(it, "repository.json").isFile }
            ?: error("Could not locate plugins/repository.json")
    }

    @Test
    fun all18BundledJsPluginsExposeAndExecuteBoundFacets() = runTest {
        val dir = Files.createTempDirectory("shl-android-facets-test").toFile()
        try {
            val configStore = PluginConfigStore(dir, MemoryVault())
            val pluginsDir = resolvePluginsDir()
            val connectorSlugs = listOf("calendar-sync", "nextcloud", "vaultwarden", "wiki-js")
            val assistantSlugs = listOf(
                "action-loop-assistant",
                "noise-janitor-digest",
                "otp-parcel-extractor",
                "smart-reply-drafter",
            )
            val sourceSlugs = listOf(
                "ha-foodsharing-alerts",
                "ha-kadermanager-events",
                "ha-mail-hub-notify",
                "ha-mydealz-deals",
                "source-android-os",
                "source-ha-notifications",
                "source-redroid",
                "source-system-live",
                "source-wellbeing",
                "source-windows-os",
            )

            fun loadPlugin(slug: String): Pair<PluginManifest, de.faserf.plugin.LauncherPlugin> {
                val pDir = File(pluginsDir, slug)
                val manifest = PluginYamlParser.parseManifest(File(pDir, "config.yaml").readText(), defaultSlug = slug)
                val source = File(pDir, "plugin.js").readText()
                configStore.setEnabled(manifest, true)
                return manifest to PluginStoreRemoteAndAi.createSandboxedPlugin(manifest, configStore, source)
            }

            for (slug in connectorSlugs) {
                val (_, plugin) = loadPlugin(slug)
                val connector = plugin.connectorFacet()
                assertNotNull("connectorFacet must bind for $slug", connector)
                val cards = connector!!.summaryCards()
                assertTrue("Expected connector card for $slug", cards.isNotEmpty())
                assertNotNull("Expected subtitle mapped from summary for $slug", cards.first().subtitle)
                assertNotNull("Expected badge mapped from status for $slug", cards.first().badge)
            }

            val (_, calendarPlugin) = loadPlugin("calendar-sync")
            val calAction = calendarPlugin.executeAction("calendar_sync.refresh")
            assertFalse("Unconfigured calendar refresh should return ok=false", calAction.success)
            assertFalse("Dot-prefixed action must fall back to short id", calAction.message.startsWith("Unsupported action"))

            for (slug in assistantSlugs) {
                val (_, plugin) = loadPlugin(slug)
                val assistant = plugin.notificationAssistantFacet()
                assertNotNull("notificationAssistantFacet must bind for $slug", assistant)
                val triage = assistant!!.triageNotification("""{"title":"Meeting tomorrow at 10:00","body":"Code 123456 deadline Friday"}""")
                assertNotNull("triageNotification must return result for $slug", triage)
                val job = assistant.executeAssistantJob("check_open_loops", """{"loops":[]}""")
                assertNotNull("executeAssistantJob must return result for $slug", job)
                assistant.onReflexFeedback("pat_1", true)
            }

            for (slug in sourceSlugs) {
                val (_, plugin) = loadPlugin(slug)
                val src = plugin.notificationSourceFacet()
                assertNotNull("notificationSourceFacet must bind for $slug", src)
                assertEquals(emptyList<String>(), src!!.pollNotifications("""{"events":[]}"""))
                val act = src.executeRemoteAction("item_1", "open", """{"os_key":"k1"}""")
                assertTrue("executeRemoteAction should succeed for $slug: ${act.error}", act.ok)
                val dismiss = src.dismissRemote("item_1", "k1")
                assertTrue("dismissRemote should succeed for $slug: ${dismiss.error}", dismiss.ok)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun bindsAll9SandboxedLauncherPluginFacets() {
        val dir = Files.createTempDirectory("shl-android-9facets-test").toFile()
        try {
            val configStore = PluginConfigStore(dir, MemoryVault())
            val yaml = """
                slug: all-facets-demo
                name: All Facets Demo
                version: "1.0.0"
                engine: "js:all-facets-demo"
                facets:
                  - virtual_app
                  - media_catalog
                  - audio_source
                  - smart_home
                  - connector
                  - automation
                  - inline_preview
                  - update_source
                settings_placement:
                  title: "All Facets"
                options:
                  enabled: true
                schema:
                  enabled: bool
            """.trimIndent()
            val manifest = PluginYamlParser.parseManifest(yaml, defaultSlug = "all-facets-demo")
            configStore.setEnabled(manifest, true)
            val plugin = PluginStoreRemoteAndAi.createSandboxedPlugin(
                manifest = manifest,
                configStore = configStore,
                source = "function onConnectorCards(ctx) { return []; }",
            )
            assertNotNull(plugin.virtualAppFacet())
            assertNotNull(plugin.mediaCatalogFacet())
            assertNotNull(plugin.audioSourceFacet())
            assertNotNull(plugin.smartHomeFacet())
            assertNotNull(plugin.connectorFacet())
            assertNotNull(plugin.automationFacet())
            assertNotNull(plugin.settingsFacet())
            assertNotNull(plugin.inlinePreviewFacet())
            assertNotNull(plugin.updateSourceFacet())
        } finally {
            dir.deleteRecursively()
        }
    }
}
