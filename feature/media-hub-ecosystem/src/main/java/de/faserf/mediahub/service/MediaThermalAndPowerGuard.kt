// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** User-selectable power profile balancing animations, prefetching, and battery draw. */
enum class MediaPowerMode(val label: String) {
    STANDARD("Standard"),
    SAVER("Battery Saver"),
    EXTREME("Extreme Saver"),
}

data class MediaBackgroundBudget(
    val allowAnimations: Boolean,
    val allowPrefetch: Boolean,
    val maxPrefetchTracks: Int,
    val maxSessionPrefetchBytes: Long,
    val graphicsFpsCap: Int,
)

/**
 * Pure thermal/battery/saver policy matrix and real Android [PowerManager] thermal listener.
 */
class MediaThermalAndPowerGuard(context: Context) {
    private val powerManager = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val _thermalStatus = MutableStateFlow(currentThermalStatus())
    val thermalStatus: StateFlow<Int> = _thermalStatus.asStateFlow()

    private var listenerRegistered = false
    private val thermalListener = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        PowerManager.OnThermalStatusChangedListener { status -> _thermalStatus.value = status }
    } else null

    fun start() {
        val listener = thermalListener ?: return
        if (listenerRegistered || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching { powerManager?.addThermalStatusListener(listener) }
        listenerRegistered = true
    }

    fun stop() {
        val listener = thermalListener ?: return
        if (!listenerRegistered || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching { powerManager?.removeThermalStatusListener(listener) }
        listenerRegistered = false
    }

    fun currentThermalStatus(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        powerManager?.currentThermalStatus ?: 0
    } else 0

    fun isPowerSaveMode(): Boolean = powerManager?.isPowerSaveMode == true

    companion object {
        fun computeBudget(
            powerMode: MediaPowerMode,
            thermalStatus: Int,
            isBatterySaver: Boolean,
            isMetered: Boolean,
        ): MediaBackgroundBudget = when {
            powerMode == MediaPowerMode.EXTREME || thermalStatus >= 3 -> MediaBackgroundBudget(
                allowAnimations = false,
                allowPrefetch = false,
                maxPrefetchTracks = 0,
                maxSessionPrefetchBytes = 0L,
                graphicsFpsCap = 20,
            )
            powerMode == MediaPowerMode.SAVER || isBatterySaver || thermalStatus >= 2 -> MediaBackgroundBudget(
                allowAnimations = false,
                allowPrefetch = !isMetered,
                maxPrefetchTracks = 1,
                maxSessionPrefetchBytes = 24L * 1024 * 1024,
                graphicsFpsCap = 30,
            )
            isMetered -> MediaBackgroundBudget(
                allowAnimations = true,
                allowPrefetch = true,
                maxPrefetchTracks = 1,
                maxSessionPrefetchBytes = 32L * 1024 * 1024,
                graphicsFpsCap = 60,
            )
            else -> MediaBackgroundBudget(
                allowAnimations = true,
                allowPrefetch = true,
                maxPrefetchTracks = 3,
                maxSessionPrefetchBytes = 128L * 1024 * 1024,
                graphicsFpsCap = 60,
            )
        }
    }
}

/**
 * Estimates active Bluetooth A2DP output latency (~200 ms) with a 3-second cache so synced
 * lyrics and music-video clocks align with what the listener actually hears.
 */
class OutputLagEstimator(
    private val context: Context,
    private val cacheTtlMs: Long = 3_000L,
) {
    private var cachedOffsetMs = 0L
    private var cachedAtMs = 0L

    fun currentLagMs(isBluetoothOverride: Boolean? = null): Long {
        val now = System.currentTimeMillis()
        if (isBluetoothOverride == null && now - cachedAtMs < cacheTtlMs) return cachedOffsetMs
        val isBt = isBluetoothOverride ?: detectBluetoothRoute()
        val lag = computeLagMs(isBt)
        if (isBluetoothOverride == null) {
            cachedOffsetMs = lag
            cachedAtMs = now
        }
        return lag
    }

    private fun detectBluetoothRoute(): Boolean {
        val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
        }
    }

    companion object {
        const val DEFAULT_BLUETOOTH_LAG_MS = 200L
        fun computeLagMs(isBluetoothA2dp: Boolean, deviceOverrideMs: Long? = null): Long =
            deviceOverrideMs ?: if (isBluetoothA2dp) DEFAULT_BLUETOOTH_LAG_MS else 0L
    }
}
