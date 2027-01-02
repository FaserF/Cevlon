package app.flick.tv.ambilight

import de.faserf.ambilight.LampZone
import de.faserf.common.TuningConfig

/** Resolved per-zone pacing allowing active TV strips and calmer passive room lamps. */
data class ResolvedZonePacing(
    val intervalMs: Int,
    val smoothing: Float,
    val deltaE: Float,
    val transitionSeconds: Double,
)

/**
 * Resolved Ambilight pacing & smoothing profile matching the user's Calm / Cinema / Dynamic choice.
 */
data class ResolvedAmbilightProfile(
    val id: String,
    val label: String,
    val segmentIntervalMs: Int,
    val wholeIntervalMs: Int,
    val smoothing: Float,
    val deltaE: Float,
    val transitionSeconds: Double,
    val saturationBoost: Float,
) {
    /** Returns faster active pacing for behind-TV strips and calmer passive pacing for room lamps. */
    fun forZone(zone: LampZone): ResolvedZonePacing = if (zone == LampZone.BEHIND_TV) {
        when (id) {
            "dynamic" -> ResolvedZonePacing(
                intervalMs = segmentIntervalMs.coerceAtLeast(800),
                smoothing = smoothing.coerceAtMost(0.30f),
                deltaE = deltaE.coerceAtMost(8f),
                transitionSeconds = 0.6,
            )
            "cinema" -> ResolvedZonePacing(
                intervalMs = segmentIntervalMs,
                smoothing = (smoothing - 0.15f).coerceAtLeast(0.35f),
                deltaE = (deltaE - 2f).coerceAtLeast(10f),
                transitionSeconds = 1.2,
            )
            else -> ResolvedZonePacing(
                intervalMs = segmentIntervalMs,
                smoothing = smoothing,
                deltaE = deltaE,
                transitionSeconds = transitionSeconds,
            )
        }
    } else {
        when (id) {
            "dynamic" -> ResolvedZonePacing(
                intervalMs = wholeIntervalMs.coerceAtLeast(1_500),
                smoothing = (smoothing + 0.10f).coerceAtMost(0.55f),
                deltaE = (deltaE + 2f).coerceAtLeast(10f),
                transitionSeconds = 1.2,
            )
            else -> ResolvedZonePacing(
                intervalMs = wholeIntervalMs,
                smoothing = smoothing,
                deltaE = deltaE,
                transitionSeconds = transitionSeconds,
            )
        }
    }
}

object AmbilightProfile {
    val ALL_IDS = listOf("calm", "cinema", "dynamic")

    fun resolve(cfg: TuningConfig): ResolvedAmbilightProfile = when (cfg.ambilightProfile.lowercase()) {
        "cinema" -> ResolvedAmbilightProfile(
            id = "cinema",
            label = "Cinema",
            segmentIntervalMs = cfg.ambilightMinIntervalMs.coerceAtLeast(3_000),
            wholeIntervalMs = cfg.ambilightWholeMinIntervalMs.coerceAtLeast(4_000),
            smoothing = cfg.ambilightSmoothing.coerceAtLeast(0.60f),
            deltaE = cfg.ambilightDeltaE.coerceAtLeast(12f),
            transitionSeconds = 2.0,
            saturationBoost = cfg.ambilightSaturationBoost.coerceAtMost(1.20f),
        )
        "dynamic" -> ResolvedAmbilightProfile(
            id = "dynamic",
            label = "Dynamic",
            segmentIntervalMs = cfg.ambilightMinIntervalMs.coerceAtMost(2_000).coerceAtLeast(800),
            wholeIntervalMs = cfg.ambilightWholeMinIntervalMs.coerceAtLeast(1_500).coerceAtMost(4_000),
            smoothing = cfg.ambilightSmoothing.coerceAtMost(0.45f),
            deltaE = cfg.ambilightDeltaE.coerceAtMost(12f).coerceAtLeast(8f),
            transitionSeconds = 1.0,
            saturationBoost = cfg.ambilightSaturationBoost.coerceIn(1.10f, 1.45f),
        )
        else -> ResolvedAmbilightProfile(
            id = "calm",
            label = "Calm",
            segmentIntervalMs = cfg.ambilightMinIntervalMs.coerceAtLeast(5_000),
            wholeIntervalMs = cfg.ambilightWholeMinIntervalMs.coerceAtLeast(5_000),
            smoothing = cfg.ambilightSmoothing.coerceAtLeast(0.75f),
            deltaE = cfg.ambilightDeltaE.coerceAtLeast(16f),
            transitionSeconds = 2.5,
            saturationBoost = cfg.ambilightSaturationBoost.coerceAtMost(1.05f),
        )
    }

    fun nextId(current: String): String {
        val idx = ALL_IDS.indexOf(current.lowercase())
        return ALL_IDS[(idx + 1).mod(ALL_IDS.size)]
    }

    fun labelFor(id: String): String = when (id.lowercase()) {
        "cinema" -> "Cinema"
        "dynamic" -> "Dynamic"
        else -> "Calm"
    }
}
