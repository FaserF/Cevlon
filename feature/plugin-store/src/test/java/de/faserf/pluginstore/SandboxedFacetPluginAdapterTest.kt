// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.pluginstore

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

class SandboxedFacetPluginAdapterTest {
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
    fun exposesAllNineCoreFacetsAndGatesAutomationWhenDisabled() = runBlocking {
        val tmp = Files.createTempDirectory("android-facets-test").toFile()
        val store = PluginConfigStore(tmp, inMemoryVault)
        val manifest = PluginManifest(
            slug = "all-facets-demo",
            name = "All Facets Demo",
            version = "1.0.0",
            engine = "js:all-facets-demo",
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
        val js = "function onAction(id, p, ctx) { return { success: true, message: 'ok:' + id }; }"
        val adapter = SandboxedFacetPluginAdapter(manifest, store, js)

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
        val disabledResult = adapter.automationFacet()!!.executeAutomationAction("ping", emptyMap())
        assertFalse(disabledResult.success)

        store.setEnabled(manifest, true)
        val enabledResult = adapter.automationFacet()!!.executeAutomationAction("ping", emptyMap())
        assertTrue(enabledResult.success)
        assertEquals("ok:ping", enabledResult.message)
    }

    @Test
    fun gatesAllNineCoreFacetsOnEnabledAndInjectsOptions() = runBlocking {
        val tmp = Files.createTempDirectory("android-facets-gate-test").toFile()
        val store = PluginConfigStore(tmp, inMemoryVault)
        val manifest = PluginManifest(
            slug = "gated-facets",
            name = "Gated Facets",
            version = "1.0.0",
            engine = "js:gated-facets",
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
            options = mapOf("token_hint" to "abc"),
        )
        val js = """
            function onVirtualAppPage(r, p, ctx) { return { route: r, title: ctx.options.token_hint }; }
            function onMediaBrowse(lib, pg, ctx) { return { items: [{ id: 'm1', title: ctx.options.token_hint }] }; }
            function onAudioSearch(q, ctx) { return { items: [{ id: 'a1', title: ctx.options.token_hint }] }; }
            function onSmartHomeEntities(d, ctx) { return { entities: [{ entity_id: 'light.k', state: ctx.options.token_hint }] }; }
            function onConnectorCards(ctx) { return [{ id: 'c1', title: ctx.options.token_hint }]; }
            function onAction(id, p, ctx) { return { success: true, message: id + ':' + ctx.options.token_hint }; }
            function resolvePreview(ctx) { return { stream_url: 'https://example.org/' + ctx.options.token_hint }; }
            function onUpdateCheck(ctx) { return { items: [{ id: ctx.options.token_hint }] }; }
        """.trimIndent()
        val adapter = SandboxedFacetPluginAdapter(manifest, store, js)

        store.setEnabled(manifest, false)
        assertEquals(null, adapter.virtualAppFacet()!!.renderPage("/"))
        assertTrue(adapter.mediaCatalogFacet()!!.browse("all").isEmpty())
        assertTrue(adapter.audioSourceFacet()!!.searchTracks("x").isEmpty())
        assertTrue(adapter.smartHomeFacet()!!.listEntities().isEmpty())
        assertTrue(adapter.connectorFacet()!!.summaryCards().isEmpty())
        assertFalse(adapter.automationFacet()!!.executeAutomationAction("run").success)
        assertFalse(adapter.settingsFacet()!!.onAction("save").success)
        assertEquals(null, adapter.inlinePreviewFacet()!!.resolvePreview(de.faserf.plugin.InlinePreviewRequest("m1")))
        assertTrue(adapter.updateSourceFacet()!!.checkUpdates().isEmpty())

        store.setEnabled(manifest, true)
        assertEquals("abc", adapter.virtualAppFacet()!!.renderPage("/")?.title)
        assertEquals("abc", adapter.mediaCatalogFacet()!!.browse("all").first().title)
        assertEquals("abc", adapter.audioSourceFacet()!!.searchTracks("x").first().title)
        assertEquals("abc", adapter.smartHomeFacet()!!.listEntities().first().state)
        assertEquals("abc", adapter.connectorFacet()!!.summaryCards().first().title)
        assertEquals("run:abc", adapter.automationFacet()!!.executeAutomationAction("run").message)
        assertEquals("save:abc", adapter.settingsFacet()!!.onAction("save").message)
        assertEquals("https://example.org/abc", adapter.inlinePreviewFacet()!!.resolvePreview(de.faserf.plugin.InlinePreviewRequest("m1"))?.streamUrl)
        assertTrue(adapter.updateSourceFacet()!!.checkUpdates().first().contains("abc"))
    }

    @Test
    fun executesAll18BundledJsPluginHooksThroughAdapter() = runBlocking {
        val catalog = BundledOfficialPluginsLoader.loadFromDirectory(resolvePluginsDir())!!
        val jsAssets = catalog.officialPlugins.filter { it.pluginJs != null }
        assertEquals(18, jsAssets.size)

        val tmp = Files.createTempDirectory("android-18-js-test").toFile()
        val store = PluginConfigStore(tmp, inMemoryVault)
        jsAssets.forEach { asset ->
            val manifest = BuiltinPluginConfigBridge.normalizeOfficialManifest(asset.manifest)
            store.setEnabled(manifest, true)
            val adapter = SandboxedFacetPluginAdapter(manifest, store, asset.pluginJs!!)
            assertNotNull("Expected settings facet for ${manifest.slug}", adapter.settingsFacet())
            when {
                manifest.facets.contains(SandboxedFacetPluginAdapter.FACET_NOTIFICATION_ASSISTANT) -> {
                    val facet = adapter.notificationAssistantFacet()
                    assertNotNull("Expected assistant facet for ${manifest.slug}", facet)
                    val res = facet!!.triageNotification(
                        """{"title":"Meeting tomorrow 14:00","body":"OTP 123456 Can we move our meeting tomorrow afternoon?","is_messaging":true,"category":"msg","sender":"alex"}""",
                    )
                    assertNotNull(res)
                    when (manifest.slug) {
                        "otp-parcel-extractor" -> assertEquals("123456", res!!.extractedOtp)
                        "smart-reply-drafter" -> {
                            assertTrue(res!!.draftReply.isNotBlank())
                            assertTrue(res.draftConfidence > 0.0)
                        }
                        "action-loop-assistant" -> assertEquals("extract_action_loop", res!!.recommendedAction)
                    }
                }
                manifest.facets.contains(SandboxedFacetPluginAdapter.FACET_NOTIFICATION_SOURCE) -> {
                    val facet = adapter.notificationSourceFacet()
                    assertNotNull("Expected source facet for ${manifest.slug}", facet)
                    assertTrue(facet!!.pollNotifications("""{"events":[]}""").isEmpty())
                }
                else -> {
                    val facet = adapter.connectorFacet()
                    assertNotNull("Expected connector facet for ${manifest.slug}", facet)
                    assertTrue(facet!!.summaryCards().isNotEmpty())
                }
            }
        }
    }
}
