// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.app.KeyguardManager
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import de.faserf.automation.AutomationRule
import de.faserf.automation.SensorGestureKind
import de.faserf.automation.TriggerSpec
import de.faserf.common.FaserfLogger
import kotlin.math.sqrt

/**
 * Pure JVM evaluator enforcing multi-peak shake detection, lockscreen/screen-off suppression,
 * and edge-triggered hysteresis with cooldowns for hardware sensor automations.
 */
internal class SensorGestureEvaluator {
    private var lastShakePeakMs: Long = 0L
    private var shakePeakCount: Int = 0
    private var lastShakeTriggerMs: Long = 0L

    private var faceDownArmed: Boolean = false
    private var lastFaceDownTriggerMs: Long = 0L

    private var proximityArmed: Boolean = false
    private var lastProximityTriggerMs: Long = 0L

    private var lightArmed: Boolean = false
    private var lastLightTriggerMs: Long = 0L

    fun reset() {
        lastShakePeakMs = 0L
        shakePeakCount = 0
        lastShakeTriggerMs = 0L
        faceDownArmed = false
        lastFaceDownTriggerMs = 0L
        proximityArmed = false
        lastProximityTriggerMs = 0L
        lightArmed = false
        lastLightTriggerMs = 0L
    }

    fun onAccelerometer(
        x: Float,
        y: Float,
        z: Float,
        nowMs: Long,
        activeKinds: Set<SensorGestureKind>,
        shakeOptInEnabled: Boolean,
        isScreenInteractive: Boolean,
        isKeyguardLocked: Boolean,
        minShakeThreshold: Float,
    ): List<Pair<SensorGestureKind, Float>> {
        val out = mutableListOf<Pair<SensorGestureKind, Float>>()
        if (SensorGestureKind.SHAKE in activeKinds) {
            val allowed = shakeOptInEnabled && isScreenInteractive && !isKeyguardLocked
            if (!allowed) {
                shakePeakCount = 0
                lastShakePeakMs = 0L
            } else {
                val netG = sqrt(x * x + y * y + z * z) - SensorManager.GRAVITY_EARTH
                val effectiveThreshold = maxOf(minShakeThreshold, MIN_SHAKE_THRESHOLD)
                if ((lastShakeTriggerMs == 0L || nowMs - lastShakeTriggerMs >= SHAKE_COOLDOWN_MS) && netG >= effectiveThreshold) {
                    if (shakePeakCount == 0 || nowMs - lastShakePeakMs > SHAKE_WINDOW_MS) {
                        shakePeakCount = 1
                        lastShakePeakMs = nowMs
                    } else if (nowMs - lastShakePeakMs >= SHAKE_PEAK_MIN_GAP_MS) {
                        shakePeakCount += 1
                        lastShakePeakMs = nowMs
                        if (shakePeakCount >= SHAKE_REQUIRED_PEAKS) {
                            shakePeakCount = 0
                            lastShakePeakMs = 0L
                            lastShakeTriggerMs = nowMs
                            out += SensorGestureKind.SHAKE to netG
                        }
                    }
                } else if (shakePeakCount > 0 && nowMs - lastShakePeakMs > SHAKE_WINDOW_MS) {
                    shakePeakCount = 0
                    lastShakePeakMs = 0L
                }
            }
        }
        if (SensorGestureKind.FACE_DOWN in activeKinds) {
            if (z >= FACE_DOWN_REARM_Z) {
                faceDownArmed = true
            } else if (faceDownArmed && z < FACE_DOWN_TRIGGER_Z && (lastFaceDownTriggerMs == 0L || nowMs - lastFaceDownTriggerMs >= FACE_DOWN_COOLDOWN_MS)) {
                faceDownArmed = false
                lastFaceDownTriggerMs = nowMs
                out += SensorGestureKind.FACE_DOWN to -z
            }
        }
        return out
    }

    fun onProximity(distanceCm: Float, nowMs: Long): Pair<SensorGestureKind, Float>? {
        if (distanceCm >= PROXIMITY_FAR_CM) {
            proximityArmed = true
            return null
        }
        if (proximityArmed && distanceCm < PROXIMITY_NEAR_CM && (lastProximityTriggerMs == 0L || nowMs - lastProximityTriggerMs >= PROXIMITY_COOLDOWN_MS)) {
            proximityArmed = false
            lastProximityTriggerMs = nowMs
            return SensorGestureKind.PROXIMITY_NEAR to distanceCm
        }
        return null
    }

