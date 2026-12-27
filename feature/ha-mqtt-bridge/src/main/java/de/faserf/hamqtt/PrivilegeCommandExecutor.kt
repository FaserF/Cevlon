// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.content.pm.PackageManager
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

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
    private val SHIZUKU_PACKAGES = listOf("moe.shizuku.privileged.api", "moe.shizuku.manager")
    private val SU_PATHS = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/vendor/bin/su",
        "/su/bin/su",
        "/data/adb/ksu/bin/su",
        "/data/adb/ap/bin/su",
        "/magisk/.core/bin/su",
    )

    fun inspectShizukuStatus(context: Context): ShizukuBridgeStatus {
        val binderAlive = runCatching {
            val shizukuCls = Class.forName("rikka.shizuku.Shizuku")
            shizukuCls.getMethod("pingBinder").invoke(null) as? Boolean ?: false
        }.getOrDefault(false)
        if (binderAlive) {
            val granted = runCatching {
                val shizukuCls = Class.forName("rikka.shizuku.Shizuku")
                (shizukuCls.getMethod("checkSelfPermission").invoke(null) as? Int) == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            return if (granted) ShizukuBridgeStatus.GRANTED else ShizukuBridgeStatus.NEEDS_PERMISSION
        }
        val installed = SHIZUKU_PACKAGES.any { pkg ->
            runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
        }
        return if (installed) ShizukuBridgeStatus.INSTALLED_NOT_RUNNING else ShizukuBridgeStatus.NOT_INSTALLED
    }

    fun isShizukuAvailable(context: Context): Boolean =
        inspectShizukuStatus(context) == ShizukuBridgeStatus.GRANTED

    /** Requests Shizuku binder permission in-app when Shizuku service is running. Returns `true` if dialog was triggered. */
    fun requestShizukuPermission(requestCode: Int = 7101, onResult: ((Boolean) -> Unit)? = null): Boolean = runCatching {
        val shizukuCls = Class.forName("rikka.shizuku.Shizuku")
        val pingOk = shizukuCls.getMethod("pingBinder").invoke(null) as? Boolean ?: false
        if (!pingOk) return false
        val listenerCls = Class.forName("rikka.shizuku.Shizuku\$OnRequestPermissionResultListener")
        if (onResult != null) {
            lateinit var proxy: Any
            proxy = java.lang.reflect.Proxy.newProxyInstance(
                listenerCls.classLoader,
                arrayOf(listenerCls),
            ) { _, method, args ->
                if (method.name == "onRequestPermissionResult" && args != null && args.size >= 2) {
                    val code = args[0] as? Int ?: -1
                    val grantRes = args[1] as? Int ?: PackageManager.PERMISSION_DENIED
                    if (code == requestCode) {
                        runCatching {
                            shizukuCls.getMethod("removeRequestPermissionResultListener", listenerCls).invoke(null, proxy)
                        }
                        onResult(grantRes == PackageManager.PERMISSION_GRANTED)
                    }
                }
                null
            }
            shizukuCls.getMethod("addRequestPermissionResultListener", listenerCls).invoke(null, proxy)
        }
        shizukuCls.getMethod("requestPermission", Int::class.javaPrimitiveType).invoke(null, requestCode)
        true
    }.getOrElse { err ->
        FaserfLogger.w(TAG, "requestShizukuPermission failed: ${err.message}", err)
        false
    }

    fun isRootAvailable(): Boolean = runCatching {
        if (SU_PATHS.any { File(it).exists() }) return true
        val pathEnv = System.getenv("PATH").orEmpty()
        pathEnv.split(File.pathSeparator).any { dir ->
            dir.isNotBlank() && File(dir, "su").exists()
        }
    }.getOrDefault(false)

    /** Actively invokes `su -c id` on IO thread to trigger Magisk/KernelSU/APatch Superuser prompt. */
    suspend fun requestRootAccess(): Boolean = withContext(Dispatchers.IO) {
        if (!isRootAvailable()) return@withContext false
        runCatching {
            val proc = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val exit = proc.waitFor()
            exit == 0 && out.contains("uid=0")
        }.getOrDefault(false)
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

    private fun runShizuku(context: Context, command: String): Result<String> = runCatching {
        if (!isShizukuAvailable(context)) error("Shizuku unavailable or permission denied")
        val shizukuCls = Class.forName("rikka.shizuku.Shizuku")
        val method = shizukuCls.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        ).apply { isAccessible = true }
        val proc = method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
        val out = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val err = proc.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val exit = proc.waitFor()
        if (exit != 0) error(err.ifBlank { "Shizuku exit $exit" })
        out.trim()
    }

    private suspend fun runAdb(adb: LoopbackAdbClient?, command: String, host: String, port: Int): Result<String> {
        if (adb == null) return Result.failure(IllegalStateException("Loopback ADB client unavailable"))
        return adb.shell(command, host, port)
    }

    private fun runRoot(command: String): Result<String> = runCatching {
        if (!isRootAvailable()) error("su binary not found")
        val proc = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val exit = proc.waitFor()
        if (exit != 0) error(out.ifBlank { "su exit $exit" })
        out.trim()
    }
}
