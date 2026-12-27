// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import de.faserf.common.EcosystemConfigStore
import de.faserf.updater.CustomSourceType
import de.faserf.updater.DetectionState
import de.faserf.updater.HybridStoreSource
import de.faserf.updater.InstalledAppSummary
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.UpdateCategoryIds
import de.faserf.updater.UpdateTargetKind
import de.faserf.updater.VersionPrecedence
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject

/**
 * Discovers updates for installed non-system sideloaded / F-Droid / Droid-ify / Obtainium apps
 * that are not already tracked by built-in specs, Morphe, or custom sources.
 * Uses bounded concurrency (4) and a 6-hour SharedPreferences cache to keep checks fast & polite.
 */
internal class InstalledAppUpdateScanner(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
    private val storeSource: HybridStoreSource,
) {
    private val prefs by lazy {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    suspend fun scanFdroidUpdates(
        installed: List<InstalledAppSummary>,
        alreadyCoveredPackages: Set<String>,
        forceRefresh: Boolean = false,
    ): List<ManagedUpdateItem> = coroutineScope {
        val candidates = installed
            .filter { app ->
                app.packageName.isNotBlank() &&
                    app.packageName != context.packageName &&
                    app.packageName !in alreadyCoveredPackages &&
                    isEligibleUserSideloadedApp(app.packageName)
            }
            .take(MAX_SCAN_PACKAGES)

        if (candidates.isEmpty()) return@coroutineScope emptyList()
        val semaphore = Semaphore(4)
        val cfg = configStore.current
        candidates.map { app ->
            async {
                semaphore.withPermit {
                    checkSingleApp(app, cfg.deviceId, cfg.deviceName, forceRefresh)
                }
            }
        }.awaitAll().filterNotNull()
    }

    private suspend fun checkSingleApp(
        app: InstalledAppSummary,
        deviceId: String,
        deviceName: String,
        forceRefresh: Boolean,
    ): ManagedUpdateItem? {
        val now = System.currentTimeMillis()
        val cached = if (!forceRefresh) readCache(app.packageName, now) else null
        val entry = cached ?: run {
            val res = runCatching { storeSource.lookupFdroidPackage(app.packageName) }.getOrNull()
            val fresh = CachedFdroidEntry(
                found = res != null && res.latestVersion.isNotBlank(),
                latestVersion = res?.latestVersion.orEmpty(),
                versionCode = res?.versionCode ?: 0L,
                downloadUrl = res?.downloadUrl.orEmpty(),
                manualUrl = res?.manualFallbackUrl.orEmpty(),
                checkedAtMs = now,
            )
            writeCache(app.packageName, fresh)
            fresh
        }
        if (!entry.found) return null

        val newer = if (entry.versionCode > 0L && app.versionCode > 0L) {
            entry.versionCode > app.versionCode
        } else {
            VersionPrecedence.isNewer(entry.latestVersion, app.versionName)
        }
        return ManagedUpdateItem(
            id = "fdroid_${app.packageName}",
            deviceId = deviceId,
            deviceName = deviceName,
            title = app.label.ifBlank { app.packageName },
            subtitle = if (newer) "v${entry.latestVersion} available on F-Droid" else "Tracked via F-Droid",
            packageName = app.packageName,
            kind = UpdateTargetKind.STORE_APP,
            categoryId = UpdateCategoryIds.APPS,
            sourceLabel = CustomSourceType.FDROID.label,
            sourceRef = app.packageName,
            detectionState = DetectionState.DETECTED,
            installedVersion = app.versionName,
            installedVersionCode = app.versionCode,
            latestVersion = entry.latestVersion,
            latestVersionCode = entry.versionCode,
            hasUpdate = newer,
            downloadUrl = entry.downloadUrl,
            manualFallbackUrl = entry.manualUrl,
            releaseUrl = entry.manualUrl,
            updatedAtMs = now,
        )
    }

    private fun isEligibleUserSideloadedApp(packageName: String): Boolean = runCatching {
        val pm = context.packageManager
        val appInfo = pm.getApplicationInfo(packageName, 0)
        if ((appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0) return false
        val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            pm.getInstallSourceInfo(packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            pm.getInstallerPackageName(packageName)
        }
        isSideloadOrFdroidInstaller(installer)
    }.getOrDefault(false)

    private fun readCache(pkg: String, nowMs: Long): CachedFdroidEntry? = runCatching {
        val raw = prefs.getString("cache_$pkg", null) ?: return null
        val o = JSONObject(raw)
        val ts = o.optLong("ts", 0L)
        if (nowMs - ts > CACHE_TTL_MS) return null
        CachedFdroidEntry(
            found = o.optBoolean("found", false),
            latestVersion = o.optString("ver"),
            versionCode = o.optLong("code", 0L),
            downloadUrl = o.optString("dl"),
            manualUrl = o.optString("manual"),
            checkedAtMs = ts,
        )
    }.getOrNull()

    private fun writeCache(pkg: String, entry: CachedFdroidEntry) {
        runCatching {
            val json = JSONObject()
                .put("found", entry.found)
                .put("ver", entry.latestVersion)
                .put("code", entry.versionCode)
                .put("dl", entry.downloadUrl)
                .put("manual", entry.manualUrl)
                .put("ts", entry.checkedAtMs)
                .toString()
            prefs.edit().putString("cache_$pkg", json).apply()
        }
    }

    private data class CachedFdroidEntry(
        val found: Boolean,
        val latestVersion: String,
        val versionCode: Long,
        val downloadUrl: String,
        val manualUrl: String,
        val checkedAtMs: Long,
    )

    companion object {
        private const val PREFS_NAME = "fdroid_installed_app_scan_cache"
        private const val CACHE_TTL_MS = 6L * 60L * 60L * 1000L
        private const val MAX_SCAN_PACKAGES = 40

        private val ELIGIBLE_INSTALLERS = setOf(
            "org.fdroid.fdroid",
            "org.fdroid.basic",
            "com.looker.droidify",
            "dev.imranr.obtainium",
            "dev.imranr.obtainium.fdroid",
            "com.machiav3lli.fdroid",
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.android.shell",
        )

        internal fun isSideloadOrFdroidInstaller(installerPackage: String?): Boolean =
            installerPackage.isNullOrBlank() || installerPackage in ELIGIBLE_INSTALLERS
    }
}
