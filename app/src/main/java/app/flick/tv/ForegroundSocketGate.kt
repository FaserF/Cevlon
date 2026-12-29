// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.app.Activity
import android.app.Application
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Gates non-essential WebSockets (`HaEventStream`, `HaRemoteSettingsWsClient`, `FlickBridgeClient`,
 * and fallback `ServerHandoffClient` WS) to foreground sessions only.
 * Waits [backgroundGraceMs] (default 15s) after the last Activity stops before disconnecting,
 * and cancels the timer / reconnects immediately when any Activity starts again.
 */
class ForegroundSocketGate(
    private val scope: CoroutineScope,
    private val backgroundGraceMs: Long = DEFAULT_GRACE_MS,
    private val onEnterForeground: () -> Unit,
    private val onEnterBackground: () -> Unit,
) : Application.ActivityLifecycleCallbacks {
    private val startedActivities = AtomicInteger(0)
    @Volatile private var pendingBackgroundJob: Job? = null
    @Volatile private var isInBackground: Boolean = false

    fun register(app: Application) {
        app.registerActivityLifecycleCallbacks(this)
    }

    fun unregister(app: Application) {
        app.unregisterActivityLifecycleCallbacks(this)
        pendingBackgroundJob?.cancel()
        pendingBackgroundJob = null
    }

    /** Exposed for deterministic JVM unit tests. */
    internal fun dispatchActivityStarted() {
        val count = startedActivities.incrementAndGet()
        if (count == 1) {
            pendingBackgroundJob?.cancel()
            pendingBackgroundJob = null
            if (isInBackground) {
                isInBackground = false
                onEnterForeground()
            }
        }
    }

    /** Exposed for deterministic JVM unit tests. */
    internal fun dispatchActivityStopped() {
        val count = startedActivities.decrementAndGet().coerceAtLeast(0)
        if (count == 0) {
            pendingBackgroundJob?.cancel()
            pendingBackgroundJob = scope.launch {
                delay(backgroundGraceMs)
                if (startedActivities.get() == 0 && !isInBackground) {
                    isInBackground = true
                    onEnterBackground()
                }
            }
        }
    }

    override fun onActivityStarted(activity: Activity) = dispatchActivityStarted()
    override fun onActivityStopped(activity: Activity) = dispatchActivityStopped()
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    companion object {
        const val DEFAULT_GRACE_MS = 15_000L
    }
}
