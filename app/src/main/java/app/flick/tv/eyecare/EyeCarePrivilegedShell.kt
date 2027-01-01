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

    private const val MAX_OUTPUT_BYTES = 64 * 1024

    private fun readBounded(stream: java.io.InputStream): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        while (true) {
            val n = stream.read(buf)
            if (n <= 0) break
            val keep = minOf(n, MAX_OUTPUT_BYTES - total)
            if (keep > 0) {
                out.write(buf, 0, keep)
                total += keep
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun runProcessAndVerify(process: Process, command: String): Boolean {
        val stdoutRef = java.util.concurrent.atomic.AtomicReference("")
        val stdoutThread = Thread({
            stdoutRef.set(runCatching { process.inputStream.use(::readBounded) }.getOrDefault(""))
        }, "eyecare-sh-out").apply { isDaemon = true; start() }
        val stderrThread = Thread({
            runCatching { process.errorStream.use(::readBounded) }
        }, "eyecare-sh-err").apply { isDaemon = true; start() }
        return try {
            val finished = process.waitFor(2_500L, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                runCatching { process.inputStream.close() }
                runCatching { process.errorStream.close() }
                return false
            }
            stdoutThread.join(250L)
            stderrThread.join(100L)
            isCommandOutputSuccess(command, process.exitValue(), stdoutRef.get())
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            process.destroyForcibly()
            runCatching { process.inputStream.close() }
            runCatching { process.errorStream.close() }
            false
        } catch (_: RuntimeException) {
            process.destroyForcibly()
            false
        }
    }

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
            val proc = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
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
