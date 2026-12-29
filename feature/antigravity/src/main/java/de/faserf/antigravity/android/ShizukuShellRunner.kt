// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.android

import de.faserf.automation.PrivilegeAutoDetector
import de.faserf.automation.ShizukuDetectionStatus
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Shizuku shell runner delegating to centralized [PrivilegeAutoDetector].
 * Returns `false` cleanly when Shizuku is unavailable, not running, or lacks permission.
 */
object ShizukuShellRunner {
    private const val TAG = "ShizukuShellRunner"

    fun isReady(): Boolean =
        PrivilegeAutoDetector.detectShizukuStatus(context = null) == ShizukuDetectionStatus.GRANTED

    suspend fun runCommands(commands: List<String>): Boolean = withContext(Dispatchers.IO) {
        if (commands.isEmpty() || !isReady()) return@withContext false
        for (cmd in commands) {
            val res = PrivilegeAutoDetector.runShizukuCommand(cmd)
            if (res.isFailure) {
                FaserfLogger.w(TAG, "Shizuku command failed: ${res.exceptionOrNull()?.message}", res.exceptionOrNull())
                return@withContext false
            }
        }
        true
    }
}
