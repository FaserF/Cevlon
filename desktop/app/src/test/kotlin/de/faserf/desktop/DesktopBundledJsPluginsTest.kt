// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.state.DesktopPluginHost
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.plugin.PluginHook
import de.faserf.plugin.SandboxedLauncherPlugin
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path

class DesktopBundledJsPluginsTest {

    private fun resolveRepoPluginsDir(): Path {
        val candidates = listOf(
            Path.of("plugins"),
            Path.of("../plugins"),
            Path.of("../../plugins"),
            Path.of("/root/workspaces/Cevlon/plugins"),
        )
        return candidates.first { Files.isRegularFile(it.resolve("repository.json")) }
    }

    @Test
    fun desktopHostBindsAll18BundledJsPluginsAsSandboxedLauncherPlugins() = runBlocking {
        val pluginsDir = resolveRepoPluginsDir()
        val dataDir = Files.createTempDirectory("desktop-bundled-js-test")
        val host = DesktopPluginHost(dataDir = dataDir, pluginsRootOverride = pluginsDir)
        host.initialize(DesktopPreferences())

        val jsSlugs = Files.list(pluginsDir).use { stream ->
            stream.filter { Files.isRegularFile(it.resolve("plugin.js")) }
                .map { it.fileName.toString() }
                .sorted()
                .toList()
        }
        assertEquals(18, jsSlugs.size)

        for (slug in jsSlugs) {
            val plugin = host.registry.get(slug)
            assertNotNull("Desktop registry missing '$slug'", plugin)
            assertTrue("Desktop plugin '$slug' must be SandboxedLauncherPlugin", plugin is SandboxedLauncherPlugin)
            assertNotNull("sourceCodeFor('$slug') must resolve bundled plugin.js", host.sourceCodeFor(slug))
            host.configStore.setEnabled(plugin!!.manifest, true)
        }
        host.miniOsKernel.refreshState()

        // Verify connector facet execution on Desktop
        val calCards = host.registry.get("calendar-sync")!!.connectorFacet()!!.summaryCards()
        assertTrue(calCards.isNotEmpty())
        assertEquals("calendar-upcoming", calCards.first().id)

        // Verify notification assistant facet execution on Desktop
        val triage = host.registry.get("action-loop-assistant")!!
            .notificationAssistantFacet()!!
            .triageNotification(JSONObject().put("title", "Doctor appointment tomorrow at 14:00").toString())
        assertEquals("extract_action_loop", triage?.recommendedAction)

        // Verify notification source facet execution on Desktop
        val dismiss = host.registry.get("source-windows-os")!!
            .notificationSourceFacet()!!
            .dismissRemote("win-1", "os-win-1")
        assertTrue(dismiss.ok)

        // Verify runPluginHook works on bundled plugins
        val hookRes = host.runPluginHook("wiki-js", PluginHook.ON_CONNECTOR_CARDS)
        assertTrue("runPluginHook failed: ${hookRes.exceptionOrNull()}", hookRes.isSuccess)
    }
}
