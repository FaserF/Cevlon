// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationHeadlessSurfaceTest {
    @Test
    fun headlessTargetsNeverLaunchLauncherActivity() {
        assertFalse(AutomationHeadlessSurfaceExecutor.isUiSurfaceTarget("webhook_saver"))
        assertFalse(AutomationHeadlessSurfaceExecutor.isUiSurfaceTarget("companion_ws"))
        assertFalse(AutomationHeadlessSurfaceExecutor.isUiSurfaceTarget("oled_blackout"))
        assertFalse(AutomationHeadlessSurfaceExecutor.isUiSurfaceTarget("ambilight"))
        assertFalse(AutomationHeadlessSurfaceExecutor.isUiSurfaceTarget("tv_popups"))
        assertFalse(AutomationHeadlessSurfaceExecutor.isUiSurfaceTarget("unknown_setting"))
        assertFalse(AutomationHeadlessSurfaceExecutor.isUiSurfaceTarget(""))
    }

    @Test
    fun explicitUiSurfacesRemainAllowed() {
        assertTrue(AutomationHeadlessSurfaceExecutor.isUiSurfaceTarget("music"))
        assertTrue(AutomationHeadlessSurfaceExecutor.isUiSurfaceTarget("cinema"))
        assertTrue(AutomationHeadlessSurfaceExecutor.isUiSurfaceTarget("video"))
        assertTrue(AutomationHeadlessSurfaceExecutor.isUiSurfaceTarget("media"))
        assertTrue(AutomationHeadlessSurfaceExecutor.isUiSurfaceTarget("routines"))
        assertTrue(AutomationHeadlessSurfaceExecutor.isUiSurfaceTarget("settings"))
    }
}
