// SPDX-License-Identifier: MIT
package de.faserf.feature.pixelai

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherAppFunctionsBridgeTest {
    @Test
    fun catalogExposesAllExpectedToolsAndConfirmationTiers() {
        val ids = LauncherAppFunctionsBridge.defaultToolSpecs.map { it.id }.toSet()
        assertTrue(ids.containsAll(listOf(
            "ha.toggle_entity",
            "ha.activate_scene",
            "ha.get_status",
            "ha.set_climate",
            "routine.execute",
            "media.control",
            "media.search",
            "jellyfin.play_pick",
            "tv.remote_action",
            "hermes.ask_assistant",
            "wellbeing.manage",
            "dns.toggle_private_dns",
            "launcher.open_surface",
            "launcher.search_apps",
        )))
        assertFalse(LauncherAppFunctionsBridge.requiresConfirmation("ha.toggle_entity"))
        assertFalse(LauncherAppFunctionsBridge.requiresConfirmation("media.control"))
        assertTrue(LauncherAppFunctionsBridge.requiresConfirmation("ha.set_climate"))
        assertTrue(LauncherAppFunctionsBridge.requiresConfirmation("routine.execute"))
        assertTrue(LauncherAppFunctionsBridge.requiresConfirmation("dns.toggle_private_dns"))
    }

    @Test
    fun executeEnforcesRiskTieredConfirmationAndRoutesLowRiskImmediately() = runBlocking {
        LauncherAppFunctionsBridge.bindHost(object : LauncherAppFunctionHost {
            override suspend fun toggleHaEntity(entityId: String) = Result.success("toggled:$entityId")
            override suspend fun activateHaScene(sceneId: String) = Result.success("scene:$sceneId")
            override suspend fun executeRoutine(routineId: String) = Result.success("routine:$routineId")
            override suspend fun mediaControl(action: String) = Result.success("media:$action")
            override suspend fun mediaSearch(query: String) = Result.success("search:$query")
            override suspend fun tvRemoteAction(action: String) = Result.success("remote:$action")
            override suspend fun togglePrivateDns(mode: String) = Result.success("dns:$mode")
        })

        val lowRes = LauncherAppFunctionsBridge.executeFunction("ha.toggle_entity", """{"entity_id":"light.desk"}""")
        assertEquals("toggled:light.desk", lowRes.getOrNull())

        val denied = LauncherAppFunctionsBridge.executeFunction("dns.toggle_private_dns", """{"mode":"strict"}""", confirmed = false)
        assertTrue(denied.isFailure)
        assertTrue(denied.exceptionOrNull()?.message?.contains("confirmation_required:dns.toggle_private_dns") == true)

        val allowed = LauncherAppFunctionsBridge.executeFunction("dns.toggle_private_dns", """{"mode":"strict"}""", confirmed = true)
        assertEquals("dns:strict", allowed.getOrNull())

        val manifest = LauncherAppFunctionsBridge.capabilityManifestJson()
        assertTrue(manifest.contains("smarthome_launcher"))
        assertTrue(manifest.contains("12.0.0"))
    }
}
