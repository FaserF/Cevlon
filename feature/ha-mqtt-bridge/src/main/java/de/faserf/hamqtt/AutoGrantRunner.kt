// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import android.content.Context
import android.os.Build
import de.faserf.automation.AutomationPermissionId
import de.faserf.automation.PermissionCapabilityDetector
import de.faserf.automation.PrivilegeAutoDetector
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Result of executing a targeted Auto-Grant batch with backend metadata and failure summary.
 */
data class AutoGrantReport(
    val succeeded: Int,
    val total: Int,
    val backendUsed: String,
    val failureSummary: String = "",
)

/**
 * Prevents `MainActivity.onNewIntent(CATEGORY_HOME)` from dismissing Setup / AppUpdated /
 * Permission Health modals while an Auto-Grant batch is actively executing.
 */
object AutoGrantSessionGuard {
    private const val SETTLE_MS = 1_500L
    private val active = AtomicBoolean(false)
    private val settleUntilMs = AtomicLong(0L)

    fun enter() {
        active.set(true)
        settleUntilMs.set(System.currentTimeMillis() + SETTLE_MS)
    }

    fun exit() {
        settleUntilMs.set(System.currentTimeMillis() + SETTLE_MS)
        active.set(false)
    }

    fun isProtected(): Boolean = active.get() || System.currentTimeMillis() < settleUntilMs.get()
}

/**
 * Runs targeted Auto-Grant commands strictly for currently missing permissions, with a fast
 * single-shot backend probe so unavailable devices fail immediately with a clear reason instead
 * of retrying 25+ commands serially.
 */
object AutoGrantRunner {
    private const val TAG = "AutoGrantRunner"

    suspend fun probeLoopbackAdb(
        host: String = "127.0.0.1",
        port: Int = 5555,
        timeoutMs: Int = 350,
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host.ifBlank { "127.0.0.1" }, port.takeIf { it > 0 } ?: 5555), timeoutMs)
            }
            true
        }.getOrDefault(false)
    }

    suspend fun runMissing(
        context: Context,
        missingIds: Set<AutomationPermissionId>,
        isTv: Boolean,
        adbClient: LoopbackAdbClient?,
        adbHost: String = "127.0.0.1",
        adbPort: Int = 5555,
    ): AutoGrantReport = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val host = adbHost.ifBlank { "127.0.0.1" }
        val port = adbPort.takeIf { it > 0 } ?: 5555
        val priv = PrivilegeAutoDetector.detect(appCtx)
        val homeCmds = if (isTv && AutomationPermissionId.DEFAULT_HOME in missingIds &&
            !DefaultHomePersistence.isHomeRoleOrDefaultHeld(appCtx)
        ) {
            DefaultHomePersistence.resolveDefaultHomeCommands(appCtx.packageName)
        } else {
            emptyList()
        }
        val cmds = PermissionCapabilityDetector.buildTargetedAutoGrantCommands(
            missingIds = missingIds,
            packageName = appCtx.packageName,
            accessibilityServiceComponent = "${appCtx.packageName}/${LauncherAccessibilityService::class.java.name}",
            notificationListenerComponent = "${appCtx.packageName}/${LauncherNotificationListenerService::class.java.name}",
            apiLevel = Build.VERSION.SDK_INT,
            homeRoleCommands = homeCmds,
        )
        if (cmds.isEmpty()) {
            return@withContext AutoGrantReport(
                succeeded = 0,
                total = 0,
                backendUsed = priv.summaryLabel(),
                failureSummary = "No auto-grantable permissions missing",
            )
        }
        val adbReachable = adbClient != null && probeLoopbackAdb(host, port)
        if (!priv.shizukuReady && !priv.rootAvailable && !adbReachable) {
            val detail = adbClient?.lastError?.takeIf { it.isNotBlank() }
                ?: "No active Shizuku, Loopback ADB ($host:$port), or Root backend"
            return@withContext AutoGrantReport(
                succeeded = 0,
                total = cmds.size,
                backendUsed = priv.summaryLabel(),
                failureSummary = detail,
            )
        }

        AutoGrantSessionGuard.enter()
        var ok = 0
        var firstError = ""
        val usedModes = linkedSetOf<String>()
        try {
            for (cmd in cmds) {
                val res = runCatching {
                    PrivilegeCommandExecutor.execute(
                        context = appCtx,
                        command = cmd,
                        preferredMode = PrivilegeMode.AUTO,
                        adbClient = if (adbReachable) adbClient else null,
                        adbHost = host,
                        adbPort = port,
                    )
                }.onFailure { err ->
                    FaserfLogger.w(TAG, "Auto-grant command failed ($cmd): ${err.message}", err)
                }.getOrNull()
                if (res?.succeeded == true) {
                    ok++
                    usedModes.add(res.usedMode.name)
                } else if (firstError.isBlank()) {
                    firstError = res?.output?.takeIf { it.isNotBlank() } ?: "Command failed"
                }
            }
            if (isTv && DefaultHomePersistence.isHomeRoleOrDefaultHeld(appCtx)) {
                DefaultHomePersistence.markConfigured(appCtx, true)
            }
        } finally {
            AutoGrantSessionGuard.exit()
        }
        AutoGrantReport(
            succeeded = ok,
            total = cmds.size,
            backendUsed = usedModes.joinToString("+").ifBlank { priv.summaryLabel() },
            failureSummary = if (ok == 0) firstError else "",
        )
    }
}
