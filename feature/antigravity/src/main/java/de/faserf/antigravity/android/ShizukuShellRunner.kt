// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.android

import android.content.pm.PackageManager
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

/**
 * Shizuku shell runner (`rikka.shizuku.Shizuku.newProcess`).
 * Returns `false` cleanly when Shizuku is unavailable, not running, or lacks permission.
 */
object ShizukuShellRunner {
    private const val TAG = "ShizukuShellRunner"

    fun isReady(): Boolean = runCatching {
        if (!Shizuku.pingBinder() || Shizuku.isPreV11()) return@runCatching false
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    suspend fun runCommands(commands: List<String>): Boolean = withContext(Dispatchers.IO) {
        if (commands.isEmpty() || !isReady()) return@withContext false
        runCatching {
            val newProc = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java,
            ).apply { isAccessible = true }
            for (cmd in commands) {
                val proc = newProc.invoke(null, arrayOf("sh", "-c", cmd), null, null) as? Process
                    ?: return@withContext false
                val outThread = Thread { proc.inputStream.bufferedReader().use { it.readText() } }.apply { isDaemon = true; start() }
                val errThread = Thread { proc.errorStream.bufferedReader().use { it.readText() } }.apply { isDaemon = true; start() }
                val exit = proc.waitFor()
                outThread.join(2_000L)
                errThread.join(2_000L)
                if (exit != 0) {
                    FaserfLogger.w(TAG, "Shizuku command exited with $exit")
                    return@withContext false
                }
            }
            true
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Shizuku execution failed, falling back", err)
        }.getOrDefault(false)
    }
}
