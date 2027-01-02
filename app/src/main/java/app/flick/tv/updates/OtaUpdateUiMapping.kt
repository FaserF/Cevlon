// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import de.faserf.updater.InstallPhase
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdateCenterPhase
import de.faserf.updater.UpdateCenterState
import de.faserf.updater.UpdateRowItem
import de.faserf.updater.UpdateSettingsState
import de.faserf.updater.ui.OtaUiPhase
import de.faserf.updater.ui.OtaUpdateUiModel

/**
 * Pure JVM-testable mapper from [UpdateState] to legacy [OtaUpdateUiModel] and the new
 * unified cross-platform [UpdateCenterState].
 */
fun mapUpdateStateToOtaModel(
    state: UpdateState,
    buildLabel: String,
    downloadSizeLabel: String? = null,
    permissionNeeded: Boolean = false,
    fleetPendingCount: Int = 0,
    silentInstallEngine: String? = null,
): OtaUpdateUiModel {
    val phase = when (state.phase) {
        UpdatePhase.Idle, UpdatePhase.Error -> OtaUiPhase.Idle
        UpdatePhase.Checking -> OtaUiPhase.Checking
        UpdatePhase.Current -> OtaUiPhase.Current
        UpdatePhase.Available -> OtaUiPhase.Available
        UpdatePhase.Downloading -> OtaUiPhase.Downloading
        UpdatePhase.Verifying -> OtaUiPhase.Verifying
        UpdatePhase.Ready -> OtaUiPhase.Ready
        UpdatePhase.Installing -> OtaUiPhase.Installing
    }
    return OtaUpdateUiModel(
        currentVersion = state.currentVersion,
        buildLabel = buildLabel,
        phase = phase,
        availableVersion = state.release?.version,
        downloadSizeLabel = downloadSizeLabel,
        progressPercent = state.progress,
        statusMessage = state.message,
        changelogMarkdown = state.changelog,
        permissionNeeded = permissionNeeded,
        downloadedBytes = state.downloadedBytes,
        totalBytes = state.totalBytes,
        speedBytesPerSec = state.speedBytesPerSec,
        etaSeconds = state.etaSeconds,
        waitingForNetwork = state.waitingForNetwork,
        includePrerelease = state.includePrerelease,
        isDevBuild = state.isDevBuild,
        changelogEntries = state.changelogEntries,
        abiWarningMessage = state.abiWarningMessage,
        ignoredVersion = state.ignoredVersion,
        fleetPendingCount = fleetPendingCount,
        availableReleaseDate = state.release?.publishedAt?.takeIf { it.isNotBlank() },
        availableSha256Short = state.release?.sha256?.takeIf { it.isNotBlank() }?.take(12),
        silentInstallEngine = silentInstallEngine,
        channelLabel = (if (state.isDevBuild) UpdateChannel.DEV else state.channel).wire,
    )
}

fun mapToUpdateCenterState(
    appTitle: String,
    state: UpdateState,
    buildLabel: String,
    downloadSizeLabel: String?,
    permissionNeeded: Boolean,
    fleetItems: List<ManagedUpdateItem>,
    extraSystemItems: List<UpdateRowItem>,
    isCheckingFleet: Boolean,
    settings: UpdateSettingsState,
    isGerman: Boolean,
): UpdateCenterState {
    val phase = when (state.phase) {
        UpdatePhase.Idle -> UpdateCenterPhase.IDLE
        UpdatePhase.Checking -> UpdateCenterPhase.CHECKING
        UpdatePhase.Current -> UpdateCenterPhase.UP_TO_DATE
        UpdatePhase.Available -> UpdateCenterPhase.AVAILABLE
        UpdatePhase.Downloading -> UpdateCenterPhase.DOWNLOADING
        UpdatePhase.Verifying -> UpdateCenterPhase.VERIFYING
        UpdatePhase.Ready -> UpdateCenterPhase.READY
        UpdatePhase.Installing -> UpdateCenterPhase.INSTALLING
        UpdatePhase.Error -> UpdateCenterPhase.ERROR
    }
    val mappedFleet = fleetItems
        .filter { !it.id.equals("launcher_self", ignoreCase = true) }
        .map { item ->
            val resolvedSubtitle = when {
                !item.hasUpdate && item.error.isNotBlank() ->
                    if (isGerman) "Prüfung fehlgeschlagen: ${item.error}" else "Check failed: ${item.error}"
                item.subtitle.isNotBlank() -> item.subtitle
                !item.hasUpdate && item.detectionState.name == "DETECTED" ->
                    if (isGerman) "Aktuell" else "Up to date"
                else -> ""
            }
            UpdateRowItem(
                id = item.id,
                title = item.title,
                subtitle = resolvedSubtitle,
                categoryId = item.categoryId,
                categoryLabel = item.categoryLabel,
                deviceLabel = item.deviceName,
                sourceLabel = item.sourceLabel,
                installedVersion = item.installedVersion,
                latestVersion = item.latestVersion,
                hasUpdate = item.hasUpdate,
                isDetected = item.detectionState.name == "DETECTED",
                isBusy = item.phase in setOf(InstallPhase.CHECKING, InstallPhase.DOWNLOADING, InstallPhase.VERIFYING, InstallPhase.INSTALLING),
                isSkipped = item.skippedVersion.isNotBlank(),
                progressPercent = item.progressPct,
                error = item.error.takeIf { it.isNotBlank() },
                supportsBackup = item.supportsBackup,
                supportsSkip = item.supportsSkip,
                supportsOpenUrl = item.releaseUrl.isNotBlank(),
                releaseUrl = item.releaseUrl,
                changelogMarkdown = item.changelogMarkdown,
                payload = item,
            )
        }
    return UpdateCenterState(
        appTitle = appTitle,
        installedVersion = state.currentVersion,
        buildLabel = buildLabel,
        channel = if (state.isDevBuild) UpdateChannel.DEV else state.channel,
        phase = phase,
        availableVersion = state.release?.version,
        availableReleaseDate = state.release?.publishedAt?.takeIf { it.isNotBlank() },
        downloadSizeLabel = downloadSizeLabel,
        sha256Short = state.release?.sha256?.take(12),
        sha256Full = state.release?.sha256,
        sourceLabel = state.source,
        stale = state.stale,
        progressPercent = state.progress,
        downloadedBytes = state.downloadedBytes,
        totalBytes = state.totalBytes,
        speedBytesPerSec = state.speedBytesPerSec,
        etaSeconds = state.etaSeconds,
        waitingForNetwork = state.waitingForNetwork,
        permissionNeeded = permissionNeeded,
        statusMessage = state.message,
        warningMessage = state.abiWarningMessage,
        changelogMarkdown = state.changelog,
        changelogEntries = state.changelogEntries,
        items = mappedFleet + extraSystemItems,
        isCheckingItems = isCheckingFleet,
        isGerman = isGerman,
        settings = settings,
    )
}
