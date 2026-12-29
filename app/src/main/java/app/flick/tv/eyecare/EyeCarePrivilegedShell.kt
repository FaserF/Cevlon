// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.eyecare

import android.content.pm.PackageManager

/**
 * Shizuku-first then Root shell runner for Tier-2 hardware `SurfaceFlinger` color matrix on TV.
 * Returns `false` safely when neither privilege backend is available.
 */
internal object EyeCarePrivilegedShell {
    fun execute(isTv: Boolean, command: String): Boolean {
        if (!isTv) return false
        val shizukuOk = runCatching {
            val cls = Class.forName("rikka.shizuku.Shizuku")
            val ping = cls.getMethod("pingBinder").invoke(null) as? Boolean ?: false
            if (!ping) return@runCatching false
            val perm = cls.getMethod("checkSelfPermission").invoke(null) as? Int ?: -1
            if (perm != PackageManager.PERMISSION_GRANTED) return@runCatching false
            val newProc = cls.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
            newProc.isAccessible = true
            val proc = newProc.invoke(null, arrayOf("sh", "-c", command), null, null) as? Process ?: return@runCatching false
            proc.waitFor() == 0
        }.getOrDefault(false)
        if (shizukuOk) return true
        return runCatching {
            Runtime.getRuntime().exec(arrayOf("su", "-c", command)).waitFor() == 0
        }.getOrDefault(false)
    }
}