    fun onLight(lux: Float, nowMs: Long, maxLightThreshold: Float): Pair<SensorGestureKind, Float>? {
        val rearmLux = maxLightThreshold * LIGHT_REARM_FACTOR + LIGHT_REARM_OFFSET
        if (lux >= rearmLux) {
            lightArmed = true
            return null
        }
        if (lightArmed && lux < maxLightThreshold && (lastLightTriggerMs == 0L || nowMs - lastLightTriggerMs >= LIGHT_COOLDOWN_MS)) {
            lightArmed = false
            lastLightTriggerMs = nowMs
            return SensorGestureKind.LIGHT_LUX_BELOW to lux
        }
        return null
    }

    companion object {
        const val MIN_SHAKE_THRESHOLD = 12f
        const val SHAKE_REQUIRED_PEAKS = 2
        const val SHAKE_PEAK_MIN_GAP_MS = 120L
        const val SHAKE_WINDOW_MS = 650L
        const val SHAKE_COOLDOWN_MS = 3_000L

        const val FACE_DOWN_TRIGGER_Z = -8.5f
        const val FACE_DOWN_REARM_Z = -7.0f
        const val FACE_DOWN_COOLDOWN_MS = 5_000L

        const val PROXIMITY_NEAR_CM = 1f
        const val PROXIMITY_FAR_CM = 3f
        const val PROXIMITY_COOLDOWN_MS = 3_000L

        const val LIGHT_REARM_FACTOR = 1.2f
        const val LIGHT_REARM_OFFSET = 5f
        const val LIGHT_COOLDOWN_MS = 10_000L

        fun resolveEffectiveSensorKinds(
            ruleKinds: Set<SensorGestureKind>,
            shakeOptInEnabled: Boolean,
            isScreenInteractive: Boolean,
            isKeyguardLocked: Boolean,
        ): Set<SensorGestureKind> {
            if (ruleKinds.isEmpty()) return emptySet()
            return if (!shakeOptInEnabled || !isScreenInteractive || isKeyguardLocked) {
                ruleKinds - SensorGestureKind.SHAKE
            } else {
                ruleKinds
            }
        }
    }
}

/**
 * Event-driven, power-efficient hardware sensor trigger monitor:
 * - Shake triggers are strictly opt-in (OFF by default) and disabled on lockscreen / screen-off.
 * - Sensors are registered only while active rules need them, using hardware batching.
 */
object AutomationSensorMonitor : SensorEventListener {
    private const val TAG = "AutoSensorMon"
    private const val PREFS_NAME = "faserf_automation_sensor_prefs"
    private const val KEY_SHAKE_OPT_IN = "shake_triggers_enabled"

    private const val ACCEL_SAMPLING_US = 200_000
    private const val ACCEL_BATCH_LATENCY_US = 250_000
    private const val PROXIMITY_BATCH_LATENCY_US = 500_000
    private const val LIGHT_SAMPLING_US = 500_000
    private const val LIGHT_BATCH_LATENCY_US = 1_000_000

    private val evaluator = SensorGestureEvaluator()

    @Volatile private var appContext: Context? = null
    @Volatile private var sensorManager: SensorManager? = null
    @Volatile private var cachedRules: List<AutomationRule> = emptyList()
    @Volatile private var ruleKinds: Set<SensorGestureKind> = emptySet()
    @Volatile private var activeKinds: Set<SensorGestureKind> = emptySet()
    @Volatile private var minShakeThreshold: Float = SensorGestureEvaluator.MIN_SHAKE_THRESHOLD
    @Volatile private var maxLightThreshold: Float = 20f
    @Volatile private var shakeOptInCached: Boolean = false
    @Volatile private var lastTriggeredKind: SensorGestureKind? = null
    @Volatile private var lastTriggeredAtMs: Long = 0L

