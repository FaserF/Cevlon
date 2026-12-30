// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

internal sealed interface SignatureCheckResult {
    data object NotInstalled : SignatureCheckResult
    data object Compatible : SignatureCheckResult
    data object SkippedSplitBundle : SignatureCheckResult
    data object Unreadable : SignatureCheckResult
    data class Mismatch(val packageName: String) : SignatureCheckResult
}

/**
 * Verifies that a downloaded APK's signing certificate matches (or shares rotation history with)
 * the currently installed package before attempting installation.
 */
internal object FleetApkSignatureVerifier {
    private val SPLIT_EXTENSIONS = setOf("apkm", "xapk", "apks")

    fun verify(context: Context, apkFile: File, expectedPackageName: String = ""): SignatureCheckResult {
        if (apkFile.extension.lowercase() in SPLIT_EXTENSIONS) {
            return SignatureCheckResult.SkippedSplitBundle
        }
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        val candidate = runCatching { pm.getPackageArchiveInfo(apkFile.path, flags) }.getOrNull()
            ?: return SignatureCheckResult.Unreadable
        val targetPkg = expectedPackageName.ifBlank { candidate.packageName.orEmpty() }
        if (targetPkg.isBlank()) return SignatureCheckResult.Unreadable
        val installed = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(targetPkg, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(targetPkg, flags)
            }
        }.getOrElse { err ->
            if (err is PackageManager.NameNotFoundException) return SignatureCheckResult.NotInstalled
            return SignatureCheckResult.Unreadable
        }
        return if (areSignersCompatible(installed, candidate)) {
            SignatureCheckResult.Compatible
        } else {
            SignatureCheckResult.Mismatch(targetPkg)
        }
    }

    private fun areSignersCompatible(installed: PackageInfo, candidate: PackageInfo): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val mine = installed.signingInfo ?: return false
            val theirs = candidate.signingInfo ?: return false
            return acceptsSigners(
                installed = mine.apkContentsSigners.orEmpty().map { sha256Hex(it.toByteArray()) }.toSet(),
                candidate = theirs.apkContentsSigners.orEmpty().map { sha256Hex(it.toByteArray()) }.toSet(),
                history = theirs.signingCertificateHistory.orEmpty().map { sha256Hex(it.toByteArray()) }.toSet(),
                installedHistory = mine.signingCertificateHistory.orEmpty().map { sha256Hex(it.toByteArray()) }.toSet(),
                installedMultiple = mine.hasMultipleSigners(),
                candidateMultiple = theirs.hasMultipleSigners(),
            )
        }
        @Suppress("DEPRECATION")
        val mine = installed.signatures.orEmpty().map { sha256Hex(it.toByteArray()) }.toSet()
        @Suppress("DEPRECATION")
        val theirs = candidate.signatures.orEmpty().map { sha256Hex(it.toByteArray()) }.toSet()
        return mine.isNotEmpty() && mine == theirs
    }

    internal fun acceptsSigners(
        installed: Set<String>,
        candidate: Set<String>,
        history: Set<String>,
        installedHistory: Set<String> = emptySet(),
        installedMultiple: Boolean = false,
        candidateMultiple: Boolean = false,
    ): Boolean {
        if (installed.isEmpty() || candidate.isEmpty()) return false
        if (installedMultiple || candidateMultiple) {
            return installedMultiple && candidateMultiple && installed == candidate
        }
        if (installed.size != 1 || candidate.size != 1) return false
        val mine = installed.single()
        val theirs = candidate.single()
        return mine == theirs ||
            (mine in history && theirs in history) ||
            (theirs in installedHistory && mine in installedHistory)
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
