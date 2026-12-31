// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.secrets.DesktopPluginSecretVault
import de.faserf.desktop.secrets.InMemorySecretStore
import de.faserf.desktop.state.DesktopPluginHost
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginYamlParser
import de.faserf.desktop.state.DesktopPluginPersistence
import de.faserf.desktop.state.DesktopPluginRuntimeSupport
import de.faserf.plugin.SandboxedPluginRuntime
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DesktopPluginFacetBinderTest {

    @Test
    fun all18BundledJsPluginsExposeAndExecuteBoundFacetsOnDesktop() = runTest {
        val dir = Files.createTempDirectory("shl-desktop-facets-test")
        try {
            val vault = DesktopPluginSecretVault(InMemorySecretStore())
            val host = DesktopPluginHost(dataDir = dir, secretVault = vault)
            host.initialize(DesktopPreferences())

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

            for (slug in connectorSlugs) {
                host.setPluginEnabled(slug, true)
                val plugin = host.registry.get(slug)
                assertNotNull(plugin, "Expected bundled plugin '$slug'")
                val connector = plugin.connectorFacet()
                assertNotNull(connector, "Expected connectorFacet on '$slug'")
                val cards = connector.summaryCards()
                assertTrue(cards.isNotEmpty(), "Expected connector cards for '$slug'")
                assertNotNull(cards.first().subtitle, "Expected subtitle from summary for '$slug'")
            }

            val calAction = host.registry.get("calendar-sync")!!.executeAction("calendar_sync.refresh")
            assertFalse(calAction.success)
            assertFalse(calAction.message.startsWith("Unsupported action"))

            for (slug in assistantSlugs) {
                host.setPluginEnabled(slug, true)
                val assistant = host.registry.get(slug)!!.notificationAssistantFacet()
                assertNotNull(assistant, "Expected notificationAssistantFacet on '$slug'")
                assertNotNull(assistant.triageNotification("""{"title":"Meeting tomorrow at 10:00","body":"Code 123456 deadline Friday"}"""))
                assertNotNull(assistant.executeAssistantJob("check_open_loops", """{"loops":[]}"""))
                assistant.onReflexFeedback("pat_1", true)
            }

            for (slug in sourceSlugs) {
                host.setPluginEnabled(slug, true)
                val src = host.registry.get(slug)!!.notificationSourceFacet()
                assertNotNull(src, "Expected notificationSourceFacet on '$slug'")
                assertEquals(emptyList(), src.pollNotifications("""{"events":[]}"""))
                assertTrue(src.executeRemoteAction("item_1", "open", """{"os_key":"k1"}""").ok, "act failed for $slug")
                assertTrue(src.dismissRemote("item_1", "k1").ok, "dismiss failed for $slug")
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun bindsAll9SandboxedLauncherPluginFacetsOnDesktop() {
        val dir = Files.createTempDirectory("shl-desktop-9facets-test")
        try {
            val vault = DesktopPluginSecretVault(InMemorySecretStore())
            val configStore = PluginConfigStore(dir.toFile(), vault)
            val persistence = DesktopPluginPersistence(dir)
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
            persistence.save(manifest, yaml, "function onConnectorCards(ctx) { return []; }", null, "https://example.com", "github")
            configStore.setEnabled(manifest, true)
            val plugin = DesktopPluginRuntimeSupport.buildPluginAdapter(
                manifest = manifest,
                configStore = configStore,
                secretVault = vault,
                persistence = persistence,
                sandbox = SandboxedPluginRuntime(),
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
            dir.toFile().deleteRecursively()
        }
    }
}
