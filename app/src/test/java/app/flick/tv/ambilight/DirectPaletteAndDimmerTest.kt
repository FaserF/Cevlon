// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ambilight

import app.flick.tv.platform.LauncherIdleDimmer
import de.faserf.ambilight.LampDistance
import de.faserf.ambilight.LampZone
import de.faserf.ambilight.SpatialLampSpec
import de.faserf.common.DirectAmbilightPalette
import de.faserf.common.DirectPaletteBus
import de.faserf.common.DynamicWallpaperSettings
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.ecosystem.ha.HaLiveServiceActions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectPaletteAndDimmerTest {
    @After
    fun tearDown() {
        DirectPaletteBus.resetForTest()
    }

    @Test
    fun `DirectPaletteBus isolates clear by source`() {
        DirectPaletteBus.publish(DirectAmbilightPalette("screensaver", 0xFF8844, brightnessScale = 1.15f))
        DirectPaletteBus.clear("launcher")
        assertNotNull(DirectPaletteBus.state.value)
        assertEquals("screensaver", DirectPaletteBus.state.value?.source)

        DirectPaletteBus.updateBrightnessScale("launcher", 0.5f)
        assertEquals(1.15f, DirectPaletteBus.state.value?.brightnessScale ?: 0f, 0.001f)

        DirectPaletteBus.updateBrightnessScale("screensaver", 0.65f)
        assertEquals(0.65f, DirectPaletteBus.state.value?.brightnessScale ?: 0f, 0.001f)

        DirectPaletteBus.clear("screensaver")
        assertNull(DirectPaletteBus.state.value)
    }

    @Test
    fun `filterEligibleLamps excludes group sub-entities and onoff esstisch`() {
        val lamps = listOf(
            SpatialLampSpec("light.stehlampe", "Stehlampe", LampZone.LEFT, LampDistance.NEAR),
            SpatialLampSpec("light.stehlampe_oben", "Oben", LampZone.LEFT, LampDistance.NEAR),
            SpatialLampSpec("light.stehlampe_unten", "Unten", LampZone.LEFT, LampDistance.NEAR),
            SpatialLampSpec("light.stehlampe_esstisch", "Esstisch", LampZone.RIGHT, LampDistance.MID),
            SpatialLampSpec("light.led_stehlampe", "LED", LampZone.RIGHT, LampDistance.NEAR),
        )
        val filtered = AmbilightDirectPaletteHandler.filterEligibleLamps(lamps).map { it.entityId }
        assertEquals(listOf("light.stehlampe", "light.led_stehlampe"), filtered)
    }

    @Test
    fun `scaledBrightness respects per-lamp min floor and night ceiling`() {
        val lamp = SpatialLampSpec("light.stehlampe", "Stehlampe", LampZone.LEFT, LampDistance.NEAR, minBrightnessPct = 20, maxBrightnessPct = 80)
        assertEquals(20, AmbilightDirectPaletteHandler.scaledBrightness(lamp, 0.05f, nightModeActive = false, nightMaxBrightnessPct = 50))
        assertEquals(60, AmbilightDirectPaletteHandler.scaledBrightness(lamp, 1.2f, nightModeActive = false, nightMaxBrightnessPct = 50))
        assertEquals(42, AmbilightDirectPaletteHandler.scaledBrightness(lamp, 1.2f, nightModeActive = true, nightMaxBrightnessPct = 50))
    }

    @Test
    fun `collectLightGroupMembers hides member entities of light groups`() {
        val parent = HaLiveEntity("light.stehlampe", "light", "Stehlampe", "on", "50%", groupMembers = listOf("light.stehlampe_oben", "light.stehlampe_unten"))
        val child = HaLiveEntity("light.stehlampe_oben", "light", "Oben", "on", "50%")
        val members = HaLiveServiceActions.collectLightGroupMembers(listOf(parent, child))
        assertEquals(setOf("light.stehlampe_oben", "light.stehlampe_unten"), members)
    }

    @Test
    fun `LauncherIdleDimmer progressively ramps from 1 to floor`() {
        val dw = DynamicWallpaperSettings(
            screensaverAutoDimEnabled = true,
            screensaverAutoDimStartMinutes = 5,
            screensaverAutoDimRampMinutes = 10,
            screensaverAutoDimMinPercent = 20,
        )
        assertEquals(1.0f, LauncherIdleDimmer.computeFactor(4 * 60_000L, dw, deepIdleDelaySec = 120), 0.001f)
        val mid = LauncherIdleDimmer.computeFactor(10 * 60_000L, dw, deepIdleDelaySec = 120)
        // With -15% offset: configured 20% -> effective 5% floor, midpoint = 0.525f.
        assertTrue("Expected mid ramp between 0.45 and 0.60, got $mid", mid in 0.45f..0.60f)
        assertEquals(0.05f, LauncherIdleDimmer.computeFactor(20 * 60_000L, dw, deepIdleDelaySec = 120), 0.001f)
        assertEquals(0.95f, LauncherIdleDimmer.scrimAlphaFor(0.05f, 20), 0.001f)
    }
}
