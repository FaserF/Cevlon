// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Intent
import android.provider.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.home.LauncherTab
import app.flick.tv.settings.UnifiedFaserfSettingsHost
import de.faserf.cast.transport.CastPairingRequest
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.TuningConfig
import de.faserf.pluginstore.PluginStoreAdaptiveHost
import de.faserf.pluginstore.PluginStoreTab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
internal fun FaserfSettingsOverlayRoute(
    ecosystem: FaserfEcosystemHost,
    tuning: TuningConfig,
    cinemaSettings: de.faserf.cinemaproto.settings.CinemaSettings,
    updateState: app.flick.tv.updates.UpdateState,
    castBoundPort: Int,
    pairedCastPeers: List<de.faserf.cast.crypto.CastPairedPeer>,
    openAndroid: (Intent) -> Unit,
    onSelectTab: (LauncherTab) -> Unit,
    onResetDefaultLayout: () -> Unit,
    onTriggerBackup: () -> Unit,
    onTriggerRestore: () -> Unit,
    openDocsUrl: (String) -> Unit,
    onMessage: (String) -> Unit,
    dismissOverlay: () -> Unit,
    initialSectionId: String?,
    initialEntryId: String?,
    onOpenLocalOverlay: ((EcosystemOverlay) -> Unit)? = null,
) {
    val context = LocalContext.current
    val ambiStatus = remember(tuning.ambilightEnabled, tuning.ambilightProfile, ecosystem.ambilight) {
        val st = ecosystem.ambilightStatus()
        val ctrl = st.optString("controller", "Idle / HA Controlled")
        "$ctrl · ${st.optInt("budget_used")}/${st.optInt("budget_daily")}"
    }
    UnifiedFaserfSettingsHost(
        configStore = ecosystem.configStore,
        tuningStore = ecosystem.tuning,
        ambilightStatusText = ambiStatus,
        cinemaSettings = cinemaSettings,
        onUpdateCinemaSettings = { ecosystem.cinemaSettingsStore.update(it) },
        updateState = updateState,
        castBoundPort = castBoundPort,
        pairedCastPeers = pairedCastPeers,
        onUnpairCastPeer = { ecosystem.unpairCastPeer(it) },
        openIntent = openAndroid,
        onOpenCoreSettings = { ecosystem.closeOverlay(); onSelectTab(LauncherTab.ForYou) },
        onOpenRemote = { onOpenLocalOverlay?.invoke(EcosystemOverlay.TvRemote) ?: ecosystem.openOverlay(EcosystemOverlay.TvRemote) },
        onOpenMediaHub = { onOpenLocalOverlay?.invoke(EcosystemOverlay.Music) ?: ecosystem.openOverlay(EcosystemOverlay.Music) },
        onOpenCinema = { onOpenLocalOverlay?.invoke(EcosystemOverlay.Cinema()) ?: ecosystem.openOverlay(EcosystemOverlay.Cinema()) },
        onOpenVideo = { ecosystem.openVideoOrBridge() },
        onOpenStore = { onOpenLocalOverlay?.invoke(EcosystemOverlay.StoreAndPlugins()) ?: ecosystem.openOverlay(EcosystemOverlay.StoreAndPlugins()) },
        onOpenHermes = { onOpenLocalOverlay?.invoke(EcosystemOverlay.HermesAgent) ?: ecosystem.openOverlay(EcosystemOverlay.HermesAgent) },
        onOpenQrLogin = { onOpenLocalOverlay?.invoke(EcosystemOverlay.QrSsoLogin) ?: ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
        onOpenUpdates = { onOpenLocalOverlay?.invoke(EcosystemOverlay.Updates) ?: ecosystem.openOverlay(EcosystemOverlay.Updates, pushToBackStack = true) },
        onOpenScreensaverSettings = { openAndroid(Intent(Settings.ACTION_DREAM_SETTINGS)) },
        onResetDefaultLayout = onResetDefaultLayout,
        onTriggerBackup = onTriggerBackup,
        onTriggerRestore = onTriggerRestore,
        onAmbilightCalibrate = { ecosystem.triggerAmbilightCalibrate() },
        onAmbilightRestore = { ecosystem.triggerAmbilightRestore() },
        onOpenDocsUrl = openDocsUrl,
        onMessage = onMessage,
        onExit = dismissOverlay,
        initialSectionId = initialSectionId,
        initialEntryId = initialEntryId,
        soundscapeEngine = app.flick.tv.ui.components.LauncherSoundscapeHost.engine(context),
        onOpenWallpaperAndStyle = { onOpenLocalOverlay?.invoke(EcosystemOverlay.WallpaperAndStyle) ?: ecosystem.openOverlay(EcosystemOverlay.WallpaperAndStyle, pushToBackStack = true) },
        onOpenPwaManager = { onOpenLocalOverlay?.invoke(EcosystemOverlay.PwaManager) ?: ecosystem.openOverlay(EcosystemOverlay.PwaManager, pushToBackStack = true) },
    )
}

@Composable
internal fun FaserfStoreAndPluginsOverlayRoute(
    target: EcosystemOverlay.StoreAndPlugins,
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    isTv: Boolean,
    scope: CoroutineScope,
    openDocsUrl: (String) -> Unit,
    onMessage: (String) -> Unit,
    dismissOverlay: () -> Unit,
) {
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    LaunchedEffect(target.initialTab, target.initialPluginSlug) {
        if (!target.initialPluginSlug.isNullOrBlank()) {
            ecosystem.pluginStoreController.selectTab(PluginStoreTab.OFFICIAL)
            ecosystem.pluginStoreController.selectPlugin(target.initialPluginSlug)
        } else {
            target.initialTab?.takeIf { it.isNotBlank() }?.let { rawTab ->
                ecosystem.pluginStoreController.selectTab(PluginStoreTab.fromId(rawTab))
            }
        }
    }
    PluginStoreAdaptiveHost(
        controller = ecosystem.pluginStoreController,
        isTv = isTv,
        tvOnly = BuildConfig.TV_ONLY,
        initialPluginSlug = target.initialPluginSlug,
        initialInstallRepoUrl = target.initialInstallRepoUrl,
        onBackHome = dismissOverlay,
        onSyncNow = { scope.launch { ecosystem.pluginStoreController.syncWithMediaHub() } },
        onExportedJson = { slug, jsonPayload ->
            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("$slug-config.json", jsonPayload))
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_SUBJECT, "$slug-config.json")
                putExtra(Intent.EXTRA_TEXT, jsonPayload)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(Intent.createChooser(share, "$slug-config.json").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { FaserfLogger.w("OverlayHost", "Share sheet failed for plugin JSON", it) }
            onMessage(resources.getString(R.string.store_export_copied, slug))
        },
        appsTabContent = {
            val appStorePlugin = ecosystem.pluginRuntime.appStorePlugin
            de.faserf.appstore.AppStoreScreen(
                plugin = appStorePlugin,
                embedded = true,
                initialAppId = target.initialAppId,
                morphePortalUrl = ecoCfg.morphePortalUrl.ifBlank { ecoCfg.mediaHubUrl },
                morpheFeedToken = ecoCfg.morphePortalToken,
                isMorpheActive = ecosystem.isPluginActive("morphe"),
                onInstallMorpheApp = { entry ->
                    val url = entry.downloadUrl.trim()
                    if (url.isBlank()) {
                        onMessage("No download URL for ${entry.appName}")
                    } else scope.launch {
                        if (url.startsWith("https://", ignoreCase = true)) {
                            val req = de.faserf.appstore.InstallRequest(
                                entry.packageName.ifBlank { entry.appName },
                                de.faserf.appstore.StoreBackend.GITHUB_RELEASES,
                                entry.appName,
                                versionName = entry.versionName,
                                downloadUrl = url,
                            )
                            val res = de.faserf.appstore.StorePackageInstallerBridge(context).downloadAndInstall(req, url)
                            onMessage("${entry.appName}: ${res.message}")
                            if (res.state == de.faserf.appstore.InstallState.FAILED) openDocsUrl(url)
                        } else {
                            openDocsUrl(url)
                            onMessage("Opened download for ${entry.appName}")
                        }
                    }
                },
                onAcceptGplayTos = {
                    val m = appStorePlugin.manifest
                    val opts = ecosystem.pluginStoreController.configStore.load(m).options.toMutableMap()
                    opts["gplayapi_tos_accepted"] = true
                    opts["enable_gplayapi"] = true
                    ecosystem.pluginStoreController.savePluginConfig(m.slug, opts)
                    onMessage(resources.getString(R.string.store_gplay_tos_accepted))
                },
            )
        },
    )
}

