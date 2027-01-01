// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.flick.tv.BuildConfig
import app.flick.tv.FlickApplication
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.ProjectIdentityDefaults
import de.faserf.hamqtt.FleetUpdateOrchestrator
import de.faserf.updater.ApkSafetyChecker
import de.faserf.updater.AppUpdateCheck
import de.faserf.updater.BuiltInUpdateCatalog
import de.faserf.updater.SessionInstaller
import de.faserf.updater.UpdateCacheStore
import de.faserf.updater.UpdatePreferencesStore
import de.faserf.updater.UpdateRepository
import de.faserf.updater.VersionPrecedence
import java.io.File
import org.json.JSONObject

/**
 * Unified background updater worker executing:
 * 1. Launcher Self-OTA (`stable`/`beta`/`dev`, 3-tier policy, SHA-256 + signature verification).
 *    Supports forced unattended triggers via `inputData` (`force`, `bypass_cooldown`,
 *    `auto_install`, `ignore_playback`) and writes `filesDir/self_update_status.json`.
 * 2. Centralized Fleet & Apps check with optional silent auto-install and grouped notifications.
 */
class LauncherOtaBackgroundWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val ota = LauncherOtaSettings(ctx)
        val basePrefs = UpdatePreferencesStore(ctx)
        val force = inputData.getBoolean(KEY_FORCE, false)
        val bypassCooldown = inputData.getBoolean(KEY_BYPASS_COOLDOWN, force)
        val forceAutoInstall = inputData.getBoolean(KEY_AUTO_INSTALL, false)
        val ignorePlayback = inputData.getBoolean(KEY_IGNORE_PLAYBACK, false)
        val wantsAutoInstall = forceAutoInstall || ota.autoUpdatePolicy == LauncherAutoUpdatePolicy.AUTO_INSTALL

        // Only gate notifications on backgroundNotificationsEnabled; never block forced or AUTO_INSTALL updates.
        if (!basePrefs.backgroundNotificationsEnabled && !force && !wantsAutoInstall) {
            return Result.success()
        }

        val isPlaying = !ignorePlayback && runCatching {
            (ctx as? FlickApplication)?.ecosystem?.playbackController?.uiState?.value?.isPlaying == true
        }.getOrDefault(false)

        val otaResult = runLauncherSelfOtaCheck(
            ctx = ctx,
            ota = ota,
            notifyEnabled = basePrefs.backgroundNotificationsEnabled,
            isPlaying = isPlaying,
            force = force,
            bypassCooldown = bypassCooldown,
            forceAutoInstall = forceAutoInstall,
        )
        if (!force && basePrefs.backgroundNotificationsEnabled) {
            runFleetAndMorpheCheck(ctx, ota, isPlaying)
        }
        return otaResult
    }

    private suspend fun runLauncherSelfOtaCheck(
        ctx: Context,
        ota: LauncherOtaSettings,
        notifyEnabled: Boolean,
        isPlaying: Boolean,
        force: Boolean,
        bypassCooldown: Boolean,
        forceAutoInstall: Boolean,
    ): Result {
        val ecoCfg = EcosystemConfigStore.get(ctx).current
        val ownerRepo = ecoCfg.launcherRepo.trim().ifBlank { ProjectIdentityDefaults.REPO_SLUG }
        val installedVersion = runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: BuildConfig.VERSION_NAME
        val channel = ota.channel
        val deviceAbi = BuildConfig.TARGET_ABI.takeIf { it != "universal" }
            ?: ApkSafetyChecker.preferredDeviceAbi()
        val repo = UpdateRepository(
            UpdateCacheStore(ctx),
            appName = ctx.packageName,
            appVersion = installedVersion,
        )

        writeSelfUpdateStatus(ctx, "checking", installedVersion, "", "repository", "Checking $ownerRepo ($channel)")
        val checked = runCatching {
            repo.check(
                ownerRepo = ownerRepo,
                installedVersion = installedVersion,
                channel = channel,
                force = force,
                bypassCooldown = bypassCooldown,
                isTv = BuildConfig.TV_ONLY,
                flavor = if (BuildConfig.FULL_FLEET) "fullfleet" else null,
                abi = deviceAbi,
                requireAsset = true,
            )
        }.getOrElse { err ->
            FaserfLogger.w(TAG, "Background OTA check failed: ${err.message}", err)
            writeSelfUpdateStatus(ctx, "error", installedVersion, "", "repository", err.message ?: "check_failed")
            return Result.retry()
        }

        val available = checked as? AppUpdateCheck.Available ?: run {
            val state = if (checked is AppUpdateCheck.Failed) "error" else "up_to_date"
            val msg = if (checked is AppUpdateCheck.Failed) checked.reason else "Up to date on v$installedVersion"
            writeSelfUpdateStatus(ctx, state, installedVersion, installedVersion, "repository", msg)
            return Result.success()
        }
        val version = available.target.tagName.removePrefix("v")
        if (!VersionPrecedence.isNewer(available.target.tagName, installedVersion)) {
            writeSelfUpdateStatus(ctx, "up_to_date", installedVersion, version, "repository", "Already on latest")
            return Result.success()
        }
        if (!force && ota.shouldSkipVersion(version)) return Result.success()

        val summary = available.target.body.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotBlank() && !it.startsWith("#") }

        val policy = if (forceAutoInstall) LauncherAutoUpdatePolicy.AUTO_INSTALL else ota.autoUpdatePolicy
        if (policy == LauncherAutoUpdatePolicy.CHECK_NOTIFY) {
            writeSelfUpdateStatus(ctx, "available", installedVersion, version, "notify", summary.orEmpty())
            if (notifyEnabled) {
                LauncherUpdateNotifier.notifyAvailable(
                    context = ctx,
                    version = version,
                    channel = channel.wire,
                    changelogSummary = summary,
                    stagedReady = false,
                    isMediaPlaying = isPlaying,
                )
            }
            return Result.success()
        }

        val asset = available.asset
        val sha = available.sha256
        if (asset == null || sha == null) {
            writeSelfUpdateStatus(ctx, "error", installedVersion, version, "asset", "Missing APK asset or SHA-256")
            if (notifyEnabled) LauncherUpdateNotifier.notifyAvailable(ctx, version, channel.wire, summary, false, isPlaying)
            return Result.success()
        }

        val release = UpdateRelease(
            version = version,
            tag = available.target.tagName,
            assetUrl = asset.browserDownloadUrl,
            sha256 = sha,
            size = asset.size,
            publishedAt = available.target.publishedAt,
            channel = channel.wire,
        )
        val folder = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val staleCutoff = System.currentTimeMillis() - 2L * 3_600_000L
        folder.listFiles { f -> f.isFile && f.name.startsWith("bg-ota-") && f.name.endsWith(".apk") && f.lastModified() < staleCutoff }
            ?.forEach { it.delete() }
        val tempFile = File.createTempFile("bg-ota-", ".apk", folder)
        return try {
            writeSelfUpdateStatus(ctx, "downloading", installedVersion, version, "http", asset.name)
            val digest = UpdateDownload().apkWithBytes(release, tempFile) { _, _, _ -> }
            if (digest != release.sha256 || !ApkSafetyChecker.verifySignatureAgainstInstalled(ctx, tempFile)) {
                tempFile.delete()
                FaserfLogger.w(TAG, "Background OTA verification failed for v$version")
                writeSelfUpdateStatus(ctx, "error", installedVersion, version, "verify", "SHA-256 or signing mismatch")
                return Result.failure()
            }
            val allowInstall = policy == LauncherAutoUpdatePolicy.AUTO_INSTALL &&
                (forceAutoInstall || ota.silentInstallEnabled) &&
                !(isPlaying && ota.deferDuringPlayback)

            if (allowInstall) {
                val silentEngine = UpdateSilentInstallHelper.detectEngine(ctx)
                if (silentEngine != null) {
                    writeSelfUpdateStatus(ctx, "installing", installedVersion, version, silentEngine, "Invoking $silentEngine")
                    if (UpdateSilentInstallHelper.trySilentInstall(ctx, tempFile)) {
                        tempFile.delete()
                        LauncherUpdateNotifier.dismiss(ctx)
                        return Result.success()
                    }
                }
                writeSelfUpdateStatus(
                    ctx, "installing", installedVersion, version, "SessionInstaller",
                    "Fallback to PackageInstaller (USER_ACTION_NOT_REQUIRED on API 31+)",
                )
                val sessionOk = SessionInstaller("${ctx.packageName}.backup.media")
                    .install(ctx, tempFile, ctx.packageName)
                    .onFailure { FaserfLogger.w(TAG, "SessionInstaller fallback failed", it) }
                    .isSuccess
                if (sessionOk) {
                    writeSelfUpdateStatus(ctx, "session_submitted", installedVersion, version, "SessionInstaller", "PackageInstaller session submitted")
                    LauncherUpdateNotifier.dismiss(ctx)
                    return Result.success()
                }
            }
            tempFile.delete()
            writeSelfUpdateStatus(ctx, "available", installedVersion, version, "notify", "Update available; awaiting user action")
            if (notifyEnabled) {
                LauncherUpdateNotifier.notifyAvailable(
                    context = ctx,
                    version = version,
                    channel = channel.wire,
                    changelogSummary = summary,
                    stagedReady = false,
                    isMediaPlaying = isPlaying,
                )
            }
            Result.success()
        } catch (err: kotlinx.coroutines.CancellationException) {
            tempFile.delete()
            throw err
        } catch (err: Exception) {
            tempFile.delete()
            FaserfLogger.w(TAG, "Background OTA download failed: ${err.message}", err)
            writeSelfUpdateStatus(ctx, "error", installedVersion, version, "download", err.message ?: "download_failed")
            if (notifyEnabled) LauncherUpdateNotifier.notifyAvailable(ctx, version, channel.wire, summary, false, isPlaying)
            Result.retry()
        }
    }

    private suspend fun runFleetAndMorpheCheck(
        ctx: Context,
        ota: LauncherOtaSettings,
        isPlaying: Boolean,
    ) {
        val ecoCfg = EcosystemConfigStore.get(ctx).current
        val fleet = FleetUpdateOrchestrator.getOrCreate(ctx)
        val items = runCatching { fleet.checkAll() }.getOrElse { err ->
            FaserfLogger.w(TAG, "Background Fleet/Morphe check failed: ${err.message}", err)
            return
        }
        val pending = items.filter { item ->
            item.isDetected() &&
                item.hasUpdate &&
                item.id != BuiltInUpdateCatalog.ID_LAUNCHER &&
                item.skippedVersion != item.latestVersion
        }
        if (pending.isEmpty()) {
            LauncherUpdateNotifier.dismissFleet(ctx)
            return
        }

        val hasSilentEngine = ecoCfg.localAdbEnabled || UpdateSilentInstallHelper.detectEngine(ctx) != null
        val allowSilentAutoInstall = ota.autoUpdatePolicy == LauncherAutoUpdatePolicy.AUTO_INSTALL &&
            ota.silentInstallEnabled &&
            !(isPlaying && ota.deferDuringPlayback) &&
            hasSilentEngine

        val autoInstalled = if (allowSilentAutoInstall) {
            runCatching { fleet.autoInstallEligibleUpdates(pending, silentOnly = true) }
                .onFailure { FaserfLogger.w(TAG, "Background auto-install failed: ${it.message}", it) }
                .getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val installedIds = autoInstalled.map { it.id }.toSet()
        val remaining = pending.filterNot { it.id in installedIds }

        LauncherUpdateNotifier.notifyFleetUpdates(
            context = ctx,
            pendingItems = remaining,
            autoInstalledTitles = autoInstalled.map { "${it.title} ${it.latestVersion}".trim() },
            isMediaPlaying = isPlaying,
        )
    }

    companion object {
        private const val TAG = "LauncherOtaBgWorker"
        const val KEY_FORCE = "force"
        const val KEY_BYPASS_COOLDOWN = "bypass_cooldown"
        const val KEY_AUTO_INSTALL = "auto_install"
        const val KEY_IGNORE_PLAYBACK = "ignore_playback"
        const val STATUS_FILE_NAME = "self_update_status.json"

        fun writeSelfUpdateStatus(
            context: Context,
            state: String,
            fromVersion: String,
            targetVersion: String,
            engine: String,
            message: String,
        ) {
            FaserfLogger.i("SelfUpdate", "CEVLON_SELF_UPDATE state=$state from=$fromVersion target=$targetVersion engine=$engine msg=$message")
            runCatching {
                val payload = JSONObject()
                    .put("state", state)
                    .put("from_version", fromVersion)
                    .put("target_version", targetVersion)
                    .put("engine", engine)
                    .put("message", message)
                    .put("timestamp", System.currentTimeMillis())
                File(context.filesDir, STATUS_FILE_NAME).writeText(payload.toString(2), Charsets.UTF_8)
            }
        }
    }
}
