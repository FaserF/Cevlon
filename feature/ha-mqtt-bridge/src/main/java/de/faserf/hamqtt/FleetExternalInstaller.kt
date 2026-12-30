// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/**
 * Hands off a downloaded APK to Android's external installer chooser via [FileProvider]
 * so tools like InstallerX Revived or the system Package Installer can handle installation.
 */
internal object FleetExternalInstaller {
    private const val APK_MIME = "application/vnd.android.package-archive"
    private const val STALE_APK_TTL_MS = 24L * 60L * 60L * 1000L

    fun launchChooser(context: Context, apkFile: File, title: String = "Install APK"): Result<Unit> = runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(viewIntent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(chooser)
    }

    fun pruneStaleFiles(dir: File, keepName: String = "", nowMs: Long = System.currentTimeMillis()) {
        if (!dir.exists()) return
        dir.listFiles()?.forEach { f ->
            if (f.name == keepName) return@forEach
            val ageMs = nowMs - f.lastModified()
            if (f.isFile && ageMs > STALE_APK_TTL_MS) {
                f.delete()
            }
        }
    }
}
