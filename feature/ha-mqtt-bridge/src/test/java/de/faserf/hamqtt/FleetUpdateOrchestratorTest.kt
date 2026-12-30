// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.UpdateCategoryIds
import de.faserf.updater.UpdateTargetKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FleetUpdateOrchestratorTest {
    @Test
    fun specLoopContainmentContinuesAfterUnexpectedFailure() {
        val ids = listOf("launcher", "eden", "antigravity", "smarttube")
        val succeeded = mutableListOf<String>()
        val errors = mutableListOf<String>()

        for (id in ids) {
            runCatching {
                if (id == "launcher") error("closed")
                succeeded.add(id)
            }.onFailure { err ->
                errors.add("$id:${err.message}")
            }
        }

        assertEquals(listOf("eden", "antigravity", "smarttube"), succeeded)
        assertTrue(errors.contains("launcher:closed"))
    }

    @Test
    fun jellyfinItemIsNotForwardedToRemoteMqttWhenNotInRemoteSnapshots() {
        val localDeviceId = "pixel_10_pro"
        val remoteSnapshots = setOf("wohnzimmer_tv")
        val item = ManagedUpdateItem(
            id = "jellyfin:legacy-jellyfin:plugin:c83d86bba1e04c35a113e2101cf4ee6b",
            providerId = "update-source-jellyfin",
            deviceId = "jellyfin_legacy-jellyfin",
            deviceName = "Jellyfin",
            title = "Intro Skipper",
            kind = UpdateTargetKind.JELLYFIN_PLUGIN,
            categoryId = UpdateCategoryIds.JELLYFIN,
            origin = "jellyfin",
        )
        val shouldForward = !item.isHomeAssistantOrigin() &&
            item.deviceId != localDeviceId &&
            item.deviceId in remoteSnapshots
        assertFalse(shouldForward)

        val tvItem = item.copy(deviceId = "wohnzimmer_tv")
        val shouldForwardTv = !tvItem.isHomeAssistantOrigin() &&
            tvItem.deviceId != localDeviceId &&
            tvItem.deviceId in remoteSnapshots
        assertTrue(shouldForwardTv)
    }
}
