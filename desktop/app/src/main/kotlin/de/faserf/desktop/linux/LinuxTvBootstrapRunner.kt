// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.linux

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import de.faserf.cast.receivers.IncomingExternalCastEvent
import de.faserf.desktop.Cli
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopProjectIdentity
import de.faserf.desktop.LinuxAppWindow
import de.faserf.desktop.cast.DesktopExternalCastHost
import de.faserf.desktop.cast.DesktopQrPairingController
import de.faserf.desktop.companion.DesktopCompanionServer
import de.faserf.desktop.desktopDeviceIdentity
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.state.buildRemoteSettingsProvider
import de.faserf.desktop.state.buildUpdatesJsonArray
import de.faserf.desktop.state.dispatchTvRemoteAction
import de.faserf.desktop.state.installUpdateById
import de.faserf.desktop.state.seekAbsolute
import de.faserf.remotesettings.RemoteSettingsMutationRequest
import de.faserf.desktop.ui.DesktopShell
import de.faserf.desktop.ui.tv.LinuxTvHostWiring
import de.faserf.tvshell.CastReceiverConfig
import de.faserf.tvshell.TvOperatingMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Modular Linux TV OS & HA Add-on runtime runner extracted from `Main.kt`.
 * Wires Wayland Skiko window, Companion `:8765`, zero-touch QR pairing, and multi-protocol Cast receivers.
 */
