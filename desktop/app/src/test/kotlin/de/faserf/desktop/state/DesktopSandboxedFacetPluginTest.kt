// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginFacetNames
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginSecretVault
import de.faserf.plugin.PluginSettingsPlacement
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DesktopSandboxedFacetPluginTest {
    private val inMemoryVault = object : PluginSecretVault {
        private val data = mutableMapOf<String, String>()
        override fun putSecret(pluginSlug: String, key: String, value: String) {
            data["$pluginSlug:$key"] = value
        }
        override fun getSecret(pluginSlug: String, key: String): String? = data["$pluginSlug:$key"]
        override fun removeSecret(pluginSlug: String, key: String) {
            data.remove("$pluginSlug:$key")
        }
        override fun clearPluginSecrets(pluginSlug: String) {
            data.keys.removeAll { it.startsWith("$pluginSlug:") }
        }
    }

    @Test
    fun desktopAdapterExposesAllNineCoreFacetsAndGatesAutomation() = runBlocking {
        val tmp = Files.createTempDirectory("desktop-facets-test").toFile()
        val store = PluginConfigStore(tmp, inMemoryVault)
        val manifest = PluginManifest(
            slug = "desktop-facets-demo",
            name = "Desktop Facets Demo",
            version = "1.0.0",
            engine = "js:desktop-facets-demo",
            facets = listOf(
                PluginFacetNames.VIRTUAL_APP,
                PluginFacetNames.MEDIA_CATALOG,
                PluginFacetNames.AUDIO_SOURCE,
                PluginFacetNames.SMART_HOME,
                PluginFacetNames.CONNECTOR,
                PluginFacetNames.AUTOMATION,
                PluginFacetNames.INLINE_PREVIEW,
                PluginFacetNames.UPDATE_SOURCE,
            ),
            settingsPlacement = PluginSettingsPlacement(),
        )
        val js = "function onAction(id, p, ctx) { return { success: true, message: 'desk:' + id }; }"
        val adapter = DesktopSandboxedFacetPlugin(manifest, store, sourceProvider = { js })

        assertNotNull(adapter.virtualAppFacet())
        assertNotNull(adapter.mediaCatalogFacet())
        assertNotNull(adapter.audioSourceFacet())
        assertNotNull(adapter.smartHomeFacet())
        assertNotNull(adapter.connectorFacet())
        assertNotNull(adapter.automationFacet())
        assertNotNull(adapter.settingsFacet())
        assertNotNull(adapter.inlinePreviewFacet())
        assertNotNull(adapter.updateSourceFacet())

        store.setEnabled(manifest, false)
        assertFalse(adapter.automationFacet()!!.executeAutomationAction("sync", emptyMap()).success)

        store.setEnabled(manifest, true)
        val res = adapter.automationFacet()!!.executeAutomationAction("sync", emptyMap())
        assertTrue(res.success)
        assertEquals("desk:sync", res.message)
    }

    @Test
    fun desktopAdapterGatesAllNineCoreFacetsAndExecutesAll18BundledPlugins() = runBlocking {
        val tmp = Files.createTempDirectory("desktop-18-js-test").toFile()
        val store = PluginConfigStore(tmp, inMemoryVault)
        val pluginsDir = listOf(
            File(System.getProperty("user.dir") ?: ".", "../../plugins").canonicalFile,
            File(System.getProperty("user.dir") ?: ".", "../plugins").canonicalFile,
            File("plugins").canonicalFile,
        ).firstOrNull { it.isDirectory && File(it, "repository.json").isFile }
            ?: error("Could not locate plugins/repository.json")

        val manifestAll = PluginManifest(
            slug = "desk-gated",
            name = "Desk Gated",
            version = "1.0.0",
            engine = "js:desk-gated",
            facets = listOf(
                PluginFacetNames.VIRTUAL_APP,
                PluginFacetNames.MEDIA_CATALOG,
                PluginFacetNames.AUDIO_SOURCE,
                PluginFacetNames.SMART_HOME,
                PluginFacetNames.CONNECTOR,
                PluginFacetNames.AUTOMATION,
                PluginFacetNames.SETTINGS,
                PluginFacetNames.INLINE_PREVIEW,
                PluginFacetNames.UPDATE_SOURCE,
            ),
            options = mapOf("k" to "v1"),
        )
        val js = """
            function onVirtualAppPage(r, p, ctx) { return { route: r, title: ctx.options.k }; }
            function onMediaBrowse(lib, pg, ctx) { return { items: [{ id: 'm1', title: ctx.options.k }] }; }
            function onAudioSearch(q, ctx) { return { items: [{ id: 'a1', title: ctx.options.k }] }; }
            function onSmartHomeEntities(d, ctx) { return { entities: [{ entity_id: 'light.k', state: ctx.options.k }] }; }
            function onConnectorCards(ctx) { return [{ id: 'c1', title: ctx.options.k }]; }
            function onAction(id, p, ctx) { return { success: true, message: id + ':' + ctx.options.k }; }
            function resolvePreview(ctx) { return { stream_url: 'https://example.org/' + ctx.options.k }; }
            function onUpdateCheck(ctx) { return { items: [{ id: ctx.options.k }] }; }
        """.trimIndent()
        val gated = DesktopSandboxedFacetPlugin(manifestAll, store, sourceProvider = { js })
        store.setEnabled(manifestAll, false)
        assertEquals(null, gated.virtualAppFacet()!!.renderPage("/"))
        assertTrue(gated.mediaCatalogFacet()!!.browse("all").isEmpty())
        assertTrue(gated.audioSourceFacet()!!.searchTracks("x").isEmpty())
        assertTrue(gated.smartHomeFacet()!!.listEntities().isEmpty())
        assertTrue(gated.connectorFacet()!!.summaryCards().isEmpty())
        assertFalse(gated.automationFacet()!!.executeAutomationAction("run").success)
        assertFalse(gated.settingsFacet()!!.onAction("save").success)
        assertEquals(null, gated.inlinePreviewFacet()!!.resolvePreview(de.faserf.plugin.InlinePreviewRequest("m1")))
        assertTrue(gated.updateSourceFacet()!!.checkUpdates().isEmpty())
        store.setEnabled(manifestAll, true)
        assertEquals("v1", gated.virtualAppFacet()!!.renderPage("/")?.title)
        assertEquals("v1", gated.connectorFacet()!!.summaryCards().first().title)
        assertEquals("https://example.org/v1", gated.inlinePreviewFacet()!!.resolvePreview(de.faserf.plugin.InlinePreviewRequest("m1"))?.streamUrl)

        val jsFiles = pluginsDir.listFiles { f -> f.isDirectory && File(f, "plugin.js").isFile }?.sortedBy { it.name }.orEmpty()
        assertEquals(18, jsFiles.size)
        jsFiles.forEach { dir ->
            val yaml = File(dir, "config.yaml").readText(Charsets.UTF_8)
            val m = de.faserf.plugin.PluginYamlParser.parseManifest(yaml, defaultSlug = dir.name)
            store.setEnabled(m, true)
            val src = File(dir, "plugin.js").readText(Charsets.UTF_8)
            val adapter = DesktopSandboxedFacetPlugin(m, store, sourceProvider = { src })
            assertNotNull("Expected settings facet for ${m.slug}", adapter.settingsFacet())
            when {
                m.facets.contains(DesktopSandboxedFacetPlugin.FACET_NOTIFICATION_ASSISTANT) -> {
                    val res = adapter.notificationAssistantFacet()!!.triageNotification(
                        """{"title":"Meeting tomorrow 14:00","body":"OTP 123456 Can we move our meeting tomorrow afternoon?","is_messaging":true,"category":"msg","sender":"alex"}""",
                    )
                    assertNotNull(res)
                    when (m.slug) {
                        "otp-parcel-extractor" -> assertEquals("123456", res!!.extractedOtp)
                        "smart-reply-drafter" -> {
                            assertTrue(res!!.draftReply.isNotBlank())
                            assertTrue(res.draftConfidence > 0.0)
                        }
                        "action-loop-assistant" -> assertEquals("extract_action_loop", res!!.recommendedAction)
                    }
                }
                m.facets.contains(DesktopSandboxedFacetPlugin.FACET_NOTIFICATION_SOURCE) ->
                    assertTrue(adapter.notificationSourceFacet()!!.pollNotifications("""{"events":[]}""").isEmpty())
                else -> assertTrue(adapter.connectorFacet()!!.summaryCards().isNotEmpty())
            }
        }
    }
}
