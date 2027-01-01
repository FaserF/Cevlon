// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.eyecare

import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import de.faserf.hamqtt.LoopbackAdbClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Shizuku -> Root -> Loopback ADB shell runner for Tier-2 hardware `SurfaceFlinger` color matrix
 * on Android TV. Never executes on the main thread and verifies Binder parcel return codes.
 */
internal object EyeCarePrivilegedShell {
    @Volatile
    private var cachedAdbClient: LoopbackAdbClient? = null
    @Volatile
    private var cachedAdbKeyPath: String = ""

    private fun adbClientFor(context: Context): LoopbackAdbClient {
        val dir = File(context.applicationContext.filesDir, "adb_keys")
        val path = dir.absolutePath
        cachedAdbClient?.takeIf { cachedAdbKeyPath == path }?.let { return it }
        return synchronized(this) {
            cachedAdbClient?.takeIf { cachedAdbKeyPath == path } ?: LoopbackAdbClient(dir).also {
                cachedAdbClient = it
                cachedAdbKeyPath = path
            }
        }
    }

    internal fun isCommandOutputSuccess(command: String, exitCode: Int, stdout: String): Boolean {
        if (exitCode != 0) return false
        if (command.contains("service call SurfaceFlinger", ignoreCase = true)) {
            val lower = stdout.lowercase()
            if (lower.contains("error") || lower.contains("exception") || lower.contains("permission") || lower.contains("denied")) {
                return false
            }
            return stdout.contains("Result: Parcel(00000000")
        }
        return true
    }

    private fun runProcessAndVerify(process: Process, command: String): Boolean = runCatching {
        val finished = process.waitFor(2_500L, TimeUnit.MILLISECONDS)
        if (!finished) {
            process.destroyForcibly()
            return@runCatching false
        }
        val stdout = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        isCommandOutputSuccess(command, process.exitValue(), stdout)
    }.getOrDefault(false)

    fun execute(
        context: Context,
        isTv: Boolean,
        localAdbEnabled: Boolean,
        adbHost: String,
        adbPort: Int,
        command: String,
    ): Boolean {
        if (!isTv || Looper.myLooper() == Looper.getMainLooper()) return false
        val shizukuOk = runCatching {
            val cls = Class.forName("rikka.shizuku.Shizuku")
            val ping = cls.getMethod("pingBinder").invoke(null) as? Boolean ?: false
            if (!ping) return@runCatching false
            val perm = cls.getMethod("checkSelfPermission").invoke(null) as? Int ?: -1
            if (perm != PackageManager.PERMISSION_GRANTED) return@runCatching false
            val newProc = cls.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
            newProc.isAccessible = true
            val proc = newProc.invoke(null, arrayOf("sh", "-c", command), null, null) as? Process ?: return@runCatching false
            runProcessAndVerify(proc, command)
        }.getOrDefault(false)
        if (shizukuOk) return true
        val suOk = runCatching {
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", command))
            runProcessAndVerify(proc, command)
        }.getOrDefault(false)
        if (suOk) return true
        if (!localAdbEnabled) return false
        return runCatching {
            val client = adbClientFor(context)
            val result = runBlocking(Dispatchers.IO) {
                withTimeoutOrNull(2_500L) { client.shell(command, adbHost, adbPort) }
            } ?: return@runCatching false
            result.fold(
                onSuccess = { out -> isCommandOutputSuccess(command, 0, out) },
                onFailure = { false },
            )
        }.getOrDefault(false)
    }
}
