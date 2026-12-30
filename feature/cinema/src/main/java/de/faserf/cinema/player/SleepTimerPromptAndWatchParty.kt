// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Pure-JVM 30-second "Still watching?" sleep-timer warning state machine.
 * Transitions IDLE -> COUNTDOWN_WARN (final 30s) -> EXPIRED, with +15m extend or dismiss.
 */
enum class SleepTimerPhase { IDLE, ARMED, WARN_STILL_WATCHING, EXPIRED }

data class SleepTimerPromptState(
    val remainingSec: Long = 0L,
    val warningThresholdSec: Long = 30L,
    val extendBySec: Long = 15L * 60L,
    val active: Boolean = false,
) {
    val phase: SleepTimerPhase
        get() = when {
            !active -> SleepTimerPhase.IDLE
            remainingSec <= 0L -> SleepTimerPhase.EXPIRED
            remainingSec <= warningThresholdSec -> SleepTimerPhase.WARN_STILL_WATCHING
            else -> SleepTimerPhase.ARMED
        }

    fun tick(elapsedSec: Long = 1L): SleepTimerPromptState =
        if (!active) this else copy(remainingSec = (remainingSec - elapsedSec.coerceAtLeast(0L)).coerceAtLeast(0L))

    fun extend(): SleepTimerPromptState =
        copy(remainingSec = remainingSec.coerceAtLeast(0L) + extendBySec, active = true)

    fun cancel(): SleepTimerPromptState = copy(remainingSec = 0L, active = false)
}

/** Pure-JVM Watch Together v2 client sync policy (drift threshold, buffering barrier, host handoff). */
enum class SyncCorrectionKind { NONE, TEMPO_CATCHUP, HARD_SEEK, WAIT_FOR_PEERS }

data class WatchTogetherSyncDecision(
    val kind: SyncCorrectionKind,
    val targetPositionMs: Long,
    val tempoRatio: Float = 1.0f,
)

object WatchTogetherSyncPolicy {
    const val DEADBAND_MS = 400L
    const val HARD_SEEK_THRESHOLD_MS = 2_500L

    fun evaluate(
        localPositionMs: Long,
        hostPositionMs: Long,
        anyPeerBuffering: Boolean,
    ): WatchTogetherSyncDecision {
        if (anyPeerBuffering) {
            return WatchTogetherSyncDecision(SyncCorrectionKind.WAIT_FOR_PEERS, hostPositionMs, 0f)
        }
        val driftMs = hostPositionMs - localPositionMs
        return when {
            abs(driftMs) <= DEADBAND_MS -> WatchTogetherSyncDecision(SyncCorrectionKind.NONE, localPositionMs, 1.0f)
            abs(driftMs) > HARD_SEEK_THRESHOLD_MS -> WatchTogetherSyncDecision(SyncCorrectionKind.HARD_SEEK, hostPositionMs, 1.0f)
            driftMs > 0L -> WatchTogetherSyncDecision(SyncCorrectionKind.TEMPO_CATCHUP, hostPositionMs, 1.05f)
            else -> WatchTogetherSyncDecision(SyncCorrectionKind.TEMPO_CATCHUP, hostPositionMs, 0.95f)
        }
    }

    /** Selects the next host peer deterministically when the current host departs. */
    fun pickNextHost(currentHostId: String, connectedPeerIds: List<String>): String? =
        connectedPeerIds.filter { it.isNotBlank() && it != currentHostId }.minOrNull()
}

internal fun WatchTogetherSyncDecision.catchupDurationMs(localPositionMs: Long, baseSpeed: Double = 1.0): Long? {
    if (kind != SyncCorrectionKind.TEMPO_CATCHUP || !tempoRatio.isFinite() || tempoRatio <= 0f || !baseSpeed.isFinite() || baseSpeed <= 0.0) return null
    if (!(baseSpeed * tempoRatio.toDouble()).isFinite()) return null
    val rateDelta = abs(baseSpeed * (tempoRatio.toDouble() - 1.0))
    if (!rateDelta.isFinite() || !(rateDelta > 0.001)) return null
    val deltaMs = abs(targetPositionMs.toDouble() - localPositionMs.toDouble())
    val rawMs = deltaMs / rateDelta
    if (!rawMs.isFinite()) return 45_000L
    return rawMs.coerceIn(500.0, 45_000.0).roundToLong()
}

internal fun WatchTogetherSyncDecision.applyTo(
    localPositionMs: Long,
    isPaused: Boolean,
    baseSpeed: Double,
    seekToMs: (Long) -> Unit,
    setTempSpeed: (Double) -> Unit,
    scheduleSpeedReset: (Long) -> Unit = {},
) {
    val safeBase = if (baseSpeed.isFinite() && baseSpeed > 0.0) baseSpeed else 1.0
    when (kind) {
        SyncCorrectionKind.NONE -> setTempSpeed(safeBase)
        SyncCorrectionKind.HARD_SEEK -> { setTempSpeed(safeBase); seekToMs(targetPositionMs) }
        SyncCorrectionKind.TEMPO_CATCHUP -> if (isPaused) {
            setTempSpeed(safeBase); seekToMs(targetPositionMs)
        } else {
            val targetSpeed = safeBase * tempoRatio.toDouble()
            if (tempoRatio.isFinite() && tempoRatio > 0f && targetSpeed.isFinite() && targetSpeed > 0.0) {
                val resetMs = catchupDurationMs(localPositionMs, safeBase)
                if (resetMs != null) {
                    setTempSpeed(targetSpeed)
                    scheduleSpeedReset(resetMs)
                } else {
                    setTempSpeed(safeBase)
                }
            } else {
                setTempSpeed(safeBase)
            }
        }
        SyncCorrectionKind.WAIT_FOR_PEERS -> Unit
    }
}