    fun isShakeOptInEnabled(context: Context): Boolean {
        val enabled = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SHAKE_OPT_IN, false)
        shakeOptInCached = enabled
        return enabled
    }

    fun setShakeOptInEnabled(context: Context, enabled: Boolean) {
        val ctx = context.applicationContext
        appContext = ctx
        shakeOptInCached = enabled
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SHAKE_OPT_IN, enabled)
            .apply()
        resyncListeners(ctx)
    }

    fun syncWithRules(context: Context, rules: List<AutomationRule>) {
        val ctx = context.applicationContext
        appContext = ctx
        shakeOptInCached = isShakeOptInEnabled(ctx)
        cachedRules = rules
        val sensorTriggers = rules
            .filter { it.enabled }
            .flatMap { it.triggers }
            .filterIsInstance<TriggerSpec.SensorGesture>()
        ruleKinds = sensorTriggers.map { it.kind }.toSet()
        minShakeThreshold = sensorTriggers
            .filter { it.kind == SensorGestureKind.SHAKE }
            .minOfOrNull { it.threshold }
            ?.let { maxOf(it, SensorGestureEvaluator.MIN_SHAKE_THRESHOLD) }
            ?: SensorGestureEvaluator.MIN_SHAKE_THRESHOLD
        maxLightThreshold = sensorTriggers
            .filter { it.kind == SensorGestureKind.LIGHT_LUX_BELOW }
            .maxOfOrNull { it.threshold }
            ?: 20f
        resyncListeners(ctx)
    }

    fun onScreenOrLockStateChanged(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        resyncListeners(ctx)
    }

    fun countEnabledRules(shakeOnly: Boolean = false): Int =
        cachedRules.count { rule ->
            rule.enabled && rule.triggers.any { trigger ->
                trigger is TriggerSpec.SensorGesture && (!shakeOnly || trigger.kind == SensorGestureKind.SHAKE)
            }
        }

    fun lastTriggeredSummary(): String {
        val kind = lastTriggeredKind ?: return "No sensor triggers fired yet"
        val agoSec = ((System.currentTimeMillis() - lastTriggeredAtMs) / 1_000L).coerceAtLeast(0L)
        return "Last: ${kind.name} (${agoSec}s ago)"
    }

    private fun isScreenInteractive(ctx: Context): Boolean =
        (ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive ?: true

    private fun isKeyguardLocked(ctx: Context): Boolean =
        (ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked ?: false

    private fun resyncListeners(ctx: Context) {
        val needed = SensorGestureEvaluator.resolveEffectiveSensorKinds(
            ruleKinds = ruleKinds,
            shakeOptInEnabled = shakeOptInCached,
            isScreenInteractive = isScreenInteractive(ctx),
            isKeyguardLocked = isKeyguardLocked(ctx),
        )
        if (needed == activeKinds) return
        val sm = (ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager) ?: return
        sensorManager = sm
        sm.unregisterListener(this)
        evaluator.reset()
        activeKinds = needed
        if (needed.isEmpty()) {
            FaserfLogger.d(TAG, "No active sensor triggers — all hardware listeners unregistered")
            return
        }
        if (SensorGestureKind.SHAKE in needed || SensorGestureKind.FACE_DOWN in needed) {
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                sm.registerListener(this, it, ACCEL_SAMPLING_US, ACCEL_BATCH_LATENCY_US)
            }
        }
        if (SensorGestureKind.PROXIMITY_NEAR in needed) {
            sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let {
                sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL, PROXIMITY_BATCH_LATENCY_US)
            }
        }
        if (SensorGestureKind.LIGHT_LUX_BELOW in needed) {
            sm.getDefaultSensor(Sensor.TYPE_LIGHT)?.let {
                sm.registerListener(this, it, LIGHT_SAMPLING_US, LIGHT_BATCH_LATENCY_US)
            }
        }
        FaserfLogger.i(TAG, "Registered batched sensor listeners for $needed")
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        val ctx = appContext
        val now = System.currentTimeMillis()
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                val fired = evaluator.onAccelerometer(
                    x = event.values.getOrElse(0) { 0f },
                    y = event.values.getOrElse(1) { 0f },
                    z = event.values.getOrElse(2) { 0f },
                    nowMs = now,
                    activeKinds = activeKinds,
                    shakeOptInEnabled = shakeOptInCached,
                    isScreenInteractive = ctx?.let(::isScreenInteractive) ?: true,
                    isKeyguardLocked = ctx?.let(::isKeyguardLocked) ?: false,
                    minShakeThreshold = minShakeThreshold,
                )
                fired.forEach { (kind, value) -> emitTrigger(kind, value, now) }
            }
            Sensor.TYPE_PROXIMITY -> {
                if (SensorGestureKind.PROXIMITY_NEAR !in activeKinds) return
                evaluator.onProximity(event.values.getOrElse(0) { 5f }, now)
                    ?.let { (kind, value) -> emitTrigger(kind, value, now) }
            }
            Sensor.TYPE_LIGHT -> {
                if (SensorGestureKind.LIGHT_LUX_BELOW !in activeKinds) return
                evaluator.onLight(event.values.getOrElse(0) { 100f }, now, maxLightThreshold)
                    ?.let { (kind, value) -> emitTrigger(kind, value, now) }
            }
        }
    }

    private fun emitTrigger(kind: SensorGestureKind, value: Float, nowMs: Long) {
        lastTriggeredKind = kind
        lastTriggeredAtMs = nowMs
        FaserfLogger.i(TAG, "Sensor trigger fired: $kind (value=$value)")
        AutomationRuntimeBridge.dispatchSensorGesture(kind, value)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
