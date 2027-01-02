// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.app.Activity
import android.app.Application
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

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
    private val stateLock = Any()
    private val startedActivityIds = ConcurrentHashMap.newKeySet<Int>()
    @Volatile private var pendingBackgroundJob: Job? = null
    @Volatile private var isInBackground: Boolean = false

    fun register(app: Application) {
        app.registerActivityLifecycleCallbacks(this)
    }

    fun unregister(app: Application) {
        app.unregisterActivityLifecycleCallbacks(this)
        synchronized(stateLock) {
            pendingBackgroundJob?.cancel()
            pendingBackgroundJob = null
            startedActivityIds.clear()
        }
    }

    /** Exposed for deterministic JVM unit tests. */
    internal fun dispatchActivityStarted(activityId: Int = 0) {
        val shouldEnterForeground = synchronized(stateLock) {
            val wasEmpty = startedActivityIds.isEmpty()
            startedActivityIds.add(activityId)
            if (wasEmpty) {
                pendingBackgroundJob?.cancel()
                pendingBackgroundJob = null
                if (isInBackground) {
                    isInBackground = false
                    true
                } else {
                    false
                }
            } else {
                false
            }
        }
        if (shouldEnterForeground) onEnterForeground()
    }

    /** Exposed for deterministic JVM unit tests. */
    internal fun dispatchActivityStopped(activityId: Int = 0) {
        synchronized(stateLock) {
            if (!startedActivityIds.remove(activityId)) return
            if (startedActivityIds.isEmpty()) {
                pendingBackgroundJob?.cancel()
                pendingBackgroundJob = scope.launch {
                    delay(backgroundGraceMs)
                    val shouldEnterBackground = synchronized(stateLock) {
                        if (startedActivityIds.isEmpty() && !isInBackground) {
                            isInBackground = true
                            true
                        } else {
                            false
                        }
                    }
                    if (shouldEnterBackground) onEnterBackground()
                }
            }
        }
    }

    override fun onActivityStarted(activity: Activity) = dispatchActivityStarted(System.identityHashCode(activity))
    override fun onActivityStopped(activity: Activity) = dispatchActivityStopped(System.identityHashCode(activity))
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    companion object {
        const val DEFAULT_GRACE_MS = 15_000L
    }
}
