// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import app.flick.tv.BuildConfig
import app.flick.tv.R
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.hamqtt.FleetUpdateOrchestrator
import de.faserf.notify.android.NotificationPermissionStep
import de.faserf.notify.android.UpdateNotificationPermissionHelper
import de.faserf.updater.BuiltInUpdateCatalog
import de.faserf.updater.FaserfGithubLinks
import de.faserf.updater.LocalNetworkGuard
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.UpdateAutoPolicy
import de.faserf.updater.UpdateNotifyMode
import de.faserf.updater.UpdatePolicyRules
import de.faserf.updater.UpdatePreferencesStore
import de.faserf.updater.UpdateRowItem
import de.faserf.updater.UpdateSettingsState
import de.faserf.updater.ui.AddCustomSourceDialog
import de.faserf.updater.ui.OtaMeteredConfirmDialog
import de.faserf.updater.ui.shared.UnifiedUpdateCenter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Single centralized Update Center host for Android TV & Phone, delegating all rendering to
 * `repo-template`'s shared Compose Multiplatform [UnifiedUpdateCenter].
 */
@Composable
internal fun UpdatesOverlayContent(
    ecoCfg: FaserfRuntimeConfig,
    updateController: UpdateController?,
    updateState: UpdateState,
    scope: CoroutineScope,
    @Suppress("UNUSED_PARAMETER") initialTabIndex: Int = UpdatesDeepLinkState.pendingTabIndex,
    focusChangelog: Boolean = UpdatesDeepLinkState.pendingFocusChangelog,
    dismissOverlay: () -> Unit,
    openAndroid: (Intent) -> Unit,
    openDocsUrl: (String) -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val configuration = LocalConfiguration.current
    val isGerman = remember(configuration) { configuration.locales[0].language.equals("de", ignoreCase = true) }
    val isTv = remember(context, ecoCfg.formFactorOverride) {
        BuildConfig.TV_ONLY || !DeviceModeHelper.isPhoneMode(context, ecoCfg.formFactorOverride)
    }

    val prefs = remember(context) { UpdatePreferencesStore(context) }
    val otaSettings = remember(context) { LauncherOtaSettings(context) }
    val fleet = remember(context) { FleetUpdateOrchestrator.getOrCreate(context) }
    val fleetItems by fleet.allItems.collectAsState()
    val checkingFleet by fleet.isChecking.collectAsState()
    val installedApps = remember(fleet) { fleet.installedAppSummaries() }

    var settingsTick by remember { mutableIntStateOf(0) }
    var showMeteredDialog by remember { mutableStateOf(false) }
    var showAddSourceDialog by remember { mutableStateOf(false) }
    var pendingUninstallRetryItem by remember { mutableStateOf<ManagedUpdateItem?>(null) }
    var awaitingUninstallItem by remember { mutableStateOf<ManagedUpdateItem?>(null) }
    var localNetNeeded by remember { mutableStateOf(LocalNetworkGuard.needsPermission(context)) }
    var notifGranted by remember { mutableStateOf(UpdateNotificationPermissionHelper.isGranted(context)) }

    val uninstallLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        val target = awaitingUninstallItem
        awaitingUninstallItem = null
        if (target != null && target.packageName.isNotBlank()) {
            val stillInstalled = runCatching {
                context.packageManager.getPackageInfo(target.packageName, 0)
            }.isSuccess
            if (!stillInstalled) {
                scope.launch { fleet.runUpdate(target, backup = fleet.haOptionsProvider().backupBeforeUpdate) }
            }
        }
    }

    val localNetLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        localNetNeeded = LocalNetworkGuard.needsPermission(context)
        if (granted) scope.launch { fleet.checkAll() }
    }

    LaunchedEffect(Unit) { UpdatesDeepLinkState.consume() }
    LaunchedEffect(updateController) {
        if (updateController != null && updateState.phase == UpdatePhase.Idle) updateController.check()
    }
    LaunchedEffect(fleet) {
        if (fleetItems.isEmpty()) fleet.checkAll()
    }

    fun launchSystemIntent(primary: Intent, fallback: Intent?, label: String) {
        val ok = runCatching { context.startActivity(primary.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        if (!ok && fallback != null) {
            runCatching { context.startActivity(fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { onMessage("Unable to open $label") }
        } else if (!ok) {
            onMessage("Unable to open $label")
        }
    }

    val systemShortcutRows = remember(context, isGerman) {
        listOf(
            UpdateRowItem(
                id = "sys_android_os",
                title = if (isGerman) "Android System-Update" else "Android System Update",
                subtitle = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · Patch ${Build.VERSION.SECURITY_PATCH}",
                categoryId = "system",
                categoryLabel = "System & Play",
                sourceLabel = "OS",
                supportsOpenUrl = true,
                releaseUrl = "system://os",
            ),
            UpdateRowItem(
                id = "sys_play_mainline",
                title = if (isGerman) "Google Play Systemupdate" else "Google Play System Update",
                subtitle = if (isGerman) "Project Mainline Module" else "Project Mainline modules",
                categoryId = "system",
                categoryLabel = "System & Play",
                sourceLabel = "Mainline",
                supportsOpenUrl = true,
                releaseUrl = "system://mainline",
            ),
            UpdateRowItem(
                id = "sys_play_store",
                title = if (isGerman) "Google Play Store Updates" else "Google Play Store Updates",
                subtitle = if (isGerman) "Apps & Updates verwalten" else "Manage installed Play Store apps",
                categoryId = "system",
                categoryLabel = "System & Play",
                sourceLabel = "Play",
                supportsOpenUrl = true,
                releaseUrl = "system://play",
            ),
        )
    }

    val silentEngine = remember(context) { updateController?.silentInstallEngine() }
    val channel = remember(settingsTick, updateState.channel) {
        if (UpdatePreferencesStore.isPrereleaseVersion(updateState.currentVersion)) {
            de.faserf.updater.UpdateChannel.DEV
        } else {
            otaSettings.channel
        }
    }
    val settingsState = remember(settingsTick, channel, notifGranted, localNetNeeded, updateState.ignoredVersion, isGerman) {
        UpdateSettingsState(
            channel = channel,
            channelLockedReason = if (UpdatePreferencesStore.isPrereleaseVersion(updateState.currentVersion)) {
                if (isGerman) "Dev-Build folgt automatisch dem Dev-Kanal" else "Dev builds automatically track the Dev channel"
            } else null,
            checkIntervalHours = otaSettings.checkIntervalHours,
            autoPolicy = UpdateAutoPolicy.fromWire(otaSettings.autoUpdatePolicy.wire),
            notifyMode = UpdateNotifyMode.fromWire(otaSettings.notifyMode.wire),
            notificationPermissionGranted = notifGranted,
            deferDuringPlayback = otaSettings.deferDuringPlayback,
            silentInstallEnabled = otaSettings.silentInstallEnabled,
            silentInstallAvailable = silentEngine != null,
            silentInstallEngineLabel = silentEngine,
            wifiOnlyMeteredGuard = prefs.wifiOnlyMeteredGuard,
            localNetworkPermissionNeeded = Build.VERSION.SDK_INT >= 37 && localNetNeeded,
            ignoredVersion = prefs.ignoredVersion,
            showAddSourceAction = true,
            showMeteredGuard = true,
            isGerman = isGerman,
        )
    }

    val sizeLabel = updateState.release?.let { Formatter.formatShortFileSize(context, it.size) }
    val permNeeded = updateState.phase == UpdatePhase.Ready && !context.packageManager.canRequestPackageInstalls()
    val centerState = remember(updateState, fleetItems, systemShortcutRows, checkingFleet, settingsState, sizeLabel, permNeeded) {
        mapToUpdateCenterState(
            appTitle = if (isGerman) "System & Updates" else "System & Updates",
            state = updateState.copy(channel = channel),
            buildLabel = "${BuildConfig.TARGET_ABI}${if (BuildConfig.FULL_FLEET) " · fullFleet" else ""}",
            downloadSizeLabel = sizeLabel,
            permissionNeeded = permNeeded,
            fleetItems = fleetItems,
            extraSystemItems = systemShortcutRows,
            isCheckingFleet = checkingFleet,
            settings = settingsState,
            isGerman = isGerman,
        )
    }

    UnifiedUpdateCenter(
        state = centerState,
        isTv = isTv,
        focusChangelog = focusChangelog,
        bottomContentPadding = 40.dp + de.faserf.designsystem.components.LocalBottomBarInsetDp.current,
        onBack = dismissOverlay,
        onCheckAll = {
            updateController?.check(replaceInFlight = true)
            scope.launch { fleet.checkAll() }
            onMessage(if (isGerman) "Suche nach Updates…" else "Checking for updates…")
        },
        onDownloadOrInstall = {
            if (updateController != null && updateController.needsMeteredConfirmation()) {
                showMeteredDialog = true
            } else {
                updateController?.downloadAndInstall(onPermissionRequired = openAndroid)
            }
        },
        onInstallReady = { updateController?.install(onPermissionRequired = openAndroid) },
        onCancel = { updateController?.cancel() },
        onUpdateItem = { row ->
            val managed = row.payload as? ManagedUpdateItem ?: return@UnifiedUpdateCenter
            if (managed.phase == de.faserf.updater.InstallPhase.FAILED && managed.error.startsWith("[signature]") && managed.packageName.isNotBlank()) {
                pendingUninstallRetryItem = managed
            } else {
                scope.launch { fleet.runUpdate(managed, backup = fleet.haOptionsProvider().backupBeforeUpdate) }
            }
        },
        onUpdateAllItems = { rows ->
            val targets = rows.mapNotNull { it.payload as? ManagedUpdateItem }
            scope.launch { targets.forEach { fleet.runUpdate(it) } }
            if (targets.isNotEmpty()) onMessage("Started ${targets.size} update(s)")
        },
        onCancelItem = { row ->
            val managed = row.payload as? ManagedUpdateItem ?: return@UnifiedUpdateCenter
            updateController?.cancel()
            scope.launch {
                runCatching { fleet.haClient.callUpdateService("cancel", managed.id) }
                    .onFailure { FaserfLogger.w("UpdatesOverlay", "Cancel failed for ${managed.id}", it) }
            }
            onMessage(resources.getString(R.string.update_cancelled, managed.title))
        },
        onSkipItem = { row ->
            val managed = row.payload as? ManagedUpdateItem ?: return@UnifiedUpdateCenter
            scope.launch { fleet.skipItem(managed) }
        },
        onClearSkipItem = { row ->
            val managed = row.payload as? ManagedUpdateItem ?: return@UnifiedUpdateCenter
            scope.launch { fleet.clearSkipItem(managed) }
        },
        onOpenItemUrl = { row ->
            when (row.releaseUrl) {
                "system://os" -> launchSystemIntent(Intent("android.settings.SYSTEM_UPDATE_SETTINGS"), Intent(Settings.ACTION_DEVICE_INFO_SETTINGS), "Android System Update")
                "system://mainline" -> launchSystemIntent(Intent("android.settings.MODULE_UPDATE_SETTINGS"), Intent(Settings.ACTION_SECURITY_SETTINGS), "Play System Update")
                "system://play" -> launchSystemIntent(
                    Intent(Intent.ACTION_VIEW, Uri.parse("market://myapps")),
                    context.packageManager.getLaunchIntentForPackage(BuiltInUpdateCatalog.PKG_PLAY_STORE),
                    "Google Play Store",
                )
                else -> if (row.releaseUrl.isNotBlank()) openDocsUrl(row.releaseUrl)
            }
        },
        onSelectChannel = { ch ->
            val nextHrs = updateController?.setChannel(ch) ?: otaSettings.setChannel(ch)
            settingsTick++
            onMessage("${UpdatePolicyRules.channelLabel(ch, isGerman)} · ${UpdatePolicyRules.cadenceLabel(nextHrs, isGerman)}")
        },
        onSelectCadenceHours = { hrs ->
            otaSettings.checkIntervalHours = hrs
            LauncherOtaScheduler.reschedule(context)
            settingsTick++
        },
        onSelectAutoPolicy = { policy ->
            otaSettings.autoUpdatePolicy = LauncherAutoUpdatePolicy.fromWire(policy.wire)
            settingsTick++
        },
        onSelectNotifyMode = { mode ->
            val next = LauncherNotifyMode.fromWire(mode.wire)
            otaSettings.notifyMode = next
            prefs.backgroundNotificationsEnabled = next != LauncherNotifyMode.SILENT
            LauncherOtaScheduler.reschedule(context)
            settingsTick++
        },
        onToggleDeferPlayback = { enabled ->
            otaSettings.deferDuringPlayback = enabled
            settingsTick++
        },
        onToggleSilentInstall = { enabled ->
            otaSettings.silentInstallEnabled = enabled
            settingsTick++
        },
        onToggleMeteredGuard = { enabled ->
            prefs.wifiOnlyMeteredGuard = enabled
            LauncherOtaScheduler.reschedule(context)
            settingsTick++
        },
        onRequestNotificationPermission = {
            val activity = UpdateForegroundCoordinator.currentActivity() ?: return@UnifiedUpdateCenter
            when (UpdateNotificationPermissionHelper.currentStep(activity)) {
                NotificationPermissionStep.REQUEST_SYSTEM -> UpdateNotificationPermissionHelper.requestSystemPrompt(activity)
                NotificationPermissionStep.SHOW_RATIONALE -> AlertDialog.Builder(activity)
                    .setTitle(de.faserf.updater.ui.R.string.update_settings_bg_notifs_title)
                    .setMessage(de.faserf.updater.ui.R.string.update_settings_bg_notifs_summary)
                    .setPositiveButton(android.R.string.ok) { _, _ -> UpdateNotificationPermissionHelper.requestSystemPrompt(activity) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                NotificationPermissionStep.OPEN_SETTINGS -> UpdateNotificationPermissionHelper.openAppNotificationSettings(activity)
                else -> Unit
            }
            notifGranted = UpdateNotificationPermissionHelper.isGranted(context)
        },
        onRequestLocalNetworkPermission = {
            localNetLauncher.launch(LocalNetworkGuard.PERMISSION_ACCESS_LOCAL_NETWORK)
        },
        onRequestPermission = {
            openAndroid(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
        },
        onSnooze = {
            updateController?.snoozeAvailableVersion(24)
            onMessage(if (isGerman) "Update für 24h zurückgestellt" else "Update snoozed for 24h")
        },
        onSkipAvailable = {
            updateController?.ignoreAvailableVersion()
            settingsTick++
            onMessage("Skipped v${updateState.release?.version.orEmpty()}")
        },
        onResetIgnoredVersion = {
            updateController?.resetIgnoredVersion()
            settingsTick++
        },
        onAddCustomSource = { showAddSourceDialog = true },
        onCopySha256 = { sha ->
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("SHA-256", sha))
            onMessage("Copied SHA-256")
        },
        onOpenReleasesPage = { openDocsUrl(FaserfGithubLinks.releasesUrl(ecoCfg.launcherRepo)) },
    )

    pendingUninstallRetryItem?.let { mismatchItem ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingUninstallRetryItem = null },
            title = {
                androidx.compose.material3.Text(
                    if (isGerman) "Signaturschlüssel stimmt nicht überein" else "Signing key mismatch",
                )
            },
            text = {
                androidx.compose.material3.Text(
                    if (isGerman) {
                        "${mismatchItem.title} (${mismatchItem.packageName}) ist mit einem anderen Schlüssel signiert. Vorhandene App deinstallieren und Update erneut installieren?"
                    } else {
                        "${mismatchItem.title} (${mismatchItem.packageName}) is signed with a different key. Uninstall the existing app and retry installing?"
                    },
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    pendingUninstallRetryItem = null
                    awaitingUninstallItem = mismatchItem
                    uninstallLauncher.launch(
                        Intent(Intent.ACTION_DELETE, Uri.parse("package:${mismatchItem.packageName}")),
                    )
                }) {
                    androidx.compose.material3.Text(
                        if (isGerman) "Deinstallieren & erneut versuchen" else "Uninstall & retry",
                    )
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { pendingUninstallRetryItem = null }) {
                    androidx.compose.material3.Text(if (isGerman) "Abbrechen" else "Cancel")
                }
            },
        )
    }

    if (showMeteredDialog) {
        OtaMeteredConfirmDialog(
            sizeLabel = sizeLabel,
            onConfirm = {
                showMeteredDialog = false
                updateController?.downloadAndInstall(onPermissionRequired = openAndroid, ignoreMetered = true)
            },
            onDismiss = { showMeteredDialog = false },
        )
    }

    if (showAddSourceDialog) {
        AddCustomSourceDialog(
            installedApps = installedApps,
            onAdd = { src ->
                showAddSourceDialog = false
                fleet.addAndSyncCustomSource(src)
                scope.launch { fleet.checkAll() }
                onMessage("Added ${src.name}")
            },
            onDismiss = { showAddSourceDialog = false },
        )
    }
}

/** Lightweight transient holder passing deep-link query params (`?tab=fleet&changelog=1`) into the Updates hub. */
object UpdatesDeepLinkState {
    @Volatile var pendingTabIndex: Int = 0
    @Volatile var pendingFocusChangelog: Boolean = false

    fun set(tabParam: String?, changelogParam: String?) {
        pendingTabIndex = when (tabParam?.lowercase()) {
            "fleet", "apps" -> 1
            "sources", "settings" -> 2
            else -> 0
        }
        pendingFocusChangelog = changelogParam == "1" || changelogParam.equals("true", ignoreCase = true)
    }

    fun consume() {
        pendingTabIndex = 0
        pendingFocusChangelog = false
    }
}
