// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.os.Build
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.updater.AppUpdateCheck
import de.faserf.updater.AssetSelector
import de.faserf.updater.BuiltInUpdateCatalog
import de.faserf.updater.BuiltInUpdateSpec
import de.faserf.updater.CustomSourceType
import de.faserf.updater.CustomUpdateSource
import de.faserf.updater.DetectionState
import de.faserf.updater.ForgejoReleaseSource
import de.faserf.updater.HybridStoreSource
import de.faserf.updater.InstalledAppSummary
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.MorpheBuildRunStatus
import de.faserf.updater.MorpheCatalogApp
import de.faserf.updater.MorphePortalSource
import de.faserf.updater.PackageAutoMapper
import de.faserf.updater.UpdateCategoryIds
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdateRepository
import de.faserf.updater.UpdateTargetKind
import de.faserf.updater.VersionPrecedence
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient

/**
 * Source-specific update check runners for GitHub, Forgejo, Hybrid Store, Morphe Portal,
 * and custom user-supplied repositories.
 */
internal class FleetUpdateCheckers(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
    private val updateRepo: UpdateRepository,
    private val forgejoSource: ForgejoReleaseSource,
    private val morpheSource: MorphePortalSource,
    private val storeSource: HybridStoreSource,
    private val isTvDevice: Boolean,
    private val http: OkHttpClient? = null,
) {
    private fun appVersion(): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.0.0"
    }.getOrDefault("0.0.0")

    private fun packageLastUpdateTimeMs(packageName: String): Long = runCatching {
        context.packageManager.getPackageInfo(packageName, 0).lastUpdateTime
    }.getOrDefault(0L)

    private fun missingItem(
        spec: BuiltInUpdateSpec,
        state: DetectionState = DetectionState.NOT_DETECTED,
        manualUrl: String = "",
    ): ManagedUpdateItem {
        val cfg = configStore.current
        return ManagedUpdateItem(
            id = spec.id,
            deviceId = cfg.deviceId,
            deviceName = cfg.deviceName,
            title = spec.title,
            subtitle = spec.subtitle,
            packageName = spec.packageCandidates.firstOrNull().orEmpty(),
            kind = spec.kind,
            categoryId = spec.categoryId,
            categoryLabel = spec.categoryLabel,
            sourceLabel = spec.sourceLabel,
            sourceRef = spec.sourceRef,
            detectionState = state,
            isSplitBundle = spec.isSplitCapable,
            canInstallWhenMissing = spec.canInstallWhenMissing,
            manualFallbackUrl = manualUrl,
            releaseUrl = manualUrl,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    private fun isCommitHashVersion(v: String): Boolean =
        v.trim().matches(Regex("^[0-9a-fA-F]{7,40}$"))

    private fun mapCheck(
        spec: BuiltInUpdateSpec,
        pkg: String,
        installedVer: String,
        installedCode: Long,
        res: AppUpdateCheck,
    ): ManagedUpdateItem {
        val cfg = configStore.current
        val base = ManagedUpdateItem(
            id = spec.id,
            deviceId = cfg.deviceId,
            deviceName = cfg.deviceName,
            title = spec.title,
            subtitle = spec.subtitle,
            packageName = pkg,
            kind = spec.kind,
            categoryId = spec.categoryId,
            categoryLabel = spec.categoryLabel,
            sourceLabel = spec.sourceLabel,
            sourceRef = spec.sourceRef,
            detectionState = DetectionState.DETECTED,
            installedVersion = installedVer,
            installedVersionCode = installedCode,
            latestVersion = installedVer,
            updatedAtMs = System.currentTimeMillis(),
        )
        return when (res) {
            is AppUpdateCheck.Available -> {
                val latestTag = res.target.tagName.removePrefix("v")
                if (isCommitHashVersion(installedVer) && !isCommitHashVersion(latestTag)) {
                    return base.copy(
                        latestVersion = installedVer,
                        hasUpdate = false,
                        subtitle = "Nightly build ($installedVer) · latest stable $latestTag",
                        releaseUrl = res.target.htmlUrl,
                    )
                }
                val selected = AssetSelector.selectAssetForDevice(
                    res.target,
                    isTv = isTvDevice,
                    supportedAbis = Build.SUPPORTED_ABIS?.toList().orEmpty(),
                    assetHint = spec.assetHint,
                )
                val chosen = RemoteApkAbiInspector.refineUntaggedAsset(http, res.target, selected, Build.SUPPORTED_ABIS?.toList().orEmpty())
                base.copy(
                    latestVersion = latestTag,
                    hasUpdate = chosen.asset != null,
                    changelogMarkdown = res.target.body,
                    releaseUrl = res.target.htmlUrl,
                    downloadUrl = chosen.asset?.browserDownloadUrl.orEmpty(),
                    sha256 = chosen.sha256.orEmpty(),
                    assetSizeBytes = chosen.asset?.size ?: 0L,
                )
            }
            is AppUpdateCheck.UpToDate -> base
            is AppUpdateCheck.Failed -> base.copy(error = res.reason)
        }
    }

    private fun failedCheck(err: Throwable): AppUpdateCheck.Failed {
        val now = System.currentTimeMillis()
        return AppUpdateCheck.Failed(
            reason = err.message ?: err::class.java.simpleName,
            retryable = true,
            nextAllowedAtMs = now + 60_000L,
            checkedAtMs = now,
        )
    }

    suspend fun checkLauncherSelf(channel: UpdateChannel, bypassCooldown: Boolean = true): ManagedUpdateItem {
        val cfg = configStore.current
        val spec = requireNotNull(BuiltInUpdateCatalog.byId(BuiltInUpdateCatalog.ID_LAUNCHER)) { "Missing built-in launcher update spec" }.copy(sourceRef = cfg.launcherRepo)
        val inst = appVersion()
        val res = runCatching {
            updateRepo.check(
                ownerRepo = cfg.launcherRepo,
                installedVersion = inst,
                channel = channel,
                force = true,
                abi = Build.SUPPORTED_ABIS?.firstOrNull(),
                bypassCooldown = bypassCooldown,
            )
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }.getOrElse { err ->
            FaserfLogger.w("FleetUpdateCheckers", "Self update check failed: ${err.message}", err)
            failedCheck(err)
        }
        return mapCheck(spec, context.packageName, inst, 0L, res)
    }

    suspend fun checkGitHubSpec(
        spec: BuiltInUpdateSpec,
        byPkg: Map<String, InstalledAppSummary>,
        channel: UpdateChannel,
        bypassCooldown: Boolean = true,
    ): ManagedUpdateItem {
        val installed = spec.packageCandidates.firstNotNullOfOrNull { byPkg[it] } ?: return missingItem(spec)
        val flavor = when {
            installed.packageName.endsWith(".minimal") ||
                installed.versionName.contains("-minimal", ignoreCase = true) -> "minimal"
            installed.versionName.contains("-full", ignoreCase = true) -> "full"
            else -> null
        }
        val res = runCatching {
            updateRepo.check(
                ownerRepo = spec.sourceRef,
                installedVersion = installed.versionName,
                channel = channel,
                force = true,
                abi = Build.SUPPORTED_ABIS?.firstOrNull(),
                flavor = flavor,
                isTv = isTvDevice,
                bypassCooldown = bypassCooldown,
                assetHint = spec.assetHint,
            )
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }.getOrElse { err ->
            FaserfLogger.w("FleetUpdateCheckers", "GitHub update check failed for ${spec.id}: ${err.message}", err)
            failedCheck(err)
        }
        return mapCheck(spec, installed.packageName, installed.versionName, installed.versionCode, res)
    }

    suspend fun checkForgejoSpec(spec: BuiltInUpdateSpec, byPkg: Map<String, InstalledAppSummary>, channel: UpdateChannel): ManagedUpdateItem {
        val installed = spec.packageCandidates.firstNotNullOfOrNull { byPkg[it] } ?: return missingItem(spec)
        val res = runCatching {
            forgejoSource.checkLatest(spec.sourceRef, installed.versionName, channel, isTvDevice, Build.SUPPORTED_ABIS?.toList().orEmpty())
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }.getOrElse { err ->
            FaserfLogger.w("FleetUpdateCheckers", "Forgejo update check failed for ${spec.id}: ${err.message}", err)
            failedCheck(err)
        }
        return mapCheck(spec, installed.packageName, installed.versionName, installed.versionCode, res)
    }

    suspend fun checkStoreSpec(
        spec: BuiltInUpdateSpec,
        byPkg: Map<String, InstalledAppSummary>,
        sourceHint: CustomSourceType = spec.storeSourceHint,
    ): ManagedUpdateItem {
        val cfg = configStore.current
        val installed = spec.packageCandidates.firstNotNullOfOrNull { byPkg[it] }
            ?: if (spec.id == BuiltInUpdateCatalog.ID_ANTIGRAVITY) {
                byPkg.values.firstOrNull { it.packageName.contains("antigravity", ignoreCase = true) }
            } else {
                null
            }
        if (installed == null) {
            val manual = when (sourceHint) {
                CustomSourceType.APKMIRROR -> "https://www.apkmirror.com/apk/${HybridStoreSource.normalizeApkMirrorSlug(spec.sourceRef).ifBlank { spec.sourceRef }}/"
                CustomSourceType.FDROID -> "https://f-droid.org/packages/${spec.sourceRef}/"
                else -> ""
            }
            return missingItem(spec, manualUrl = manual)
        }
        val res = runCatching {
            storeSource.lookup(
                packageName = installed.packageName,
                slugOrUrl = spec.sourceRef,
                sourceHint = sourceHint,
                arch = Build.SUPPORTED_ABIS?.firstOrNull() ?: "arm64-v8a",
                hubResolverUrl = cfg.hermesHubUrl,
                hubAuthToken = cfg.hermesToken,
            )
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }.getOrElse { err ->
            FaserfLogger.w("FleetUpdateCheckers", "Store update check failed for ${spec.id}: ${err.message}", err)
            return ManagedUpdateItem(
                id = spec.id,
                deviceId = cfg.deviceId,
                deviceName = cfg.deviceName,
                title = spec.title,
                subtitle = spec.subtitle,
                packageName = installed.packageName,
                kind = spec.kind,
                categoryId = spec.categoryId,
                categoryLabel = spec.categoryLabel,
                sourceLabel = spec.sourceLabel,
                sourceRef = spec.sourceRef,
                detectionState = DetectionState.DETECTED,
                installedVersion = installed.versionName,
                installedVersionCode = installed.versionCode,
                latestVersion = installed.versionName,
                error = err.message ?: err::class.java.simpleName,
                updatedAtMs = System.currentTimeMillis(),
            )
        }
        val normLatest = normalizePlayStoreVersion(res.latestVersion)
        val normInstalled = normalizePlayStoreVersion(installed.versionName)
        val newer = normLatest.isNotBlank() &&
            (if (res.versionCode > 0L && installed.versionCode > 0L) res.versionCode > installed.versionCode
            else VersionPrecedence.isNewer(normLatest, normInstalled))
        val manualDownloadOnly = newer && res.downloadUrl.isBlank() && res.manualFallbackUrl.isNotBlank()
        val subtitle = when {
            manualDownloadOnly -> "v${res.latestVersion} available on ${res.source.label} · Tap Store to download"
            newer -> "v${res.latestVersion} ready via ${res.source.label}"
            res.latestVersion.isNotBlank() -> "Up to date via ${res.source.label}"
            else -> spec.subtitle
        }
        return ManagedUpdateItem(
            id = spec.id,
            deviceId = cfg.deviceId,
            deviceName = cfg.deviceName,
            title = spec.title,
            subtitle = subtitle,
            packageName = installed.packageName,
            kind = spec.kind,
            categoryId = spec.categoryId,
            categoryLabel = spec.categoryLabel,
            sourceLabel = res.source.label,
            sourceRef = spec.sourceRef,
            detectionState = DetectionState.DETECTED,
            installedVersion = installed.versionName,
            installedVersionCode = installed.versionCode,
            latestVersion = res.latestVersion.ifBlank { installed.versionName },
            latestVersionCode = res.versionCode,
            hasUpdate = newer,
            downloadUrl = res.downloadUrl,
            releaseUrl = res.manualFallbackUrl,
            changelogMarkdown = res.changelog,
            sha256 = res.sha256,
            isSplitBundle = res.isSplitBundle || spec.isSplitCapable,
            challengeRequired = res.challengeRequired || manualDownloadOnly,
            manualFallbackUrl = res.manualFallbackUrl,
            error = if (res.latestVersion.isBlank() && res.error.isNotBlank()) "${res.source.label}: ${res.error}" else "",
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    suspend fun checkMorphe(byPkg: Map<String, InstalledAppSummary>): Pair<List<ManagedUpdateItem>, MorpheBuildRunStatus?> {
        val cfg = configStore.current
        val effectiveUrl = cfg.morphePortalUrl.trim().ifBlank { cfg.mediaHubUrl.trim() }
        if (effectiveUrl.isBlank()) {
            val items = BuiltInUpdateCatalog.KNOWN_MORPHE_APPS.map { (slug, pair) ->
                val inst = findInstalledMorphePackage(slug, pair.second, byPkg)
                ManagedUpdateItem(
                    id = "morphe_$slug",
                    deviceId = cfg.deviceId,
                    deviceName = cfg.deviceName,
                    title = pair.first,
                    subtitle = "Configure Morphe Portal URL in Settings",
                    packageName = inst?.packageName ?: pair.second,
                    kind = UpdateTargetKind.MORPHE_APP,
                    categoryId = UpdateCategoryIds.MORPHE,
                    sourceLabel = "Morphe Portal",
                    detectionState = if (inst != null) DetectionState.UNCONFIGURED else DetectionState.NOT_DETECTED,
                    installedVersion = inst?.versionName.orEmpty(),
                    updatedAtMs = System.currentTimeMillis(),
                )
            }
            return items to null
        }

        val catalogRes = morpheSource.fetchCatalog(effectiveUrl, cfg.morphePortalToken)
        val res = catalogRes.getOrElse { err ->
            val msg = err.message.orEmpty()
            val isNonJson = err is org.json.JSONException || msg.contains("JSONObject text must begin with", ignoreCase = true)
            if (isNonJson) {
                FaserfLogger.d("FleetUpdateCheckers", "Morphe catalog returned non-JSON ($effectiveUrl)")
            } else {
                FaserfLogger.w("FleetUpdateCheckers", "Morphe catalog fetch failed ($effectiveUrl): $msg")
            }
            val errSubtitle = if (isNonJson) "Morphe catalog returned non-JSON response" else "Morphe catalog unreachable"
            val errItems = BuiltInUpdateCatalog.KNOWN_MORPHE_APPS.mapNotNull { (slug, pair) ->
                val inst = findInstalledMorphePackage(slug, pair.second, byPkg) ?: return@mapNotNull null
                ManagedUpdateItem(
                    id = "morphe_$slug",
                    deviceId = cfg.deviceId,
                    deviceName = cfg.deviceName,
                    title = pair.first,
                    subtitle = errSubtitle,
                    packageName = inst.packageName,
                    kind = UpdateTargetKind.MORPHE_APP,
                    categoryId = UpdateCategoryIds.MORPHE,
                    sourceLabel = "Morphe",
                    detectionState = DetectionState.DETECTED,
                    installedVersion = inst.versionName,
                    installedVersionCode = inst.versionCode,
                    latestVersion = inst.versionName,
                    error = if (isNonJson) "Non-JSON response" else msg.ifBlank { "Catalog fetch failed" },
                    updatedAtMs = System.currentTimeMillis(),
                )
            }
            return errItems to null
        }

        val deviceAbis = Build.SUPPORTED_ABIS?.toList().orEmpty().ifEmpty { listOf("arm64-v8a", "armeabi-v7a") }
        val dedupedApps = selectBestArchPerApp(res.apps, deviceAbis)
        val items = dedupedApps.map { app ->
            val inst = findInstalledMorphePackage(app.appName, app.packageName, byPkg)
            val (newer, isPatchRebuild) = if (inst != null) {
                MorpheBuildPrefs.evaluateUpdate(
                    catalogApp = app,
                    installedVersionName = inst.versionName,
                    installedVersionCode = inst.versionCode,
                    installedLastUpdateMs = packageLastUpdateTimeMs(inst.packageName),
                    recordedSha256 = MorpheBuildPrefs.getInstalledSha256(context, inst.packageName),
                    recordedSignature = MorpheBuildPrefs.getInstalledSignature(context, inst.packageName),
                )
            } else {
                false to false
            }
            val latestLabel = when {
                isPatchRebuild && app.updatedAt.length >= 10 -> "${app.versionName} (patch ${app.updatedAt.take(10)})"
                isPatchRebuild -> "${app.versionName} (new patch)"
                else -> app.versionName
            }
            val sub = when {
                isPatchRebuild -> "New Morphe patch build available (${app.arch})"
                newer -> "Update available from Morphe (${app.arch})"
                inst != null -> "Patched via ${app.source.ifBlank { "Morphe" }} (${app.arch})"
                else -> "Available in Morphe catalog (${app.arch})"
            }
            ManagedUpdateItem(
                id = "morphe_${app.appName.lowercase()}",
                deviceId = cfg.deviceId,
                deviceName = cfg.deviceName,
                title = BuiltInUpdateCatalog.KNOWN_MORPHE_APPS[app.appName.lowercase()]?.first ?: app.appName,
                subtitle = sub,
                packageName = inst?.packageName ?: app.packageName,
                kind = UpdateTargetKind.MORPHE_APP,
                categoryId = UpdateCategoryIds.MORPHE,
                sourceLabel = "Morphe",
                sourceRef = app.buildSignature.ifBlank { app.source },
                detectionState = if (inst != null) DetectionState.DETECTED else DetectionState.NOT_DETECTED,
                installedVersion = inst?.versionName.orEmpty(),
                installedVersionCode = inst?.versionCode ?: 0L,
                latestVersion = latestLabel,
                latestVersionCode = app.versionCode,
                hasUpdate = newer,
                downloadUrl = app.downloadUrl,
                sha256 = app.sha256,
                assetSizeBytes = app.sizeBytes,
                changelogMarkdown = app.changelog,
                canInstallWhenMissing = app.downloadUrl.isNotBlank(),
                updatedAtMs = System.currentTimeMillis(),
            )
        }
        return items to res.latestRuns.firstOrNull()
    }

    suspend fun checkCustom(src: CustomUpdateSource, installed: List<InstalledAppSummary>, channel: UpdateChannel): ManagedUpdateItem {
        val matched = PackageAutoMapper.autoMatch(src.repoOrUrl, installed, src.packageName)
        val kind = when (src.sourceType) {
            CustomSourceType.FORGEJO -> UpdateTargetKind.FORGEJO_APP
            CustomSourceType.GITHUB -> UpdateTargetKind.GITHUB_APP
            else -> UpdateTargetKind.STORE_APP
        }
        val spec = BuiltInUpdateSpec(
            id = "custom_${src.id}",
            title = src.name,
            subtitle = src.repoOrUrl,
            kind = kind,
            categoryId = UpdateCategoryIds.CUSTOM,
            sourceLabel = src.sourceType.label,
            sourceRef = src.repoOrUrl,
            packageCandidates = listOfNotNull(matched?.packageName ?: src.packageName.takeIf { it.isNotBlank() }),
            isSplitCapable = kind == UpdateTargetKind.STORE_APP,
            canInstallWhenMissing = true,
            storeSourceHint = src.sourceType,
        )
        if (matched == null) return missingItem(spec)
        val map = mapOf(matched.packageName to matched)
        return when (src.sourceType) {
            CustomSourceType.GITHUB -> checkGitHubSpec(spec, map, channel)
            CustomSourceType.FORGEJO -> checkForgejoSpec(spec, map, channel)
            else -> checkStoreSpec(spec, map, src.sourceType)
        }
    }

    companion object {
        private val MORPHE_PACKAGE_ALIASES = mapOf(
            "youtube" to listOf("app.morphe.android.youtube", "morphe.android.youtube", "app.morphe.youtube", "app.revanced.android.youtube"),
            "youtube-music" to listOf("app.morphe.android.apps.youtube.music", "app.revanced.android.apps.youtube.music"),
            "google-photos" to listOf("app.morphe.android.apps.photos", "app.revanced.android.apps.photos"),
            "reddit" to listOf("com.reddit.frontpage", "app.morphe.reddit"),
            "soundcloud" to listOf("com.soundcloud.android", "app.morphe.soundcloud"),
        )

        internal fun findInstalledMorphePackage(
            appName: String,
            catalogPackage: String,
            byPkg: Map<String, InstalledAppSummary>,
        ): InstalledAppSummary? {
            if (catalogPackage.isNotBlank()) byPkg[catalogPackage]?.let { return it }
            val aliases = MORPHE_PACKAGE_ALIASES[appName.trim().lowercase()].orEmpty()
            return aliases.firstNotNullOfOrNull { byPkg[it] }
        }

        internal fun selectBestArchPerApp(
            apps: List<MorpheCatalogApp>,
            supportedAbis: List<String>,
        ): List<MorpheCatalogApp> {
            val abiLower = supportedAbis.map { it.lowercase() }
            return apps
                .groupBy { it.appName.trim().lowercase() }
                .values
                .map { group ->
                    group.maxByOrNull { app ->
                        val a = app.arch.trim().lowercase()
                        val idx = abiLower.indexOf(a)
                        when {
                            idx >= 0 -> 100 - idx
                            a == "universal" || a == "all" || a.isBlank() -> 50
                            else -> 0
                        }
                    } ?: group.first()
                }
        }
    }
}
