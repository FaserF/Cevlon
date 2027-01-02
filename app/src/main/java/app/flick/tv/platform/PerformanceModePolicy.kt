// SPDX-License-Identifier: MIT
package app.flick.tv.platform

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Reusable hardware performance profile controlling graphics tier, motion,
 * inline video focus previews, and cache budgets across TV & phone devices.
 */
enum class PerformanceMode(val wireValue: String, val label: String) {
    AUTO("auto", "Auto (Low-RAM <= 2 GB / 32-bit TV)"),
    PERFORMANCE("performance", "Performance (Low-End)"),
    STANDARD("standard", "Standard (Full Visuals)");

    companion object {
        fun fromWire(raw: String?): PerformanceMode =
            entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

/** Pure resolver for unit testing without Android framework dependencies. */
object PerformanceModePolicy {
    const val LOW_RAM_BYTES_THRESHOLD = 2_500_000_000L

    fun isLowEndEffective(
        mode: PerformanceMode,
        isLowRamDevice: Boolean,
        totalMemBytes: Long,
        isTv: Boolean,
        isArm32Only: Boolean,
    ): Boolean = when (mode) {
        PerformanceMode.PERFORMANCE -> true
        PerformanceMode.STANDARD -> false
        PerformanceMode.AUTO ->
            isLowRamDevice || (totalMemBytes in 1L..LOW_RAM_BYTES_THRESHOLD) || (isTv && isArm32Only)
    }

    fun recommendedCoilParallelism(lowEnd: Boolean): Int = if (lowEnd) 2 else 4
    fun recommendedCoilCachePercent(lowEnd: Boolean): Double = if (lowEnd) 0.08 else 0.16
    fun recommendedKeepAliveTabs(lowEnd: Boolean): Int = if (lowEnd) 1 else 2
}

/** Persistent store for [PerformanceMode] backed by SharedPreferences. */
object PerformanceModeStore {
    private const val PREFS_NAME = "cevlon_performance_prefs"
    private const val KEY_MODE = "performance_mode"

    private val _mode = MutableStateFlow(PerformanceMode.AUTO)
    val mode: StateFlow<PerformanceMode> = _mode.asStateFlow()

    @Volatile private var loaded = false

    fun load(context: Context): PerformanceMode {
        if (!loaded) {
            val raw = context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_MODE, PerformanceMode.AUTO.wireValue)
            _mode.value = PerformanceMode.fromWire(raw)
            loaded = true
        }
        return _mode.value
    }

    fun setMode(context: Context, next: PerformanceMode) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, next.wireValue)
            .apply()
        _mode.value = next
        loaded = true
    }

    fun isLowEndEffective(context: Context): Boolean {
        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        val isTv = appCtx.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        val abis = Build.SUPPORTED_ABIS.orEmpty()
        val isArm32Only = abis.isNotEmpty() && abis.none { it.contains("64") }
        return PerformanceModePolicy.isLowEndEffective(
            mode = load(appCtx),
            isLowRamDevice = am?.isLowRamDevice == true,
            totalMemBytes = info.totalMem,
            isTv = isTv,
            isArm32Only = isArm32Only,
        )
    }
}
