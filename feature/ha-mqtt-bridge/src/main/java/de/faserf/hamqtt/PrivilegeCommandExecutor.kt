// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.content.pm.PackageManager
import de.faserf.automation.PrivilegeAutoDetector
import de.faserf.automation.ShizukuDetectionStatus
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

enum class PrivilegeMode {
    AUTO,
    SHIZUKU,
    ADB,
    ROOT,
}

enum class ShizukuBridgeStatus {
    GRANTED,
    NEEDS_PERMISSION,
    INSTALLED_NOT_RUNNING,
    NOT_INSTALLED,
}

data class PrivilegeResult(
    val succeeded: Boolean,
    val output: String,
    val usedMode: PrivilegeMode,
)

/**
 * Unified elevated shell command executor with automatic fallback cascade:
 * **Shizuku -> Loopback ADB -> Root (`su -c`)**.
 */
object PrivilegeCommandExecutor {
    private const val TAG = "PrivilegeExec"

    fun inspectShizukuStatus(context: Context): ShizukuBridgeStatus =
        when (PrivilegeAutoDetector.detectShizukuStatus(context)) {
            ShizukuDetectionStatus.GRANTED -> ShizukuBridgeStatus.GRANTED
            ShizukuDetectionStatus.NEEDS_PERMISSION -> ShizukuBridgeStatus.NEEDS_PERMISSION
            ShizukuDetectionStatus.INSTALLED_NOT_RUNNING -> ShizukuBridgeStatus.INSTALLED_NOT_RUNNING
            ShizukuDetectionStatus.NOT_INSTALLED -> ShizukuBridgeStatus.NOT_INSTALLED
        }

    fun isShizukuAvailable(context: Context): Boolean =
        inspectShizukuStatus(context) == ShizukuBridgeStatus.GRANTED

    /** Subscribes to Shizuku binder received/dead events and returns an unregister callback. */
    fun registerBinderListeners(onChange: () -> Unit): () -> Unit {
        val received = Shizuku.OnBinderReceivedListener { onChange() }
        val dead = Shizuku.OnBinderDeadListener { onChange() }
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(received)
            Shizuku.addBinderDeadListener(dead)
        }.onFailure { err ->
            FaserfLogger.w(TAG, "registerBinderListeners failed: ${err.message}", err)
        }
        return {
            runCatching { Shizuku.removeBinderReceivedListener(received) }
                .onFailure { err -> FaserfLogger.w(TAG, "removeBinderReceivedListener failed: ${err.message}", err) }
            runCatching { Shizuku.removeBinderDeadListener(dead) }
                .onFailure { err -> FaserfLogger.w(TAG, "removeBinderDeadListener failed: ${err.message}", err) }
        }
    }

    /** Requests Shizuku binder permission in-app when Shizuku service is running. Returns `true` if dialog was triggered. */
    fun requestShizukuPermission(requestCode: Int = 7101, onResult: ((Boolean) -> Unit)? = null): Boolean = runCatching {
        if (!Shizuku.pingBinder() || Shizuku.isPreV11()) return false
        if (onResult != null) {
            lateinit var listener: Shizuku.OnRequestPermissionResultListener
            listener = Shizuku.OnRequestPermissionResultListener { code, grantRes ->
                if (code == requestCode) {
                    runCatching { Shizuku.removeRequestPermissionResultListener(listener) }
                        .onFailure { err -> FaserfLogger.w(TAG, "removeRequestPermissionResultListener failed: ${err.message}", err) }
                    onResult(grantRes == PackageManager.PERMISSION_GRANTED)
                }
            }
            Shizuku.addRequestPermissionResultListener(listener)
        }
        Shizuku.requestPermission(requestCode)
        true
    }.getOrElse { err ->
        FaserfLogger.w(TAG, "requestShizukuPermission failed: ${err.message}", err)
        false
    }

    fun isRootAvailable(): Boolean = PrivilegeAutoDetector.isRootAvailable()

    /** Actively invokes `su -c id` on IO thread to trigger Magisk/KernelSU/APatch Superuser prompt. */
    suspend fun requestRootAccess(): Boolean = withContext(Dispatchers.IO) {
        if (!isRootAvailable()) return@withContext false
        PrivilegeAutoDetector.runRootCommand("id")
            .map { it.contains("uid=0") }
            .getOrDefault(false)
    }

    suspend fun execute(
        context: Context,
        command: String,
        preferredMode: PrivilegeMode = PrivilegeMode.AUTO,
        adbClient: LoopbackAdbClient? = null,
        adbHost: String = "127.0.0.1",
        adbPort: Int = 5555,
    ): PrivilegeResult = withContext(Dispatchers.IO) {
        val order = when (preferredMode) {
            PrivilegeMode.AUTO -> listOf(PrivilegeMode.SHIZUKU, PrivilegeMode.ADB, PrivilegeMode.ROOT)
            else -> listOf(preferredMode)
        }
        var lastError = "No privileged backend available"
        for (mode in order) {
            val res = when (mode) {
                PrivilegeMode.SHIZUKU -> runShizuku(context, command)
                PrivilegeMode.ADB -> runAdb(adbClient, command, adbHost, adbPort)
                PrivilegeMode.ROOT -> runRoot(command)
                PrivilegeMode.AUTO -> Result.failure(IllegalStateException("Unexpected AUTO"))
            }
            if (res.isSuccess) {
                FaserfLogger.i(TAG, "Executed via $mode: ${command.take(80)}")
                return@withContext PrivilegeResult(true, res.getOrDefault(""), mode)
            }
            lastError = res.exceptionOrNull()?.message ?: lastError
        }
        FaserfLogger.w(TAG, "Command failed across $order: $lastError")
        PrivilegeResult(false, lastError, preferredMode)
    }

    private fun runShizuku(context: Context, command: String): Result<String> {
        if (!isShizukuAvailable(context)) {
            return Result.failure(IllegalStateException("Shizuku unavailable or permission denied"))
        }
        return PrivilegeAutoDetector.runShizukuCommand(command)
    }

    private suspend fun runAdb(adb: LoopbackAdbClient?, command: String, host: String, port: Int): Result<String> {
        if (adb == null) return Result.failure(IllegalStateException("Loopback ADB client unavailable"))
        return adb.shell(command, host, port)
    }

    private fun runRoot(command: String): Result<String> = PrivilegeAutoDetector.runRootCommand(command)
}
