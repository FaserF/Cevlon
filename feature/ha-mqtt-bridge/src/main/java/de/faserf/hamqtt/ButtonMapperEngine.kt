// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/** Captured hardware button metadata emitted by the Live Button Recorder. */
data class CapturedKeyEvent(
    val keyCode: Int,
    val scanCode: Int,
    val deviceName: String = "",
)

/** Runtime context snapshot evaluated against [ButtonConstraint]s. */
data class ButtonEvalContext(
    val foregroundPackage: String,
    val isTv: Boolean,
    val screenOn: Boolean = true,
    val mediaPlaying: Boolean = false,
)

/** Outcome of evaluating a hardware key event; [consume] must be true on ACTION_DOWN to block OEM apps. */
data class KeyEventDecision(
    val consume: Boolean,
    val matchedRule: ButtonRule? = null,
)

/**
 * Pure Kotlin state machine for Universal Button & Key Mapper.
 * Handles hardware KeyCode/ScanCode matching, Single/Double/Long press detection,
 * OEM app-launch interception with anti-loop bypass, constraints, and Live Recording.
 */
class ButtonMapperEngine {
    private val lastTapDownMs = ConcurrentHashMap<String, Long>()
    private val lastTapUpMs = ConcurrentHashMap<String, Long>()
    private val pendingSingleKey = ConcurrentHashMap<String, Long>()
    private val bypassedPackagesUntilMs = ConcurrentHashMap<String, Long>()
    private val lastOemInterceptMs = ConcurrentHashMap<String, Long>()
    private val recordingConsumedSig = ConcurrentHashMap<String, Long>()

    @Volatile
    private var liveRecorderCallback: ((CapturedKeyEvent) -> Unit)? = null

    @Volatile
    var lastSeenKeyEvent: CapturedKeyEvent? = null
        private set

    @Volatile
    var lastInterceptSummary: String = ""
        private set

    private val _diagnosticsTick = MutableStateFlow(0L)
    val diagnosticsTick: StateFlow<Long> = _diagnosticsTick.asStateFlow()

    val isRecording: Boolean get() = liveRecorderCallback != null

    /** True while recording or awaiting the matching ACTION_UP of a captured key. */
    fun isKeyFilterNeededForRecording(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (liveRecorderCallback != null) return true
        recordingConsumedSig.entries.removeIf { it.value < nowMs }
        return recordingConsumedSig.isNotEmpty()
    }

    fun startRecording(onCaptured: (CapturedKeyEvent) -> Unit) {
        liveRecorderCallback = onCaptured
        LauncherAccessibilityService.syncKeyEventFilterIfConnected()
    }

    fun stopRecording() {
        liveRecorderCallback = null
        LauncherAccessibilityService.syncKeyEventFilterIfConnected()
    }

    /** Allows a package to open without OEM-intercept redirecting for [durationMs]. */
    fun allowPackageTemporarily(pkg: String, nowMs: Long, durationMs: Long = 10_000L) {
        if (pkg.isBlank()) return
        bypassedPackagesUntilMs[pkg] = nowMs + durationMs.coerceAtLeast(1_000L)
    }

    /** Processes a hardware key event, returning whether to consume it AND any matched [ButtonRule]. */
    fun handleKeyEvent(
        config: ButtonMapperConfig,
        keyCode: Int,
        scanCode: Int,
        isDown: Boolean,
        repeatCount: Int,
        nowMs: Long,
        ctx: ButtonEvalContext,
        deviceName: String = "",
    ): KeyEventDecision {
        val sig = "${keyCode}_$scanCode"
        if (isDown && repeatCount == 0 && (isRecording || config.enabled)) {
            lastSeenKeyEvent = CapturedKeyEvent(keyCode = keyCode, scanCode = scanCode, deviceName = deviceName)
            _diagnosticsTick.value = _diagnosticsTick.value + 1L
        }
        if (isDown && repeatCount == 0) {
            liveRecorderCallback?.let { cb ->
                liveRecorderCallback = null
                recordingConsumedSig[sig] = nowMs + 1_200L
                cb(CapturedKeyEvent(keyCode = keyCode, scanCode = scanCode, deviceName = deviceName))
                LauncherAccessibilityService.syncKeyEventFilterIfConnected(delayedReconcileMs = 1_250L)
                return KeyEventDecision(consume = true, matchedRule = null)
            }
        }
        val recExpire = recordingConsumedSig[sig]
        if (!isDown && recExpire != null) {
            recordingConsumedSig.remove(sig)
            LauncherAccessibilityService.syncKeyEventFilterIfConnected()
            if (nowMs <= recExpire) return KeyEventDecision(consume = true, matchedRule = null)
        }
        if (!config.enabled) return KeyEventDecision(consume = false, matchedRule = null)

        val candidates = config.rules.filter { rule ->
            rule.enabled &&
                rule.trigger.matchesKey(keyCode, scanCode) &&
                rule.constraint.matches(ctx)
        }
        if (candidates.isEmpty()) return KeyEventDecision(consume = false, matchedRule = null)

        if (isDown) {
            if (repeatCount == 0) lastTapDownMs[sig] = nowMs
            val longRule = candidates.firstOrNull { it.trigger.pressType == ButtonPressType.LONG }
            if (longRule != null) {
                val downAt = lastTapDownMs[sig] ?: nowMs
                if (nowMs - downAt >= longRule.trigger.longPressDelayMs) {
                    lastTapDownMs.remove(sig)
                    pendingSingleKey.remove(sig)
                    return KeyEventDecision(consume = true, matchedRule = longRule)
                }
            }
            // Always consume ACTION_DOWN for mapped keys so OEM/TCL firmware does not launch its stock app.
            return KeyEventDecision(consume = true, matchedRule = null)
        }

        // ACTION_UP
        val downAt = lastTapDownMs.remove(sig) ?: nowMs
        val heldMs = nowMs - downAt
        val longRule = candidates.firstOrNull { it.trigger.pressType == ButtonPressType.LONG }
        if (longRule != null && heldMs >= longRule.trigger.longPressDelayMs) {
            pendingSingleKey.remove(sig)
            return KeyEventDecision(consume = true, matchedRule = longRule)
        }

        val doubleRule = candidates.firstOrNull { it.trigger.pressType == ButtonPressType.DOUBLE }
        val prevUp = lastTapUpMs[sig]
        lastTapUpMs[sig] = nowMs
        if (doubleRule != null && prevUp != null && (nowMs - prevUp) <= doubleRule.trigger.doublePressWindowMs) {
            lastTapUpMs.remove(sig)
            pendingSingleKey.remove(sig)
            return KeyEventDecision(consume = true, matchedRule = doubleRule)
        }

        return KeyEventDecision(
            consume = true,
            matchedRule = candidates.firstOrNull { it.trigger.pressType == ButtonPressType.SINGLE },
        )
    }

