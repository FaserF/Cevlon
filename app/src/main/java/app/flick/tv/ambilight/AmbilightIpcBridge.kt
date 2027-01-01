// SPDX-License-Identifier: MIT
package app.flick.tv.ambilight

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight IPC bridge between the main UI process (`AmbilightController`) and the isolated
 * `:ambilight` process (`ScreenCaptureService`) so MediaProjection/ImageReader Gralloc memory
 * stays completely out of the launcher UI process.
 */
object AmbilightIpcBridge {
    const val ACTION_STATE = "app.flick.tv.ambilight.STATE"
    const val ACTION_FRAME = "app.flick.tv.ambilight.FRAME"
    const val ACTION_CONTROL = "app.flick.tv.ambilight.CONTROL"

    const val EXTRA_RUNNING = "running"
    const val EXTRA_PIXELS = "pixels"
    const val EXTRA_WIDTH = "width"
    const val EXTRA_HEIGHT = "height"
    const val EXTRA_TS_MS = "ts_ms"
    const val EXTRA_OP = "op"
    const val EXTRA_PAUSED = "paused"
    const val EXTRA_SLOW_POLL = "slow_poll"
    const val EXTRA_FPS = "fps"
    const val EXTRA_DURATION_MS = "duration_ms"

    const val OP_SET_CONFIG = "set_config"
    const val OP_PAUSE_INTERACTION = "pause_interaction"

    private val mainReceiverInstalled = AtomicBoolean(false)
    @Volatile var remoteRunning: Boolean = false
        private set
    @Volatile private var lastSentPaused: Boolean? = null
    @Volatile private var lastSentSlowPoll: Boolean? = null
    @Volatile private var lastSentFps: Int? = null

    fun installMainReceiver(context: Context, onFrame: (CapturedFrame) -> Unit) {
        if (!mainReceiverInstalled.compareAndSet(false, true)) return
        val app = context.applicationContext
        val rx = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    ACTION_STATE -> {
                        val running = intent.getBooleanExtra(EXTRA_RUNNING, false)
                        if (running != remoteRunning) resetSentConfig()
                        remoteRunning = running
                    }
                    ACTION_FRAME -> {
                        val pixels = intent.getIntArrayExtra(EXTRA_PIXELS) ?: return
                        val w = intent.getIntExtra(EXTRA_WIDTH, ScreenCaptureService.CAPTURE_WIDTH)
                        val h = intent.getIntExtra(EXTRA_HEIGHT, ScreenCaptureService.CAPTURE_HEIGHT)
                        val ts = intent.getLongExtra(EXTRA_TS_MS, SystemClock.elapsedRealtime())
                        if (pixels.size == w * h) {
                            onFrame(CapturedFrame(pixels, w, h, ts))
                        }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(ACTION_STATE)
            addAction(ACTION_FRAME)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.registerReceiver(rx, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            app.registerReceiver(rx, filter)
        }
    }

    fun sendStateToMain(context: Context, running: Boolean) {
        remoteRunning = running
        runCatching {
            context.applicationContext.sendBroadcast(
                Intent(ACTION_STATE).setPackage(context.packageName).putExtra(EXTRA_RUNNING, running),
            )
        }
    }

    fun sendFrameToMain(context: Context, frame: CapturedFrame) {
        runCatching {
            context.applicationContext.sendBroadcast(
                Intent(ACTION_FRAME)
                    .setPackage(context.packageName)
                    .putExtra(EXTRA_PIXELS, frame.pixels)
                    .putExtra(EXTRA_WIDTH, frame.width)
                    .putExtra(EXTRA_HEIGHT, frame.height)
                    .putExtra(EXTRA_TS_MS, frame.timestampMs),
            )
        }
    }

    internal fun recordConfigIfChanged(paused: Boolean?, slowPollMode: Boolean?, targetFps: Int?): Boolean {
        val changed = (paused != null && paused != lastSentPaused) ||
            (slowPollMode != null && slowPollMode != lastSentSlowPoll) ||
            (targetFps != null && targetFps != lastSentFps)
        if (!changed) return false
        paused?.let { lastSentPaused = it }
        slowPollMode?.let { lastSentSlowPoll = it }
        targetFps?.let { lastSentFps = it }
        return true
    }

    private fun resetSentConfig() {
        lastSentPaused = null
        lastSentSlowPoll = null
        lastSentFps = null
    }

    fun sendConfig(context: Context, paused: Boolean? = null, slowPollMode: Boolean? = null, targetFps: Int? = null) {
        if (!recordConfigIfChanged(paused, slowPollMode, targetFps)) return
        val intent = Intent(ACTION_CONTROL).setPackage(context.packageName).putExtra(EXTRA_OP, OP_SET_CONFIG)
        paused?.let { intent.putExtra(EXTRA_PAUSED, it) }
        slowPollMode?.let { intent.putExtra(EXTRA_SLOW_POLL, it) }
        targetFps?.let { intent.putExtra(EXTRA_FPS, it) }
        runCatching { context.applicationContext.sendBroadcast(intent) }
    }

    fun sendPauseInteraction(context: Context, durationMs: Long = 1_500L) {
        if (!remoteRunning) return
        val intent = Intent(ACTION_CONTROL)
            .setPackage(context.packageName)
            .putExtra(EXTRA_OP, OP_PAUSE_INTERACTION)
            .putExtra(EXTRA_DURATION_MS, durationMs)
        runCatching { context.applicationContext.sendBroadcast(intent) }
    }

    fun registerControlReceiver(context: Context): BroadcastReceiver {
        val rx = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != ACTION_CONTROL) return
                when (intent.getStringExtra(EXTRA_OP)) {
                    OP_SET_CONFIG -> {
                        if (intent.hasExtra(EXTRA_PAUSED)) ScreenCaptureService.paused = intent.getBooleanExtra(EXTRA_PAUSED, false)
                        if (intent.hasExtra(EXTRA_SLOW_POLL)) ScreenCaptureService.slowPollMode = intent.getBooleanExtra(EXTRA_SLOW_POLL, false)
                        if (intent.hasExtra(EXTRA_FPS)) ScreenCaptureService.targetFps = intent.getIntExtra(EXTRA_FPS, 3)
                    }
                    OP_PAUSE_INTERACTION -> {
                        ScreenCaptureService.pauseForInteraction(intent.getLongExtra(EXTRA_DURATION_MS, 1_500L))
                    }
                }
            }
        }
        val filter = IntentFilter(ACTION_CONTROL)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.applicationContext.registerReceiver(rx, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.applicationContext.registerReceiver(rx, filter)
        }
        return rx
    }

    fun markStopped() {
        remoteRunning = false
        resetSentConfig()
    }

    fun resetForTests() {
        remoteRunning = false
        resetSentConfig()
    }
}
