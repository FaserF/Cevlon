// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import de.faserf.cast.receivers.IncomingExternalCastEvent
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.cast.DesktopExternalCastHost
import de.faserf.desktop.cast.DesktopQrPairingController
import de.faserf.desktop.companion.DesktopCompanionServer
import de.faserf.desktop.desktopDeviceIdentity
import de.faserf.desktop.shell.MonitorTargetMode
import de.faserf.desktop.shell.Win32DisplayAwake
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.state.buildRemoteSettingsProvider
import de.faserf.desktop.state.buildUpdatesJsonArray
import de.faserf.desktop.state.dispatchTvRemoteAction
import de.faserf.desktop.state.installUpdateById
import de.faserf.desktop.state.seekAbsolute
import de.faserf.remotesettings.RemoteSettingsMutationRequest
import de.faserf.desktop.ui.tv.LinuxTvHostWiring
import de.faserf.tvshell.AdaptiveUiMode
import de.faserf.tvshell.CastReceiverConfig
import de.faserf.tvshell.DesktopStartupMode
import de.faserf.tvshell.FullscreenMonitorTarget
import de.faserf.tvshell.TvOperatingMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Computed startup resolution for Windows desktop launches combining CLI overrides
 * with persisted [DesktopStartupMode] and fullscreen settings.
 */
data class WindowsLaunchPlan(
    val startupMode: DesktopStartupMode,
    val startFullscreen: Boolean,
    val enterCastOnly: Boolean,
    val enterTvMode: Boolean,
    val monitorTarget: FullscreenMonitorTarget,
    val rememberedOrigin: Pair<Int, Int>?,
) {
    companion object {
        fun resolve(
            cliTvOs: Boolean,
            cliCastOnly: Boolean,
            cliFullscreen: Boolean,
            cliUiModeOverride: String?,
            prefStartupMode: String,
            prefStartFullscreen: Boolean,
            prefMonitorTarget: String,
            rememberedX: Int,
            rememberedY: Int,
        ): WindowsLaunchPlan {
            val remembered = if (rememberedX != Int.MIN_VALUE && rememberedY != Int.MIN_VALUE) {
                rememberedX to rememberedY
            } else {
                null
            }
            val target = FullscreenMonitorTarget.fromWire(prefMonitorTarget)
            val explicitCli = cliCastOnly || cliTvOs || !cliUiModeOverride.isNullOrBlank()
            val mode = when {
                cliCastOnly -> DesktopStartupMode.CAST_ONLY
                cliTvOs -> DesktopStartupMode.TV_BIG_PICTURE
                cliUiModeOverride?.equals("tv", ignoreCase = true) == true -> DesktopStartupMode.TV_BIG_PICTURE
                cliUiModeOverride?.equals("desktop", ignoreCase = true) == true -> DesktopStartupMode.DESKTOP
                else -> DesktopStartupMode.fromWire(prefStartupMode)
            }
            val enterCastOnly = mode == DesktopStartupMode.CAST_ONLY
            val enterTvMode = enterCastOnly || mode == DesktopStartupMode.TV_BIG_PICTURE
            val fullscreen = cliFullscreen || cliCastOnly || cliTvOs || prefStartFullscreen
            return WindowsLaunchPlan(
                startupMode = mode,
                startFullscreen = fullscreen,
                enterCastOnly = enterCastOnly,
                enterTvMode = enterTvMode,
                monitorTarget = target,
                rememberedOrigin = remembered,
            )
        }
    }
}

/**
 * Modular Windows Big Picture & Cast-Only runtime coordinator.
 *
 * Mirrors `LinuxTvBootstrapRunner` so Windows hosts expose the exact same receiver stack
 * (Spotify Connect, YouTube Lounge MDX/DIAL, DLNA DMR, `/ws/cast` Screen Mirror),
 * Companion `:8765`, Zero-Touch QR pairing, and display wake-lock management.
 */
