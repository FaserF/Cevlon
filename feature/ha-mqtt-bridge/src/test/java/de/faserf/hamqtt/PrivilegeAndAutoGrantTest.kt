// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import de.faserf.automation.PermissionsHealthInspector
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivilegeAndAutoGrantTest {
    @Test
    fun autoGrantCommandsIncludeAssistantRoleAndDeviceAdminWithoutUndeclaredPerms() {
        val pkg = "de.fabiseitz.launcher"
        val admin = "$pkg/${AutomationDeviceAdminReceiver::class.java.name}"
        val cmds = PermissionsHealthInspector.buildAutoGrantCommands(
            packageName = pkg,
            accessibilityServiceComponent = "$pkg/${LauncherAccessibilityService::class.java.name}",
            notificationListenerComponent = "$pkg/${LauncherNotificationListenerService::class.java.name}",
            isFullFleet = true,
            deviceAdminComponent = admin,
            includeAssistantRole = true,
            apiLevel = 35,
        )
        assertTrue(cmds.contains("cmd role add-role-holder android.app.role.ASSISTANT $pkg"))
        assertTrue(cmds.contains("dpm set-active-admin $admin"))
        assertTrue(cmds.contains("cmd notification allow_dnd $pkg"))
        assertFalse(cmds.any { it.contains("android.permission.DUMP") })
        assertFalse(cmds.any { it.contains("android.permission.READ_LOGS") })
    }

    @Test
    fun registerBinderListenersIsSafeWithoutShizukuRuntime() {
        val unregister = PrivilegeCommandExecutor.registerBinderListeners {}
        unregister()
    }
}
