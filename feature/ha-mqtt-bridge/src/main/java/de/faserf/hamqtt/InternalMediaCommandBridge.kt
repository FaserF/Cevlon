// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import java.util.concurrent.atomic.AtomicReference

typealias InternalMediaHandler = (action: String, positionMs: Long, deltaMs: Long, speed: Float) -> Boolean

/**
 * In-process bridge allowing remote transports (`TvCompanionMediaOps`, MQTT, Hub WS)
 * to control Cevlon's own internal Music, Video, and Cinema players directly without
 * requiring NotificationListenerService or loopback ADB permissions.
 */
object InternalMediaCommandBridge {
    private val defaultHandlerRef = AtomicReference<InternalMediaHandler?>(null)
    private val activePlayerRef = AtomicReference<Pair<Any, InternalMediaHandler>?>(null)

    fun register(handler: InternalMediaHandler) {
        defaultHandlerRef.set(handler)
    }

    fun unregister() {
        defaultHandlerRef.set(null)
    }

    fun registerActivePlayer(owner: Any, handler: InternalMediaHandler) {
        activePlayerRef.set(owner to handler)
    }

    fun unregisterActivePlayer(owner: Any) {
        val current = activePlayerRef.get() ?: return
        if (current.first === owner) {
            activePlayerRef.compareAndSet(current, null)
        }
    }

    fun dispatch(action: String, positionMs: Long = 0L, deltaMs: Long = 0L, speed: Float = 1.0f): Boolean {
        val normalized = action.trim().lowercase()
        activePlayerRef.get()?.second?.let { active ->
            val handled = runCatching { active(normalized, positionMs, deltaMs, speed) }.getOrDefault(false)
            if (handled) return true
        }
        val fallback = defaultHandlerRef.get() ?: return false
        return runCatching { fallback(normalized, positionMs, deltaMs, speed) }.getOrDefault(false)
    }
}
