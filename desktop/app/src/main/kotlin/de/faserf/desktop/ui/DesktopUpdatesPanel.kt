// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import de.faserf.desktop.DesktopProjectIdentity
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.updates.DesktopAutoUpdatePolicy
import de.faserf.desktop.updates.DesktopUpdateChannel
import de.faserf.desktop.updates.DesktopUpdatePhase
import de.faserf.updater.ChangelogParser
import de.faserf.updater.UpdateAutoPolicy
import de.faserf.updater.UpdateCenterPhase
import de.faserf.updater.UpdateCenterState
import de.faserf.updater.UpdateNotifyMode
import de.faserf.updater.UpdateSettingsState
import de.faserf.updater.ui.shared.UnifiedUpdateCenter
import de.faserf.updater.ui.shared.formatUpdateBytes
import de.faserf.desktop.i18n.tr

/**
 * Unified Desktop Update Center delegating all layout & Settings side-sheet UX to
 * `FaserF/repo-template`'s shared Compose Multiplatform [UnifiedUpdateCenter].
 */
@Composable
internal fun DesktopUpdatesPanel(controller: DesktopAppController) {
    val appState by controller.state.collectAsState()
    val prefs = appState.preferences
    val upd by controller.updateManager.state.collectAsState()
    val clipboard = LocalClipboardManager.current
    var statusNote by remember { mutableStateOf<String?>(null) }

    val phase = when (upd.phase) {
        DesktopUpdatePhase.IDLE -> UpdateCenterPhase.IDLE
        DesktopUpdatePhase.CHECKING -> UpdateCenterPhase.CHECKING
        DesktopUpdatePhase.UP_TO_DATE -> UpdateCenterPhase.UP_TO_DATE
        DesktopUpdatePhase.AVAILABLE -> UpdateCenterPhase.AVAILABLE
        DesktopUpdatePhase.DOWNLOADING -> UpdateCenterPhase.DOWNLOADING
        DesktopUpdatePhase.VERIFYING -> UpdateCenterPhase.VERIFYING
        DesktopUpdatePhase.READY -> UpdateCenterPhase.READY
        DesktopUpdatePhase.COUNTDOWN_INSTALL -> UpdateCenterPhase.COUNTDOWN_INSTALL
        DesktopUpdatePhase.INSTALLING -> UpdateCenterPhase.INSTALLING
        DesktopUpdatePhase.ERROR -> UpdateCenterPhase.ERROR
    }

    val entries = remember(upd.available?.changelogMarkdown) {
        upd.available?.changelogMarkdown?.takeIf { it.isNotBlank() }?.let { ChangelogParser.parseMarkdown(it) }.orEmpty()
    }
    val sizeLabel = upd.available?.sizeBytes?.takeIf { it > 0L }?.let { formatUpdateBytes(it) }
    val settingsState = UpdateSettingsState(
        channel = upd.channel.toShared(),
        checkIntervalHours = upd.checkIntervalHours,
        autoPolicy = UpdateAutoPolicy.fromWire(upd.autoPolicy.wire),
        notifyMode = UpdateNotifyMode.fromWire(prefs.updateNotifyMode),
        notificationPermissionGranted = true,
        deferDuringPlayback = prefs.updateDeferDuringPlayback,
        silentInstallEnabled = prefs.updateSilentInstall,
        silentInstallAvailable = true,
        ignoredVersion = prefs.updateSkippedVersion.takeIf { it.isNotBlank() },
        customRepo = prefs.updateCustomRepo,
        customFeedUrl = prefs.updateFeedUrl,
        showCustomRepoFields = true,
        showAddSourceAction = false,
        showMeteredGuard = false,
        isGerman = false,
    )
    val centerState = UpdateCenterState(
        appTitle = "${DesktopProjectIdentity.displayName} Updates",
        installedVersion = upd.currentVersion,
        channel = upd.channel.toShared(),
        phase = phase,
        availableVersion = upd.available?.version,
        availableReleaseDate = upd.available?.publishedAt,
        downloadSizeLabel = sizeLabel,
        sha256Short = upd.available?.sha256?.take(12),
        sha256Full = upd.available?.sha256,
        progressPercent = (upd.progress * 100f).toInt().coerceIn(0, 100),
        downloadedBytes = upd.downloadedBytes,
        totalBytes = upd.totalBytes,
        countdownSeconds = upd.countdownSeconds,
        statusMessage = statusNote ?: upd.message,
        changelogMarkdown = upd.available?.changelogMarkdown,
        changelogEntries = entries,
        isGerman = false,
        settings = settingsState,
    )

    val triggerCheck: () -> Unit = {
        statusNote = null
        controller.updateManager.checkNow(userInitiated = true, replaceInFlight = true)
    }
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = triggerCheck,
                modifier = Modifier.testTag("action/update.check"),
            ) {
                Text(tr("desk_ui_check_updates"))
            }
        }
        UnifiedUpdateCenter(
            state = centerState,
            modifier = Modifier.fillMaxWidth().height(560.dp),
            isTv = false,
            showTopBar = false,
            onBack = null,
            onCheckAll = triggerCheck,
            onDownloadOrInstall = { controller.updateManager.downloadAndInstall(installAfterDownload = true) },
            onInstallReady = { controller.updateManager.downloadAndInstall(installAfterDownload = true) },
            onCancel = { controller.updateManager.cancelActiveOperation() },
            onUpdateItem = {},
            onUpdateAllItems = {},
            onSelectChannel = { ch -> controller.updateManager.setChannel(DesktopUpdateChannel.fromShared(ch)) },
            onSelectCadenceHours = { hrs -> controller.updateManager.setCheckIntervalHours(hrs) },
            onSelectAutoPolicy = { policy -> controller.updateManager.setAutoPolicy(DesktopAutoUpdatePolicy.fromWire(policy.wire)) },
            onSelectNotifyMode = { mode -> controller.updatePreferences { it.copy(updateNotifyMode = mode.wire) } },
            onToggleDeferPlayback = { enabled -> controller.updatePreferences { it.copy(updateDeferDuringPlayback = enabled) } },
            onToggleSilentInstall = { enabled -> controller.updatePreferences { it.copy(updateSilentInstall = enabled) } },
            onSnooze = { controller.updateManager.snoozeFor24Hours() },
            onSkipAvailable = { controller.updateManager.skipAvailableVersion() },
            onResetIgnoredVersion = { controller.updatePreferences { it.copy(updateSkippedVersion = "") } },
            onSaveCustomEndpoints = { repo, feed ->
                controller.updatePreferences { it.copy(updateCustomRepo = repo, updateFeedUrl = feed) }
                statusNote = "Saved update endpoints"
            },
            onCopySha256 = { sha ->
                clipboard.setText(AnnotatedString(sha))
                statusNote = "Copied SHA-256: ${sha.take(16)}…"
            },
            onOpenReleasesPage = { statusNote = openSettingsUri(DesktopAboutMetadata.releasesUrl()) },
        )
    }
}
