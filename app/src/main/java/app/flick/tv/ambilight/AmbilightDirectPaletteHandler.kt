// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ambilight

import de.faserf.ambilight.LampZone
import de.faserf.ambilight.SpatialLampSpec
import de.faserf.common.DirectAmbilightPalette
import de.faserf.common.FaserfLogger
import de.faserf.common.TuningConfig
import kotlin.math.roundToInt

/**
 * Applies direct in-process palettes (from Launcher or Screensaver) and DRM warm-bias
 * fallbacks to active Ambilight lamps while enforcing deadbands, budgets, and per-lamp floors.
 */
internal object AmbilightDirectPaletteHandler {
    val WARM_DRM_BIAS_RGB = RgbColor(255, 165, 90)
    const val ESSTISCH_ENTITY_ID = "light.stehlampe_esstisch"

    private val EXCLUDED_AMBI_LIGHTS = setOf(
        "light.stehlampe_oben",
        "light.stehlampe_unten",
        ESSTISCH_ENTITY_ID,
    )

    fun filterEligibleLamps(lamps: List<SpatialLampSpec>): List<SpatialLampSpec> =
        lamps.filter { it.enabled && it.entityId.lowercase() !in EXCLUDED_AMBI_LIGHTS }

    fun unpackRgb(argb: Int): RgbColor = RgbColor(
        r = (argb shr 16) and 0xFF,
        g = (argb shr 8) and 0xFF,
        b = argb and 0xFF,
    )

    fun colorForZone(palette: DirectAmbilightPalette, zone: LampZone): RgbColor = when (zone) {
        LampZone.LEFT -> unpackRgb(palette.leftRgb)
        LampZone.RIGHT -> unpackRgb(palette.rightRgb)
        LampZone.TOP, LampZone.BEHIND_TV -> unpackRgb(palette.topRgb)
        LampZone.BOTTOM, LampZone.AMBIENT -> unpackRgb(palette.dominantRgb)
    }

    fun scaledBrightness(
        spec: SpatialLampSpec,
        scale: Float,
        nightModeActive: Boolean,
        nightMaxBrightnessPct: Int,
    ): Int {
        val minB = spec.minBrightnessPct.coerceIn(1, 100)
        val rawMax = spec.maxBrightnessPct.coerceIn(minB, 100)
        val effectiveMax = if (nightModeActive) {
            minOf(rawMax, nightMaxBrightnessPct.coerceIn(1, 100)).coerceAtLeast(minB)
        } else {
            rawMax
        }
        val base = ((minB + effectiveMax) / 2f).roundToInt()
        return (base * scale.coerceIn(0.05f, 1.20f)).roundToInt().coerceIn(minB, effectiveMax)
    }

    suspend fun pushDirectPalette(
        palette: DirectAmbilightPalette,
        cfg: TuningConfig,
        lamps: List<SpatialLampSpec>,
        activeLights: Map<String, Boolean>,
        lastSentRgb: MutableMap<String, RgbColor>,
        lastSentBrightness: MutableMap<String, Int>,
        lastSendMsByEntity: MutableMap<String, Long>,
        nightModeActive: Boolean,
        budget: BudgetGuard,
        haClient: HaLightClient,
        nowMs: Long,
        onSuccess: (Long) -> Unit,
        onFailure: () -> Unit,
    ) {
        val profile = AmbilightProfile.resolve(cfg)
        val eligible = filterEligibleLamps(lamps)
        for (lamp in eligible) {
            val id = lamp.entityId
            if (activeLights[id] != true) continue
            val rawColor = colorForZone(palette, lamp.zone)
            val color = ColorMath.applyWarmWhiteBalance(
                ColorMath.boostSaturation(rawColor, profile.saturationBoost),
                cfg.ambilightWarmthBias,
            )
            val targetBri = scaledBrightness(lamp, palette.brightnessScale, nightModeActive, cfg.ambilightNightMaxBrightness)
            val prevRgb = lastSentRgb[id]
            val prevBri = lastSentBrightness[id]
            val colorChanged = prevRgb == null || ColorMath.deltaE76(prevRgb, color) >= profile.deltaE
            val briChanged = prevBri == null || kotlin.math.abs(targetBri - prevBri) >= 3
            if ((!colorChanged && !briChanged) || !budget.canConsume(cfg.ambilightDailyBudget, 1)) continue

            val ok = haClient.setColor(listOf(id), color, transitionSeconds = palette.transitionSeconds, brightnessPct = targetBri)
            if (ok) {
                lastSentRgb[id] = color
                lastSentBrightness[id] = targetBri
                lastSendMsByEntity[id] = nowMs
                budget.record(1)
                onSuccess(System.currentTimeMillis())
            } else {
                onFailure()
                return
            }
        }
        if (palette.source == "screensaver") {
            runCatching {
                haClient.fireWallpaperSyncEvent(
                    active = true,
                    rgb = unpackRgb(palette.dominantRgb),
                    brightnessFactor = palette.brightnessScale,
                )
            }.onFailure { FaserfLogger.d("Ambilight", "Wallpaper sync event skipped: ${it.message}") }
        }
    }
}
