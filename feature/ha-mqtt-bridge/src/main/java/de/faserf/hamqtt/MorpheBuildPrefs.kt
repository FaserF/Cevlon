// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import de.faserf.updater.MorpheCatalogApp
import de.faserf.updater.VersionPrecedence
import java.time.Instant

/**
 * Tracks installed Morphe build hashes and evaluates whether a catalog entry is newer,
 * catching BOTH version bumps AND same-version Morphe patch rebuilds (newer SHA-256 / timestamp).
 */
internal object MorpheBuildPrefs {
    private const val PREFS_NAME = "morphe_installed_builds"
    private const val TIMESTAMP_SKEW_MS = 120_000L

    fun getInstalledSha256(context: Context, packageName: String): String {
        if (packageName.isBlank()) return ""
        return runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString("sha_$packageName", "")
                .orEmpty()
        }.getOrDefault("")
    }

    fun recordInstalled(context: Context, packageName: String, sha256: String, signature: String = "") {
        if (packageName.isBlank()) return
        val cleanSha = sha256.trim().removePrefix("sha256:").lowercase()
        val cleanSig = signature.trim()
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .apply {
                    if (cleanSha.isNotBlank()) putString("sha_$packageName", cleanSha)
                    if (cleanSig.isNotBlank()) putString("sig_$packageName", cleanSig)
                    putLong("ts_$packageName", System.currentTimeMillis())
                }
                .apply()
        }
    }

    fun getInstalledSignature(context: Context, packageName: String): String {
        if (packageName.isBlank()) return ""
        return runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString("sig_$packageName", "")
                .orEmpty()
        }.getOrDefault("")
    }

    fun parseIsoEpochMs(raw: String): Long? =
        raw.trim().takeIf { it.isNotBlank() }?.let { s ->
            runCatching { Instant.parse(s).toEpochMilli() }.getOrNull()
        }

    /**
     * Returns `(isNewer, isPatchRebuild)` comparing [catalogApp] against the installed package.
     * - Version bump: `versionCode > installedVersionCode` OR `VersionPrecedence.isNewer(...)`.
     * - Same-version Morphe patch rebuild: versions equal, AND either recorded SHA-256/signature differs
     *   OR catalog `updatedAt` is strictly newer than the package's `lastUpdateTimeMs + 2m`.
     */
    fun evaluateUpdate(
        catalogApp: MorpheCatalogApp,
        installedVersionName: String,
        installedVersionCode: Long,
        installedLastUpdateMs: Long,
        recordedSha256: String = "",
        recordedSignature: String = "",
    ): Pair<Boolean, Boolean> {
        if (catalogApp.versionName.isBlank() && catalogApp.versionCode <= 0L) return false to false
        val versionBumped = if (catalogApp.versionCode > 0L && installedVersionCode > 0L) {
            catalogApp.versionCode > installedVersionCode
        } else {
            VersionPrecedence.isNewer(catalogApp.versionName, installedVersionName)
        }
        if (versionBumped) return true to false

        val versionDowngrade = if (catalogApp.versionCode > 0L && installedVersionCode > 0L) {
            catalogApp.versionCode < installedVersionCode
        } else {
            VersionPrecedence.compare(catalogApp.versionName, installedVersionName) == -1
        }
        if (versionDowngrade) return false to false

        val catSha = catalogApp.sha256.trim().removePrefix("sha256:").lowercase()
        val recSha = recordedSha256.trim().removePrefix("sha256:").lowercase()
        if (catSha.length == 64 && recSha.length == 64 && catSha != recSha) {
            return true to true
        }
        val catSig = catalogApp.buildSignature.trim()
        val recSig = recordedSignature.trim()
        if (catSig.isNotBlank() && recSig.isNotBlank() && catSig != recSig) {
            return true to true
        }
        val catTs = parseIsoEpochMs(catalogApp.updatedAt)
        if (catTs != null && installedLastUpdateMs > 0L && catTs > installedLastUpdateMs + TIMESTAMP_SKEW_MS) {
            // Only flag by timestamp if we haven't already recorded matching sha256/sig
            val shaMatches = catSha.length == 64 && recSha == catSha
            val sigMatches = catSig.isNotBlank() && recSig == catSig
            if (!shaMatches && !sigMatches) return true to true
        }
        return false to false
    }
}