internal class WindowsCastAndBigPictureRuntime(
    private val controller: DesktopAppController,
    private val onWakeWindow: () -> Unit,
    private val onEnterFullscreen: (MonitorTargetMode, Pair<Int, Int>?) -> Unit,
    private val onExitFullscreenIfAuto: () -> Unit,
) : Closeable {
    private val closed = AtomicBoolean(false)
    @Volatile private var returnPolicyJob: Job? = null
    @Volatile var autoEnteredFullscreen: Boolean = false
        private set

    private val castDispatcher = de.faserf.desktop.cast.DesktopVirtualAppCastDispatcher(
        controller = controller,
        onWakeWindow = onWakeWindow,
        onReturnToAmbient = {
            controller.stopPlayback()
            controller.navigate(DesktopRoute.HUB)
        },
    )

    val externalCastHost: DesktopExternalCastHost = DesktopExternalCastHost(
        dataDir = DesktopCache.dataDirectory().toFile(),
        deviceNameProvider = { controller.state.value.preferences.receiverName.ifBlank { "Cevlon Windows PC" } },
        initialYoutubeScreenIdProvider = { controller.state.value.preferences.youtubeScreenId },
        onYoutubeScreenIdAllocated = { freshId ->
            controller.updatePreferences { it.copy(youtubeScreenId = freshId) }
        },
        playbackStateProvider = { castDispatcher.currentPlaybackState() },
        onEvent = { ev -> castDispatcher.dispatch(ev) },
    )

    val qrPairing: DesktopQrPairingController = DesktopQrPairingController(
        hubUrlProvider = { controller.state.value.preferences.resolvedMediaHubBaseUrl },
        companionPortProvider = { controller.state.value.preferences.companionPort },
        deviceNameProvider = { controller.state.value.preferences.receiverName.ifBlank { "Cevlon Windows PC" } },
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

    private val identity = desktopDeviceIdentity()
    private val companionDeviceId = identity.deviceName?.lowercase()?.replace(Regex("[^a-z0-9]+"), "-")?.takeIf { it.isNotBlank() } ?: "cevlon-windows-pc"
    private val remoteSettingsProvider = controller.buildRemoteSettingsProvider(
        deviceId = companionDeviceId,
        deviceName = controller.state.value.preferences.receiverName.ifBlank { "Cevlon Windows PC" },
        isLinux = false,
    )
    private val companion: DesktopCompanionServer = DesktopCompanionServer(
        port = controller.state.value.preferences.companionPort,
        deviceId = companionDeviceId,
        deviceName = controller.state.value.preferences.receiverName.ifBlank { "Cevlon Windows PC" },
        deviceClass = "windows_pc",
        allowLanBind = controller.state.value.preferences.companionEnabled || controller.isTvOsSession || controller.state.value.preferences.castOnlyMode,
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
                .put("startup_mode", p.startupMode)
                .put("enable_spotify_connect", p.spotifyConnectEnabled)
                .put("enable_youtube_lounge", p.youtubeLoungeEnabled)
                .put("enable_dlna_dmr", p.dlnaDmrEnabled)
                .put("enable_airplay", p.airplayEnabled)
                .put("enable_screen_mirror", p.screenMirrorEnabled)
        },
        onSettingsPatch = { patch ->
            controller.updatePreferences { p ->
                p.copy(
                    castOnlyMode = patch.optBoolean("cast_only_mode", p.castOnlyMode),
                    spotifyConnectEnabled = patch.optBoolean("enable_spotify_connect", p.spotifyConnectEnabled),
                    youtubeLoungeEnabled = patch.optBoolean("enable_youtube_lounge", p.youtubeLoungeEnabled),
                    dlnaDmrEnabled = patch.optBoolean("enable_dlna_dmr", p.dlnaDmrEnabled),
                    airplayEnabled = patch.optBoolean("enable_airplay", p.airplayEnabled),
                    screenMirrorEnabled = patch.optBoolean("enable_screen_mirror", p.screenMirrorEnabled),
                )
            }
            applyCurrentConfig()
            JSONObject().put("ok", true)
        },
    )

    fun start(scope: CoroutineScope, startQrIfNeeded: Boolean = false) {
        LinuxTvHostWiring.qrPairing = qrPairing
        LinuxTvHostWiring.externalCastHost = externalCastHost
        LinuxTvHostWiring.localPinProvider = { companion.currentPin() }
        LinuxTvHostWiring.onModeExitToDesktop = { exitToDesktop() }
        LinuxTvHostWiring.onSyncDisplayAwake = { inTvOrCast -> syncDisplayAwake(inTvOrCast) }
        runCatching { companion.start() }
        applyCurrentConfig()
        returnPolicyJob?.cancel()
        returnPolicyJob = scope.launch(Dispatchers.IO) {
            while (!closed.get()) {
                delay(5_000L)
                runCatching { castDispatcher.tickReturnPolicy(externalCastHost) }
            }
        }
        if (startQrIfNeeded) {
            qrPairing.startSession(scope, localPin = companion.currentPin())
        }
    }

    fun applyCurrentConfig() {
        val p = controller.state.value.preferences
        externalCastHost.applyConfig(
            CastReceiverConfig(
                castOnlyMode = p.castOnlyMode,
                spotifyConnectEnabled = p.spotifyConnectEnabled,
                youtubeLoungeEnabled = p.youtubeLoungeEnabled,
                dlnaDmrEnabled = p.dlnaDmrEnabled,
                airplayEnabled = p.airplayEnabled,
                screenMirrorEnabled = p.screenMirrorEnabled,
            ),
        )
    }

    fun enterCastOnlyMode(autoFullscreen: Boolean? = null) {
        val p = controller.state.value.preferences
        val shouldFullscreen = autoFullscreen ?: p.autoFullscreenOnBigPicture
        controller.updatePreferences { it.copy(castOnlyMode = true) }
        controller.setUiMode(AdaptiveUiMode.TV)
        applyCurrentConfig()
        onWakeWindow()
        if (shouldFullscreen) {
            autoEnteredFullscreen = true
            val remembered = if (p.rememberedMonitorX != Int.MIN_VALUE && p.rememberedMonitorY != Int.MIN_VALUE) {
                p.rememberedMonitorX to p.rememberedMonitorY
            } else {
                null
            }
            onEnterFullscreen(MonitorTargetMode.fromWire(p.fullscreenMonitorTarget), remembered)
        }
        syncDisplayAwake(true)
    }

    fun enterTvBigPicture(autoFullscreen: Boolean? = null) {
        val p = controller.state.value.preferences
        val shouldFullscreen = autoFullscreen ?: p.autoFullscreenOnBigPicture
        controller.updatePreferences { it.copy(castOnlyMode = false) }
        controller.setUiMode(AdaptiveUiMode.TV)
        applyCurrentConfig()
        onWakeWindow()
        if (shouldFullscreen) {
            autoEnteredFullscreen = true
            val remembered = if (p.rememberedMonitorX != Int.MIN_VALUE && p.rememberedMonitorY != Int.MIN_VALUE) {
                p.rememberedMonitorX to p.rememberedMonitorY
            } else {
                null
            }
            onEnterFullscreen(MonitorTargetMode.fromWire(p.fullscreenMonitorTarget), remembered)
        }
        syncDisplayAwake(true)
    }

    fun exitToDesktop() {
        controller.updatePreferences { it.copy(castOnlyMode = false) }
        controller.setUiMode(AdaptiveUiMode.DESKTOP)
        applyCurrentConfig()
        if (autoEnteredFullscreen) {
            autoEnteredFullscreen = false
            onExitFullscreenIfAuto()
        }
        syncDisplayAwake(false)
    }

    fun syncDisplayAwake(inTvOrCastMode: Boolean) {
        val keep = inTvOrCastMode && controller.state.value.preferences.keepDisplayAwakeInTvMode
        Win32DisplayAwake.setKeepDisplayAwake(keep)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        returnPolicyJob?.cancel()
        returnPolicyJob = null
        Win32DisplayAwake.setKeepDisplayAwake(false)
        runCatching { qrPairing.stop() }
        runCatching { externalCastHost.close() }
        runCatching { companion.stop() }
    }
}
