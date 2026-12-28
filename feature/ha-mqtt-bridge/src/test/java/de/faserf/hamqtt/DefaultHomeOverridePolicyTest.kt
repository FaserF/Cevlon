// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.view.WindowManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultHomeOverridePolicyTest {

    @Test
    fun redirectsAllowlistedStockHomeActivitiesWhenEnabledAndNotDefaultHome() {
        assertTrue(
            DefaultHomeOverridePolicy.shouldRedirectToHome(
                foregroundPkg = "com.google.android.apps.nexuslauncher",
                selfPkg = "de.fabiseitz.launcher",
                overrideEnabled = true,
                nowMs = 10_000L,
                bypassUntilMs = 0L,
                lastRedirectMs = 0L,
                foregroundClass = "com.google.android.apps.nexuslauncher.NexusLauncherActivity",
                isDefaultHome = false,
            ),
        )
        assertTrue(
            DefaultHomeOverridePolicy.shouldRedirectToHome(
                foregroundPkg = "com.google.android.apps.tv.launcherx",
                selfPkg = "de.fabiseitz.launcher",
                overrideEnabled = true,
                nowMs = 10_000L,
                bypassUntilMs = 0L,
                lastRedirectMs = 0L,
                foregroundClass = "com.google.android.apps.tv.launcherx.home.HomeActivity",
                isDefaultHome = false,
            ),
        )
        // Runtime-resolved OEM Home Activity class is accepted when provided
        assertTrue(
            DefaultHomeOverridePolicy.shouldRedirectToHome(
                foregroundPkg = "com.sec.android.app.launcher",
                selfPkg = "de.fabiseitz.launcher",
                overrideEnabled = true,
                nowMs = 10_000L,
                bypassUntilMs = 0L,
                lastRedirectMs = 0L,
                foregroundClass = "com.sec.android.app.launcher.activities.LauncherActivity",
                isDefaultHome = false,
                knownHomeClasses = setOf("com.sec.android.app.launcher.activities.LauncherActivity"),
            ),
        )
    }

    @Test
    fun rejectsNonHomeClassesBlankClassAndWhenAlreadyDefaultHome() {
        // Already default HOME -> never redirect even for allowlisted stock Home activity
        assertFalse(
            DefaultHomeOverridePolicy.shouldRedirectToHome(
                foregroundPkg = "com.google.android.apps.nexuslauncher",
                selfPkg = "de.fabiseitz.launcher",
                overrideEnabled = true,
                nowMs = 10_000L,
                bypassUntilMs = 0L,
                lastRedirectMs = 0L,
                foregroundClass = "com.google.android.apps.nexuslauncher.NexusLauncherActivity",
                isDefaultHome = true,
            ),
        )
        // Blank or generic/transient window classes must NEVER trigger a ghost Home redirect
        for (cls in listOf(
            "",
            "android.widget.FrameLayout",
            "android.view.View",
            "com.android.quickstep.RecentsActivity",
            "com.android.launcher3.popup.PopupContainerWithArrow",
            "com.android.launcher3.taskbar.TaskbarDragLayer",
            "com.android.launcher3.uioverrides.QuickstepLauncher",
        )) {
            assertFalse(
                "Expected class '$cls' to be rejected",
                DefaultHomeOverridePolicy.shouldRedirectToHome(
                    foregroundPkg = "com.google.android.apps.nexuslauncher",
                    selfPkg = "de.fabiseitz.launcher",
                    overrideEnabled = true,
                    nowMs = 10_000L,
                    bypassUntilMs = 0L,
                    lastRedirectMs = 0L,
                    foregroundClass = cls,
                ),
            )
        }
    }

    @Test
    fun respectsBypassWindowDebounceDisabledRegularAppsAndDefaults() {
        assertFalse(DefaultHomeOverridePolicy.defaultEnabledForFormFactor(isTv = false))
        assertTrue(DefaultHomeOverridePolicy.defaultEnabledForFormFactor(isTv = true))
        assertTrue(DefaultHomeOverridePolicy.shouldResetImplicitDefaultOnPhone(isTv = false, storedPolicyVersion = 0))
        assertTrue(DefaultHomeOverridePolicy.shouldResetImplicitDefaultOnPhone(isTv = false, storedPolicyVersion = 1))
        assertFalse(DefaultHomeOverridePolicy.shouldResetImplicitDefaultOnPhone(isTv = false, storedPolicyVersion = 2))
        assertFalse(DefaultHomeOverridePolicy.shouldResetImplicitDefaultOnPhone(isTv = true, storedPolicyVersion = 0))

        // Bypass active (e.g. one-shot "System Launcher" escape)
        assertFalse(
            DefaultHomeOverridePolicy.shouldRedirectToHome(
                "com.google.android.apps.nexuslauncher", "de.fabiseitz.launcher", true,
                nowMs = 5_000L, bypassUntilMs = 20_000L, lastRedirectMs = 0L,
                foregroundClass = "com.google.android.apps.nexuslauncher.NexusLauncherActivity",
            ),
        )
        // Debounce prevents redirect loops
        assertFalse(
            DefaultHomeOverridePolicy.shouldRedirectToHome(
                "com.google.android.apps.nexuslauncher", "de.fabiseitz.launcher", true,
                nowMs = 10_400L, bypassUntilMs = 0L, lastRedirectMs = 10_000L,
                foregroundClass = "com.google.android.apps.nexuslauncher.NexusLauncherActivity",
            ),
        )
        // Toggle off
        assertFalse(
            DefaultHomeOverridePolicy.shouldRedirectToHome(
                "com.google.android.apps.nexuslauncher", "de.fabiseitz.launcher", false,
                nowMs = 10_000L, bypassUntilMs = 0L, lastRedirectMs = 0L,
                foregroundClass = "com.google.android.apps.nexuslauncher.NexusLauncherActivity",
            ),
        )
        // Regular app or self
        assertFalse(
            DefaultHomeOverridePolicy.shouldRedirectToHome(
                "org.telegram.messenger", "de.fabiseitz.launcher", true,
                nowMs = 10_000L, bypassUntilMs = 0L, lastRedirectMs = 0L,
                foregroundClass = "org.telegram.ui.LaunchActivity",
            ),
        )
        assertFalse(
            DefaultHomeOverridePolicy.shouldRedirectToHome(
                "de.fabiseitz.launcher", "de.fabiseitz.launcher", true,
                nowMs = 10_000L, bypassUntilMs = 0L, lastRedirectMs = 0L,
                foregroundClass = "app.flick.tv.MainActivity",
            ),
        )
    }

    @Test
    fun dualNotificationEngineOverlayFlagsNeverStealFocusOnPhoneOrInputFocus() {
        val notFocusable = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        assertTrue(DualNotificationEngine.shouldSuppressFocusSteal(isTv = false, inputFocused = false, isUrgent = true))
        assertTrue((DualNotificationEngine.resolveOverlayFlags(isTv = false, inputFocused = false, isUrgent = true) and notFocusable) != 0)

        assertTrue(DualNotificationEngine.shouldSuppressFocusSteal(isTv = true, inputFocused = true, isUrgent = true))
        assertTrue((DualNotificationEngine.resolveOverlayFlags(isTv = true, inputFocused = true, isUrgent = true) and notFocusable) != 0)

        assertTrue(DualNotificationEngine.shouldSuppressFocusSteal(isTv = true, inputFocused = false, isUrgent = false))
        assertTrue((DualNotificationEngine.resolveOverlayFlags(isTv = true, inputFocused = false, isUrgent = false) and notFocusable) != 0)

        assertFalse(DualNotificationEngine.shouldSuppressFocusSteal(isTv = true, inputFocused = false, isUrgent = true))
        assertEquals(0, DualNotificationEngine.resolveOverlayFlags(isTv = true, inputFocused = false, isUrgent = true) and notFocusable)
    }
}
