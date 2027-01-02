// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ambilight

import app.flick.tv.platform.LauncherIdleDimmer
import de.faserf.ambilight.LampDistance
import de.faserf.ambilight.LampZone
import de.faserf.ambilight.SpatialLampSpec
import de.faserf.common.DirectAmbilightPalette
import de.faserf.common.DirectPaletteBus
import de.faserf.common.DynamicWallpaperSettings
import de.faserf.common.TuningConfig
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.ecosystem.ha.HaLiveServiceActions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun `resolveConfiguredLamps falls back to wholeEntityList and filters excluded lights`() {
        val cfg = TuningConfig(
            ambilightRoomProfile = "living_room",
            ambilightLampsJson = "",
            ambilightWholeEntities = "light.lamp_a,light.lamp_b,light.stehlampe_oben",
            ambilightAdaptiveLightingSwitch = "switch.al_test",
        )
        val resolved = AmbilightDirectPaletteHandler.resolveConfiguredLamps(cfg)
        assertEquals(listOf("light.lamp_a", "light.lamp_b"), resolved.map { it.entityId })
        assertTrue(resolved.all { it.adaptiveLightingSwitch == "switch.al_test" })
        assertTrue(resolved.all { it.zone == LampZone.AMBIENT })

        val twoLamps = AmbilightDirectPaletteHandler.resolveConfiguredLamps(
            cfg.copy(ambilightWholeEntities = "light.lamp_left,light.lamp_right"),
        )
        assertEquals(listOf(LampZone.LEFT, LampZone.RIGHT), twoLamps.map { it.zone })
    }

    @Test
    fun `resolveConfiguredLamps prefers ambilightLampsJson over wholeEntityList`() {
        val json = """[{"entity_id":"light.custom_lamp","label":"Custom","zone":"top","distance":"mid","min_brightness_pct":15,"max_brightness_pct":65}]"""
        val cfg = TuningConfig(
            ambilightRoomProfile = "custom",
            ambilightLampsJson = json,
            ambilightWholeEntities = "light.ignored_a,light.ignored_b",
        )
        val resolved = AmbilightDirectPaletteHandler.resolveConfiguredLamps(cfg)
        assertEquals(listOf("light.custom_lamp"), resolved.map { it.entityId })
        assertEquals(LampZone.TOP, resolved.first().zone)
        assertEquals(LampDistance.MID, resolved.first().distance)
    }

    @Test
    fun `shouldApplyDirectPalette gates launcher source on foreground state`() {
        val launcher = DirectAmbilightPalette("launcher", 0xFFAA66)
        val screensaver = DirectAmbilightPalette("screensaver", 0x66AAFF)
        assertFalse(AmbilightDirectPaletteHandler.shouldApplyDirectPalette(null, launcherForeground = true))
        assertFalse(AmbilightDirectPaletteHandler.shouldApplyDirectPalette(null, launcherForeground = false))
        assertFalse(AmbilightDirectPaletteHandler.shouldApplyDirectPalette(launcher, launcherForeground = false))
        assertTrue(AmbilightDirectPaletteHandler.shouldApplyDirectPalette(launcher, launcherForeground = true))
        assertTrue(AmbilightDirectPaletteHandler.shouldApplyDirectPalette(screensaver, launcherForeground = false))
    }

    @Test
    fun `stripOverlayTint removes EyeCare amber over black and preserves vivid colors`() {
        val overlay = (0x29 shl 24) or (0xFF shl 16) or (0xC8 shl 8) or 0x9B
        val blackWithOverlay = (0xFF shl 24) or (41 shl 16) or (32 shl 8) or 25
        val strippedBlack = ColorMath.stripOverlayTint(intArrayOf(blackWithOverlay), overlay)[0]
        assertEquals(0, (strippedBlack shr 16) and 0xFF)
        assertEquals(0, (strippedBlack shr 8) and 0xFF)
        assertEquals(0, strippedBlack and 0xFF)

        val alpha = ((overlay ushr 24) and 0xFF) / 255f
        val origR = 30; val origG = 140; val origB = 240
        val comp = (0xFF shl 24) or
            (((origR * (1f - alpha) + 0xFF * alpha).toInt()) shl 16) or
            (((origG * (1f - alpha) + 0xC8 * alpha).toInt()) shl 8) or
            ((origB * (1f - alpha) + 0x9B * alpha).toInt())
        val restored = ColorMath.stripOverlayTint(intArrayOf(comp), overlay)[0]
        assertTrue(((restored shr 16) and 0xFF) in (origR - 3)..(origR + 3))
        assertTrue(((restored shr 8) and 0xFF) in (origG - 3)..(origG + 3))
        assertTrue((restored and 0xFF) in (origB - 3)..(origB + 3))
    }

    @Test
    fun `ArtworkPalette preserves distinct blue and cyan zones without amber washout`() {
        val palette = ArtworkPalette(
            left = RgbColor(20, 120, 255),
            top = RgbColor(0, 210, 230),
            right = RgbColor(60, 70, 240),
            bottom = RgbColor(15, 90, 180),
        )
        val left = AmbilightDirectPaletteHandler.resolveFallbackColor(palette, LampZone.LEFT, warmthBias = 0.08f, isDrmFallback = false)
        val right = AmbilightDirectPaletteHandler.resolveFallbackColor(palette, LampZone.RIGHT, warmthBias = 0.08f, isDrmFallback = false)
        val top = AmbilightDirectPaletteHandler.resolveFallbackColor(palette, LampZone.TOP, warmthBias = 0.08f, isDrmFallback = false)
        assertTrue("Expected left blue dominant, got $left", left.b > left.r + 120)
        assertTrue("Expected top cyan dominant, got $top", top.b > top.r + 120 && top.g > top.r + 120)
        assertTrue("Expected distinct left vs right, got $left vs $right", ColorMath.deltaE76(left, right) > 5f)
        assertTrue("Expected distinct left vs top, got $left vs $top", ColorMath.deltaE76(left, top) > 10f)

        val drm = AmbilightDirectPaletteHandler.resolveFallbackColor(
            ArtworkPalette.uniform(AmbilightDirectPaletteHandler.WARM_DRM_BIAS_RGB),
            LampZone.LEFT,
            warmthBias = 0.08f,
            isDrmFallback = true,
        )
        assertTrue("Expected warm DRM bias red dominant, got $drm", drm.r > drm.b + 80)

        val zones = GoveeH6199Protocol.paletteTo15Zones(
            GoveeH6199Protocol.layoutForSides("4_sided"),
            palette.left,
            palette.top,
            palette.right,
            palette.bottom,
        )
        assertEquals(GoveeH6199Protocol.ZONE_COUNT, zones.size)
        assertEquals(palette.left, zones.first())
        assertEquals(palette.top, zones[4])
        assertEquals(palette.right, zones[9])
        assertEquals(palette.bottom, zones.last())
    }
}