internal fun runLinuxTvSession(
    cli: Cli,
    controller: DesktopAppController,
    bootstrapCfg: TvOsBootstrapConfig?,
    appScope: CoroutineScope,
) {
    val identity = desktopDeviceIdentity()
    val linuxRuntime = LinuxTvRuntime(
        onRemoteAction = { action -> controller.dispatchTvRemoteAction(action) },
        kioskBrowser = cli.kioskBrowser,
        idleSleepMinutes = bootstrapCfg?.idleSleepMinutes ?: controller.state.value.preferences.idleSleepMinutes,
        isPlaybackActive = { controller.state.value.playback != null },
    )
    controller.linuxTvRuntime = linuxRuntime

    val castDispatcher = de.faserf.desktop.cast.DesktopVirtualAppCastDispatcher(
        controller = controller,
        onWakeWindow = { linuxRuntime.wake("external-cast") },
        onReturnToAmbient = {
            controller.stopPlayback()
            controller.navigate(DesktopRoute.HUB)
        },
    )

    val externalCastHost = DesktopExternalCastHost(
        dataDir = DesktopCache.dataDirectory().toFile(),
        deviceNameProvider = { controller.state.value.preferences.receiverName.ifBlank { "Cevlon Linux TV" } },
        initialYoutubeScreenIdProvider = { controller.state.value.preferences.youtubeScreenId },
        onYoutubeScreenIdAllocated = { freshId ->
            controller.updatePreferences { it.copy(youtubeScreenId = freshId) }
        },
        playbackStateProvider = { castDispatcher.currentPlaybackState() },
        onEvent = { ev -> castDispatcher.dispatch(ev) },
    )

    val qrPairing = DesktopQrPairingController(
        hubUrlProvider = { controller.state.value.preferences.resolvedMediaHubBaseUrl },
        companionPortProvider = { controller.state.value.preferences.companionPort },
        deviceNameProvider = { controller.state.value.preferences.receiverName.ifBlank { "Cevlon Linux TV" } },
        onProvisioned = { res ->
            controller.updatePreferences { p ->
                p.copy(
                    castOnlyMode = res.operatingMode == TvOperatingMode.CAST_ONLY,
                    launcherAccountBaseUrl = res.hubUrl.ifBlank { p.launcherAccountBaseUrl },
                    mediaHubBaseUrl = res.hubUrl.ifBlank { p.mediaHubBaseUrl },
                    haUrl = res.haUrl.ifBlank { p.haUrl },
                    receiverName = res.deviceName.ifBlank { p.receiverName },
                    setupCompleted = true,
                )
            }
            if (res.hubToken.isNotBlank()) controller.saveSecret("launcher_bearer_token", res.hubToken)
            if (res.haToken.isNotBlank()) controller.saveHaToken(res.haToken)
        },
    )

    fun currentReceiverConfig(): CastReceiverConfig {
        val p = controller.state.value.preferences
        return CastReceiverConfig(
            castOnlyMode = p.castOnlyMode,
            spotifyConnectEnabled = p.spotifyConnectEnabled,
            youtubeLoungeEnabled = p.youtubeLoungeEnabled,
            dlnaDmrEnabled = p.dlnaDmrEnabled,
            airplayEnabled = p.airplayEnabled,
            screenMirrorEnabled = p.screenMirrorEnabled,
        )
    }

    val linuxDeviceId = identity.deviceName?.lowercase()?.replace(Regex("[^a-z0-9]+"), "-")?.takeIf { it.isNotBlank() } ?: "cevlon-linux-tv"
    val remoteSettingsProvider = controller.buildRemoteSettingsProvider(
        deviceId = linuxDeviceId,
        deviceName = controller.state.value.preferences.receiverName.ifBlank { "Cevlon Linux TV" },
        isLinux = true,
    )
    val linuxCompanion = DesktopCompanionServer(
        port = controller.state.value.preferences.companionPort,
        deviceId = linuxDeviceId,
        deviceName = controller.state.value.preferences.receiverName.ifBlank { "Cevlon Linux TV" },
        deviceClass = "linux_tv",
        allowLanBind = cli.tvOs || bootstrapCfg?.allowLanCompanion != false,
        onProvisionLocalPair = { json -> qrPairing.applyLocalProvision(json) },
        onWsCastFrame = { raw -> externalCastHost.handleWsCastFrame(raw) },
        onRemoteKey = { key -> controller.dispatchTvRemoteAction(key) },
        onUpdatesQuery = { controller.buildUpdatesJsonArray() },
        onUpdateCheck = { controller.updateManager.checkNow(userInitiated = true, replaceInFlight = true) },
        onUpdateInstall = { id, version -> controller.installUpdateById(id, version) },
        onRemoteSettingsSchema = { remoteSettingsProvider.buildSchema().toJson() },
        onRemoteSettingsMutate = { body -> remoteSettingsProvider.applyMutation(RemoteSettingsMutationRequest.fromJson(body)).toJson() },
        onSettingsSnapshot = {
            val p = controller.state.value.preferences
            JSONObject()
                .put("cast_only_mode", p.castOnlyMode)
                .put("enable_spotify_connect", p.spotifyConnectEnabled)
                .put("enable_youtube_lounge", p.youtubeLoungeEnabled)
                .put("enable_dlna_dmr", p.dlnaDmrEnabled)
                .put("enable_airplay", p.airplayEnabled)
        },
        onSettingsPatch = { patch ->
            controller.updatePreferences { p ->
                p.copy(
                    castOnlyMode = patch.optBoolean("cast_only_mode", p.castOnlyMode),
                    spotifyConnectEnabled = patch.optBoolean("enable_spotify_connect", p.spotifyConnectEnabled),
                    youtubeLoungeEnabled = patch.optBoolean("enable_youtube_lounge", p.youtubeLoungeEnabled),
                    dlnaDmrEnabled = patch.optBoolean("enable_dlna_dmr", p.dlnaDmrEnabled),
                    airplayEnabled = patch.optBoolean("enable_airplay", p.airplayEnabled),
                )
            }
            externalCastHost.applyConfig(currentReceiverConfig())
            JSONObject().put("ok", true)
        },
    )

    LinuxTvHostWiring.qrPairing = qrPairing
    LinuxTvHostWiring.externalCastHost = externalCastHost
    LinuxTvHostWiring.localPinProvider = { linuxCompanion.currentPin() }

    val linuxWindow = LinuxAppWindow(
        initialTitle = DesktopProjectIdentity.displayName,
        startFullscreen = cli.fullscreen || cli.tvOs,
    )
    val closedOnce = AtomicBoolean(false)
    fun closeLinux() {
        if (!closedOnce.compareAndSet(false, true)) return
        runCatching { qrPairing.stop() }
        runCatching { externalCastHost.close() }
        runCatching { linuxCompanion.stop() }
        runCatching { linuxRuntime.close() }
        runCatching { controller.close() }
        runCatching { appScope.cancel() }
    }
    linuxWindow.setOnClose(::closeLinux)
    try {
        linuxWindow.run {
            LaunchedEffect(cli.link) {
                linuxRuntime.start()
                linuxRuntime.powerManager.start(appScope)
                runCatching { linuxCompanion.start() }
                externalCastHost.applyConfig(currentReceiverConfig())
                appScope.launch(Dispatchers.IO) {
                    while (!closedOnce.get()) {
                        delay(5_000L)
                        runCatching { castDispatcher.tickReturnPolicy(externalCastHost) }
                    }
                }
                if (cli.forceOobe || !controller.state.value.preferences.setupCompleted) {
                    qrPairing.startSession(appScope, localPin = linuxCompanion.currentPin())
                }
                controller.start(initialDeepLink = cli.link)
            }
            DisposableEffect(Unit) { onDispose { closeLinux() } }
            DesktopShell(
                controller = controller,
                onToggleFullscreen = { linuxWindow.toggleFullscreen() },
                forceOobe = cli.forceOobe,
            )
        }
    } finally {
        closeLinux()
    }
}
