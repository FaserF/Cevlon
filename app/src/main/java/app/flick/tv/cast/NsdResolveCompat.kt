// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import de.faserf.common.FaserfLogger
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal data class ResolvedNsdService(
    val serviceName: String,
    val host: String,
    val port: Int,
    val attributes: Map<String, ByteArray>,
)

/**
 * Resolves [NsdServiceInfo] using API 34+ `registerServiceInfoCallback` (preferring IPv4
 * non-loopback addresses) and falls back to deprecated `resolveService` on API < 34.
 * Always calls [onFinished] at most once (with a safety timeout) so [NsdResolveQueue] never stalls.
 */
internal object NsdResolveCompat {
    private const val TAG = "NsdResolveCompat"
    private const val RESOLVE_TIMEOUT_MS = 6_000L
    private val mainHandler = Handler(Looper.getMainLooper())
    private val callbackExecutor: Executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "nsd-resolve-compat").apply { isDaemon = true }
    }

    internal fun sanitizeAttributes(raw: Map<String?, ByteArray?>?): Map<String, ByteArray> {
        if (raw.isNullOrEmpty()) return emptyMap()
        return buildMap(raw.size) {
            for ((key, value) in raw) {
                if (key != null && value != null) {
                    put(key, value)
                }
            }
        }
    }

    fun pickPreferredHostAddress(addresses: List<InetAddress>): String? {
        val usable = addresses.filter { !it.isLoopbackAddress && !it.isAnyLocalAddress }
        val ipv4 = usable.firstOrNull { it is Inet4Address && !it.isLinkLocalAddress }
            ?: usable.firstOrNull { it is Inet4Address }
        val chosen = ipv4 ?: usable.firstOrNull { !it.isLinkLocalAddress } ?: usable.firstOrNull()
        return chosen?.hostAddress?.substringBefore('%')
    }

    fun resolve(
        manager: NsdManager,
        serviceInfo: NsdServiceInfo,
        onResolved: (ResolvedNsdService) -> Unit,
        onFailed: (serviceName: String, errorCode: Int) -> Unit,
        onFinished: (serviceName: String) -> Unit,
    ): Boolean {
        val fallbackName = serviceInfo.serviceName.orEmpty()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            resolveApi34(manager, serviceInfo, fallbackName, onResolved, onFailed, onFinished)
        } else {
            resolveLegacy(manager, serviceInfo, fallbackName, onResolved, onFailed, onFinished)
        }
    }

    private fun resolveApi34(
        manager: NsdManager,
        serviceInfo: NsdServiceInfo,
        fallbackName: String,
        onResolved: (ResolvedNsdService) -> Unit,
        onFailed: (String, Int) -> Unit,
        onFinished: (String) -> Unit,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        val done = AtomicBoolean(false)
        lateinit var callback: NsdManager.ServiceInfoCallback
        val timeoutRunnable = Runnable {
            if (done.compareAndSet(false, true)) {
                runCatching { manager.unregisterServiceInfoCallback(callback) }
                onFailed(fallbackName, -1)
                onFinished(fallbackName)
            }
        }
        callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                if (done.compareAndSet(false, true)) {
                    mainHandler.removeCallbacks(timeoutRunnable)
                    onFailed(fallbackName, errorCode)
                    onFinished(fallbackName)
                }
            }

            override fun onServiceUpdated(info: NsdServiceInfo) {
                val host = pickPreferredHostAddress(info.hostAddresses) ?: return
                if (!done.compareAndSet(false, true)) return
                mainHandler.removeCallbacks(timeoutRunnable)
                val name = info.serviceName.orEmpty().ifBlank { fallbackName }
                runCatching { manager.unregisterServiceInfoCallback(callback) }
                try {
                    runCatching {
                        onResolved(ResolvedNsdService(name, host, info.port, sanitizeAttributes(info.attributes)))
                    }.onFailure { err ->
                        FaserfLogger.w(TAG, "onResolved failed for $name: ${err.message}", err)
                    }
                } finally {
                    onFinished(name)
                }
            }

            override fun onServiceLost() {
                if (done.compareAndSet(false, true)) {
                    mainHandler.removeCallbacks(timeoutRunnable)
                    runCatching { manager.unregisterServiceInfoCallback(callback) }
                    onFailed(fallbackName, -2)
                    onFinished(fallbackName)
                }
            }

            override fun onServiceInfoCallbackUnregistered() = Unit
        }
        return runCatching {
            mainHandler.postDelayed(timeoutRunnable, RESOLVE_TIMEOUT_MS)
            manager.registerServiceInfoCallback(serviceInfo, callbackExecutor, callback)
            true
        }.onFailure { err ->
            mainHandler.removeCallbacks(timeoutRunnable)
            if (done.compareAndSet(false, true)) {
                FaserfLogger.d(TAG, "registerServiceInfoCallback failed: ${err.message}")
            }
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    private fun resolveLegacy(
        manager: NsdManager,
        serviceInfo: NsdServiceInfo,
        fallbackName: String,
        onResolved: (ResolvedNsdService) -> Unit,
        onFailed: (String, Int) -> Unit,
        onFinished: (String) -> Unit,
    ): Boolean {
        val done = AtomicBoolean(false)
        val timeoutRunnable = Runnable {
            if (done.compareAndSet(false, true)) {
                onFailed(fallbackName, -1)
                onFinished(fallbackName)
            }
        }
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                if (!done.compareAndSet(false, true)) return
                mainHandler.removeCallbacks(timeoutRunnable)
                val name = info.serviceName.orEmpty().ifBlank { fallbackName }
                onFailed(name, errorCode)
                onFinished(name)
            }

            override fun onServiceResolved(info: NsdServiceInfo) {
                if (!done.compareAndSet(false, true)) return
                mainHandler.removeCallbacks(timeoutRunnable)
                val name = info.serviceName.orEmpty().ifBlank { fallbackName }
                try {
                    val host = info.host?.hostAddress ?: return
                    runCatching {
                        onResolved(ResolvedNsdService(name, host, info.port, sanitizeAttributes(info.attributes)))
                    }.onFailure { err ->
                        FaserfLogger.w(TAG, "onResolved failed for $name: ${err.message}", err)
                    }
                } finally {
                    onFinished(name)
                }
            }
        }
        return runCatching {
            mainHandler.postDelayed(timeoutRunnable, RESOLVE_TIMEOUT_MS)
            manager.resolveService(serviceInfo, listener)
            true
        }.onFailure { err ->
            mainHandler.removeCallbacks(timeoutRunnable)
            if (done.compareAndSet(false, true)) {
                FaserfLogger.w(TAG, "resolveService failed: ${err.message}", err)
            }
        }.getOrDefault(false)
    }
}
