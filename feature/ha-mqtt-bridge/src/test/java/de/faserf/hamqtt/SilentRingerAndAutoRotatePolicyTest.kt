// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.media.AudioManager
import de.faserf.automation.ActionSpec
import de.faserf.automation.AutomationDomain
import de.faserf.automation.AutomationRule
import de.faserf.automation.DeviceControlKind
import de.faserf.automation.SmartAutomationPresetsPower
import de.faserf.automation.TriggerSpec
import de.faserf.notify.eyecare.ManualOverrideGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SilentRingerAndAutoRotatePolicyTest {
    @Test
    fun silentModeClearsImplicitDndOnlyWhenNoDndWasActiveOrScheduled() {
        assertTrue(
            SilentRingerHelper.shouldClearImplicitDnd(
                targetMode = AudioManager.RINGER_MODE_SILENT,
                wasOsDndActive = false,
                dndScheduledActive = false,
            ),
        )
        assertFalse(
            SilentRingerHelper.shouldClearImplicitDnd(
                targetMode = AudioManager.RINGER_MODE_SILENT,
                wasOsDndActive = true,
                dndScheduledActive = false,
            ),
        )
        assertFalse(
            SilentRingerHelper.shouldClearImplicitDnd(
                targetMode = AudioManager.RINGER_MODE_SILENT,
                wasOsDndActive = false,
                dndScheduledActive = true,
            ),
        )
        assertFalse(
            SilentRingerHelper.shouldClearImplicitDnd(
                targetMode = AudioManager.RINGER_MODE_VIBRATE,
                wasOsDndActive = false,
                dndScheduledActive = false,
            ),
        )
        assertFalse(
            SilentRingerHelper.shouldClearImplicitDnd(
                targetMode = AudioManager.RINGER_MODE_NORMAL,
                wasOsDndActive = false,
                dndScheduledActive = false,
            ),
        )
    }

    @Test
    fun autoRotateAllowlistCoversOfficialAndMorphePhotosAndFiltersTransientOverlays() {
        assertTrue(AutoRotatePolicyHelper.isTransientOverlayPackage("com.android.systemui"))
        assertTrue(AutoRotatePolicyHelper.isTransientOverlayPackage("android"))
        assertTrue(AutoRotatePolicyHelper.isTransientOverlayPackage("com.google.android.inputmethod.latin"))
        assertFalse(AutoRotatePolicyHelper.isTransientOverlayPackage("com.google.android.apps.photos"))
        assertFalse(AutoRotatePolicyHelper.isTransientOverlayPackage("app.morphe.android.apps.photos"))

        val allowlist = AutoRotatePolicyHelper.resolveAllowlistPackages(null)
        assertEquals(AutoRotatePolicyHelper.BOUNDARY_ALLOWLIST, AutoRotatePolicyHelper.boundaryKeyFor("com.google.android.apps.photos", allowlist))
        assertEquals(AutoRotatePolicyHelper.BOUNDARY_ALLOWLIST, AutoRotatePolicyHelper.boundaryKeyFor("app.morphe.android.apps.photos", allowlist))
        assertEquals(AutoRotatePolicyHelper.BOUNDARY_DEFAULT, AutoRotatePolicyHelper.boundaryKeyFor("org.telegram.messenger", allowlist))
    }

    @Test
    fun legacySinglePackagePhotosRuleUpgradesInPlacePreservingEnabledState() {
        val legacy = AutomationRule(
            id = SmartAutomationPresetsPower.PRESET_AUTO_ROTATE_ALLOWLIST,
            name = "Smart Auto-Rotate (Photos Only)",
            description = "legacy",
            domain = AutomationDomain.DEVICE,
            enabled = true,
            isPreset = true,
            triggers = listOf(TriggerSpec.ForegroundApp(listOf("com.google.android.apps.photos"))),
            actions = listOf(ActionSpec.DeviceControlAction(DeviceControlKind.AUTO_ROTATE, "on")),
            exitActions = listOf(ActionSpec.DeviceControlAction(DeviceControlKind.AUTO_ROTATE, "off")),
        )
        val upgraded = AutoRotatePolicyHelper.upgradeLegacyPhotosRuleIfNeeded(listOf(legacy))
        assertNotNull(upgraded)
        val updated = upgraded!!.single()
        assertTrue(updated.enabled)
        assertEquals(
            listOf("com.google.android.apps.photos", "app.morphe.android.apps.photos"),
            updated.triggers.filterIsInstance<TriggerSpec.ForegroundApp>().single().packages,
        )
        assertNull(AutoRotatePolicyHelper.upgradeLegacyPhotosRuleIfNeeded(upgraded))
    }

    @Test
    fun manualOverrideGuardYieldsWithinBoundaryAndResetsWhenCrossingPhotosBoundary() {
        val guard = ManualOverrideGuard(defaultCooldownMs = 4 * 3_600_000L)
        val t0 = 1_000_000L

        // Outside Photos: automation enforces OFF ("0")
        assertFalse(guard.shouldYieldToManual(AutoRotatePolicyHelper.CHANNEL, "0", AutoRotatePolicyHelper.BOUNDARY_DEFAULT, t0))
        guard.recordAutomationWrite(AutoRotatePolicyHelper.CHANNEL, "0", AutoRotatePolicyHelper.BOUNDARY_DEFAULT)

        // User toggles Auto-Rotate ON ("1") via Quick Settings while outside Photos -> must yield
        assertTrue(guard.shouldYieldToManual(AutoRotatePolicyHelper.CHANNEL, "1", AutoRotatePolicyHelper.BOUNDARY_DEFAULT, t0 + 5_000L))

        // Crossing into Google Photos changes boundary -> automation resumes control
        assertFalse(guard.shouldYieldToManual(AutoRotatePolicyHelper.CHANNEL, "1", AutoRotatePolicyHelper.BOUNDARY_ALLOWLIST, t0 + 10_000L))
        guard.recordAutomationWrite(AutoRotatePolicyHelper.CHANNEL, "1", AutoRotatePolicyHelper.BOUNDARY_ALLOWLIST)

        // Exiting Google Photos crosses back to default boundary -> automation enforces OFF again
        assertFalse(guard.shouldYieldToManual(AutoRotatePolicyHelper.CHANNEL, "1", AutoRotatePolicyHelper.BOUNDARY_DEFAULT, t0 + 20_000L))
    }
}