@Composable
internal fun FaserfOverlayChromeDialogs(
    pendingPairing: CastPairingRequest?,
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    isTv: Boolean,
) {
    pendingPairing?.let { req ->
        AlertDialog(
            onDismissRequest = { ecosystem.answerCastPairing(false) },
            title = { Text(stringResource(R.string.cast_pairing_title)) },
            text = { Text(stringResource(R.string.cast_pairing_body, req.peerName, req.verificationCode)) },
            confirmButton = { Button(onClick = { ecosystem.answerCastPairing(true) }) { Text(stringResource(R.string.cast_pairing_approve)) } },
            dismissButton = { TextButton(onClick = { ecosystem.answerCastPairing(false) }) { Text(stringResource(R.string.cast_pairing_reject)) } },
        )
    }
    val isPlayingHudFlow = remember(ecosystem.playbackController) {
        ecosystem.playbackController.uiState.map { it.isPlaying }.distinctUntilChanged()
    }
    val isPlayingHud by isPlayingHudFlow.collectAsStateWithLifecycle(initialValue = false)
    DebugHudOverlay(
        versionName = BuildConfig.VERSION_NAME,
        isTv = isTv,
        serverUrl = ecoCfg.mediaHubUrl,
        playbackLabel = if (isPlayingHud) "PLAY" else "IDLE",
    )
}