    /** Backwards-compatible convenience returning only the matched [ButtonRule]. */
    fun onKeyEvent(
        config: ButtonMapperConfig,
        keyCode: Int,
        scanCode: Int,
        isDown: Boolean,
        repeatCount: Int,
        nowMs: Long,
        ctx: ButtonEvalContext,
        deviceName: String = "",
    ): ButtonRule? = handleKeyEvent(
        config = config,
        keyCode = keyCode,
        scanCode = scanCode,
        isDown = isDown,
        repeatCount = repeatCount,
        nowMs = nowMs,
        ctx = ctx,
        deviceName = deviceName,
    ).matchedRule

    /** Evaluates an OEM vendor app-launch window transition (e.g. TCL remote buttons). */
    fun onWindowPackageChanged(
        config: ButtonMapperConfig,
        pkg: String,
        nowMs: Long,
        ctx: ButtonEvalContext,
        debounceMs: Long = 900L,
    ): ButtonRule? {
        if (!config.enabled || pkg.isBlank()) return null
        val bypassUntil = bypassedPackagesUntilMs[pkg] ?: 0L
        if (nowMs < bypassUntil) return null

        val lastIntercept = lastOemInterceptMs[pkg] ?: 0L
        if (nowMs - lastIntercept < debounceMs) return null

        val match = config.rules.firstOrNull { rule ->
            rule.enabled &&
                rule.trigger.matchesOemPackage(pkg) &&
                rule.constraint.matches(ctx)
        } ?: return null

        lastOemInterceptMs[pkg] = nowMs
        lastInterceptSummary = "App $pkg -> ${match.label}"
        _diagnosticsTick.value = _diagnosticsTick.value + 1L
        return match
    }

    companion object {
        /** Resolves the first available launch target from a [ButtonAction.launchTargets] chain. */
        fun resolveLaunchTarget(
            targets: List<String>,
            isPackageInstalled: (String) -> Boolean,
        ): String? = targets.firstOrNull { raw ->
            val trimmed = raw.trim()
            when {
                trimmed.startsWith("virtual:") -> trimmed.removePrefix("virtual:").isNotBlank()
                trimmed.startsWith("package:") -> isPackageInstalled(trimmed.removePrefix("package:"))
                else -> false
            }
        }
    }
}

private fun ButtonTrigger.matchesOemPackage(pkg: String): Boolean {
    if (oemInterceptPackage.isBlank()) return false
    return oemInterceptPackage.split(',')
        .any { it.trim().equals(pkg, ignoreCase = true) }
}

private fun ButtonTrigger.matchesKey(eventKeyCode: Int, eventScanCode: Int): Boolean {
    if (keyCode == 0 && scanCode == 0) return false
    val keyOk = keyCode == 0 || keyCode == eventKeyCode
    val scanOk = scanCode == 0 || scanCode == eventScanCode
    return keyOk && scanOk
}

private fun ButtonConstraint.matches(ctx: ButtonEvalContext): Boolean {
    if (screenOnOnly && !ctx.screenOn) return false
    if (mediaPlayingOnly && !ctx.mediaPlaying) return false
    when (deviceFilter) {
        ButtonDeviceFilter.TV -> if (!ctx.isTv) return false
        ButtonDeviceFilter.PHONE -> if (ctx.isTv) return false
        ButtonDeviceFilter.ALL -> Unit
    }
    if (onlyInPackages.isNotEmpty() && ctx.foregroundPackage !in onlyInPackages) return false
    if (exceptInPackages.isNotEmpty() && ctx.foregroundPackage in exceptInPackages) return false
    return true
}
