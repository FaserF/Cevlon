// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ambilight

import de.faserf.ambilight.LampDistance
import de.faserf.ambilight.LampZone
import de.faserf.ambilight.RoomPresets
import de.faserf.ambilight.SpatialLampSpec
import de.faserf.common.DirectAmbilightPalette
import de.faserf.common.FaserfLogger
import de.faserf.common.TuningConfig
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Applies direct in-process palettes (from Launcher or Screensaver) and DRM warm-bias
 * fallbacks to active Ambilight lamps while enforcing deadbands, budgets, and per-lamp floors.
 */
internal object AmbilightDirectPaletteHandler {
    val WARM_DRM_BIAS_RGB = RgbColor(255, 165, 90)
    val WARM_START_RGB = RgbColor(255, 167, 87)
    const val ESSTISCH_ENTITY_ID = "light.stehlampe_esstisch"

    private val EXCLUDED_AMBI_LIGHTS = setOf(
        "light.stehlampe_oben",
        "light.stehlampe_unten",
        ESSTISCH_ENTITY_ID,
    )

    fun filterEligibleLamps(lamps: List<SpatialLampSpec>): List<SpatialLampSpec> =
        lamps.filter { it.enabled && it.entityId.lowercase() !in EXCLUDED_AMBI_LIGHTS }

    fun shouldApplyDirectPalette(palette: DirectAmbilightPalette?, launcherForeground: Boolean): Boolean =
        palette != null && (palette.source != "launcher" || launcherForeground)

    fun lampConfigSignature(cfg: TuningConfig): String =
        "${cfg.ambilightRoomProfile}|${cfg.ambilightLampsJson}|${cfg.ambilightWholeEntities}|${cfg.ambilightParentEntity}|${cfg.ambilightAdaptiveLightingSwitch}"

    fun resolveConfiguredLamps(cfg: TuningConfig): List<SpatialLampSpec> {
        val raw = when {
            cfg.ambilightLampsJson.isNotBlank() ->
                RoomPresets.resolveLamps(cfg.ambilightRoomProfile, cfg.ambilightLampsJson)
            cfg.wholeEntityList().isNotEmpty() -> {
                val entities = cfg.wholeEntityList().map { it.trim() }.filter { it.isNotBlank() }.distinct()
                entities.mapIndexed { idx, id ->
                    val zone = when {
                        entities.size == 2 && idx == 0 -> LampZone.LEFT
                        entities.size == 2 && idx == 1 -> LampZone.RIGHT
                        else -> LampZone.AMBIENT
                    }
                    SpatialLampSpec(
                        entityId = id,
                        label = id.substringAfter('.').replace('_', ' ').replaceFirstChar { it.uppercase() },
                        zone = zone,
                        distance = LampDistance.NEAR,
                        minBrightnessPct = 20,
                        maxBrightnessPct = 75,
                        dynamicBrightness = true,
                        enabled = true,
                        adaptiveLightingSwitch = cfg.ambilightAdaptiveLightingSwitch,
                    )
                }
            }
            else -> RoomPresets.forProfile(cfg.ambilightRoomProfile)
        }
        return filterEligibleLamps(raw)
    }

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
        globalMinBrightnessPct: Int = 15,
    ): Int {
        val minB = maxOf(spec.minBrightnessPct, globalMinBrightnessPct).coerceIn(1, 100)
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
            val targetBri = scaledBrightness(lamp, palette.brightnessScale, nightModeActive, cfg.ambilightNightMaxBrightness, cfg.ambilightMinBrightness)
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

    fun resolveFallbackColor(
        palette: ArtworkPalette,
        zone: LampZone,
        warmthBias: Float,
        isDrmFallback: Boolean,
    ): RgbColor = if (isDrmFallback) {
        ColorMath.applyWarmWhiteBalance(palette.top, warmthBias)
    } else {
        ColorMath.applyWarmWhiteBalance(ColorMath.boostSaturation(palette.colorForZone(zone), 1.08f), warmthBias)
    }

    suspend fun pushArtworkFallback(
        cfg: TuningConfig,
        lamps: List<SpatialLampSpec>,
        profile: ResolvedAmbilightProfile,
        palette: ArtworkPalette,
        activeLights: Map<String, Boolean>,
        lastSentRgb: MutableMap<String, RgbColor>,
        lastSentBrightness: MutableMap<String, Int>,
        lastSendMsByEntity: MutableMap<String, Long>,
        haClient: HaLightClient,
        now: Long,
        onSuccess: (Long) -> Unit,
        onFailure: () -> Unit,
        isDrmFallback: Boolean = false,
    ) {
        for (lamp in lamps) {
            val id = lamp.entityId
            if (activeLights[id] != true) continue
            if (now - (lastSendMsByEntity[id] ?: 0L) < profile.wholeIntervalMs) continue
            val calibrated = resolveFallbackColor(palette, lamp.zone, cfg.ambilightWarmthBias, isDrmFallback)
            val minSafeBri = maxOf(lamp.minBrightnessPct, cfg.ambilightMinBrightness).coerceIn(1, 100)
            val prev = lastSentRgb[id]
            val prevBri = lastSentBrightness[id]
            val colorChanged = prev == null || ColorMath.deltaE76(prev, calibrated) >= profile.deltaE
            val briChanged = prevBri == null || prevBri != minSafeBri
            if (!colorChanged && !briChanged) continue
            if (haClient.setColor(listOf(id), calibrated, transitionSeconds = profile.transitionSeconds, brightnessPct = minSafeBri)) {
                lastSentRgb[id] = calibrated
                lastSentBrightness[id] = minSafeBri
                lastSendMsByEntity[id] = now
                onSuccess(System.currentTimeMillis())
            } else {
                onFailure()
                break
            }
        }
    }

    suspend fun runCalibration(lamps: List<SpatialLampSpec>, haClient: HaLightClient) {
        val saved = lamps.mapNotNull { haClient.getState(it.entityId, quiet404 = true) }
        val red = RgbColor(255, 0, 0)
        val dimWhite = RgbColor(60, 60, 60)
        for (i in lamps.indices) {
            val lamp = lamps[i]
            FaserfLogger.i("Ambilight", "Calibrating lamp ${i + 1}/${lamps.size}: ${lamp.label} (${lamp.zone.label}/${lamp.distance.label})")
            lamps.forEachIndexed { idx, other ->
                if (idx != i) haClient.setColor(listOf(other.entityId), dimWhite, brightnessPct = other.minBrightnessPct)
            }
            haClient.setColor(listOf(lamp.entityId), red, brightnessPct = lamp.maxBrightnessPct.coerceAtLeast(lamp.minBrightnessPct))
            delay(2_500L)
        }
        for (snap in saved) haClient.restore(snap)
    }
}
