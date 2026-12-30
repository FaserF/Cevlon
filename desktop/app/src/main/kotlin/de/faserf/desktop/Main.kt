// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import de.faserf.control.ControlDispatcher
import de.faserf.desktop.control.DesktopControlCli
import de.faserf.desktop.control.DesktopControlServer
import de.faserf.desktop.control.DesktopControlTarget
import de.faserf.desktop.control.DesktopLogBuffer
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRemoteAgentController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.state.applyBootstrapConfig
import de.faserf.desktop.state.dispatchTvRemoteAction
import de.faserf.desktop.style.DesktopWallpaperStyleStore
import de.faserf.desktop.ui.DesktopShell
import de.faserf.desktop.ui.LocalDirectCompositionHost
import de.faserf.desktop.ui.LocalDirectCompositionNativeHandle
import de.faserf.desktop.ui.toPanelCallbacks
import de.faserf.desktop.ui.toPanelState
import de.faserf.desktop.windows.DesktopSystemTray
import de.faserf.desktop.windows.LauncherWindowsSupport
import de.faserf.desktop.windows.WindowsInteractiveHandoff
import de.faserf.desktop.windows.WindowsNativeCoordinator
import de.faserf.desktop.windows.WindowsSingleInstanceIpc
import de.faserf.desktop.windows.WindowsToastBridge
import de.faserf.wallpaperstyle.MaterialYouThemeMode
import dev.composedcomp.DirectCompositionCloseReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Entrypoint for Cevlon Desktop (Native Windows 11 `compose-dcomp` Super-App & Linux TV OS).
 *
 * Startup hygiene:
 * - Parses CLI flags (`--headless`, `--minimized`, etc.) and optional trailing deep link.
 * - Registers portable `cevlon://` and legacy `faserf-app://` protocol handlers when applicable.
 * - In `--headless` / Windows Session 0 mode, runs background companion/MCP/control services.
 * - Otherwise launches the native DirectComposition window with Win32 DWM chrome + FFM System Tray.
 */
fun main(args: Array<String>) {
    // Silence verbose JmDNS packet hex/query DEBUG/TRACE logs (floods HA add-on & desktop logs).
    for (name in listOf("javax.jmdns", "javax.jmdns.impl")) {
        java.util.logging.Logger.getLogger(name).level = java.util.logging.Level.WARNING
    }
    val cli = try {
        Cli.parse(args)
    } catch (e: Cli.Error) {
        System.err.println(e.message)
        System.err.println(Cli.USAGE)
        exitProcess(2)
    }

    cli.dataDir?.let { DesktopCache.dataDirOverride = it }

    cli.ctlCommand?.let { cmd ->
        exitProcess(
            DesktopControlCli.execute(
                command = cmd,
                dataDir = DesktopCache.dataDirectory(),
                argsJson = cli.ctlArgsJson,
            ),
        )
    }

    val defaultSink = DesktopLog.sink
    DesktopLog.sink = { level, tag, message, error ->
        DesktopLogBuffer.record(level, tag, message)
        defaultSink(level, tag, message, error)
    }

    val controlApiEnabled = cli.controlApiEnabled || DesktopControlServer.isEnabledByEnv(LauncherWindowsSupport.CONTROL_ENV_ENABLE)
    val isHeadlessWindows = cli.headless || WindowsInteractiveHandoff.isWindowsSessionZero()

    if (!isHeadlessWindows) {
        LinkRegistration.register()
        if (System.getProperty("os.name").startsWith("Windows")) {
            de.faserf.desktop.windows.DisplayRecovery.recover(LauncherWindowsSupport.RecoveryBackend)
        }
    }

    val fontsDir = DesktopSubtitleFonts(DesktopCache.dataDirectory().resolve("subtitle-fonts")).mpvDirectory()
    val mpvPaths = MpvLibrary.resolve()
    val identity = desktopDeviceIdentity()

    DesktopLog.i("Main") {
        "Starting ${DesktopProjectIdentity.displayName} Desktop on ${identity.platformVersion} " +
            "(mpv=${mpvPaths?.libraryFile ?: "not-found"}, fonts=${fontsDir != null}, link=${cli.link != null})"
    }

    val controller = DesktopAppController()
    controller.isTvOsSession = cli.tvOs
    cli.uiModeOverride?.let { controller.setUiMode(de.faserf.tvshell.AdaptiveUiMode.fromWire(it)) }
    val bootstrapCfg = de.faserf.desktop.linux.TvOsBootstrapConfig.load(cli.bootstrapPath)
    if (bootstrapCfg != null) controller.applyBootstrapConfig(bootstrapCfg)
    if (cli.castOnly) controller.updatePreferences { it.copy(castOnlyMode = true) }
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Linux TV OS & Desktop branch (uses Compose Skiko window, BlueZ/nmcli/PipeWire, evdev, CEC, Companion & external Cast).
    if (de.faserf.desktop.linux.LinuxPlatform.isLinux()) {
        de.faserf.desktop.linux.runLinuxTvSession(cli, controller, bootstrapCfg, appScope)
        return
    }

    // Headless / Windows Session 0 service path (no GUI window, tray, or native hotkey chrome).
    if (isHeadlessWindows) {
        runHeadlessService(cli, controller, controlApiEnabled, appScope)
        return
    }

    val appWindow = AppWindow(initialTitle = DesktopProjectIdentity.displayName)
    val singleInstanceIpc = WindowsSingleInstanceIpc(
        dataDir = DesktopCache.dataDirectory(),
        appKey = DesktopProjectIdentity.slug,
        onForwardArgs = { forwarded ->
            appWindow.show()
            val link = forwarded.firstOrNull { it.contains("://") }
            if (link != null && !handleNotificationDeepLink(link, controller, appScope)) {
                controller.start(initialDeepLink = link)
            }
        },
    )
    if (!singleInstanceIpc.acquireOrForward(args.toList())) {
        DesktopLog.i("Main") { "Forwarded launch arguments to running instance; exiting." }
        singleInstanceIpc.close()
        return
    }
    val interactiveHandoff = if (WindowsInteractiveHandoff.isWindows()) {
        WindowsInteractiveHandoff(
            dataDir = DesktopCache.dataDirectory(),
            companionPort = controller.state.value.preferences.companionPort,
        ).also { it.acquireAndWaitForPorts() }
    } else {
        null
    }
    val nativeCoordinator = WindowsNativeCoordinator(
        onOpenHermes = {
            controller.navigate(DesktopRoute.HERMES_CHAT)
            appWindow.show()
        },
        onOpenCommandPalette = {
            controller.toggleQuickSearch(true)
            appWindow.show()
        },
        onPlayPause = { controller.togglePause() },
        onContinuityPull = {
            controller.universalHandoff.pullToHere()
            appWindow.show()
        },
        onSessionLock = {
            if (controller.state.value.playback != null) controller.togglePause()
        },
        onClipboardSequenceChanged = {
            appScope.launch { controller.phoneLink.pullClipboard() }
        },
    )
    val prefs0 = controller.state.value.preferences
    val launchPlan = de.faserf.desktop.windows.WindowsLaunchPlan.resolve(
        cliTvOs = cli.tvOs,
        cliCastOnly = cli.castOnly,
        cliFullscreen = cli.fullscreen,
        cliUiModeOverride = cli.uiModeOverride,
        prefStartupMode = prefs0.startupMode,
        prefStartFullscreen = prefs0.startFullscreen,
        prefMonitorTarget = prefs0.fullscreenMonitorTarget,
        rememberedX = prefs0.rememberedMonitorX,
        rememberedY = prefs0.rememberedMonitorY,
    )
    if (launchPlan.enterCastOnly) {
        controller.isTvOsSession = true
        controller.updatePreferences { it.copy(castOnlyMode = true) }
        controller.setUiMode(de.faserf.tvshell.AdaptiveUiMode.TV)
    } else if (launchPlan.enterTvMode) {
        controller.setUiMode(de.faserf.tvshell.AdaptiveUiMode.TV)
    }
    val windowsCastRuntime = de.faserf.desktop.windows.WindowsCastAndBigPictureRuntime(
        controller = controller,
        onWakeWindow = { appWindow.show() },
        onEnterFullscreen = { target, remembered -> appWindow.setFullscreen(true, target, remembered) },
        onExitFullscreenIfAuto = { appWindow.setFullscreen(false) },
    )
    de.faserf.desktop.ui.tv.LinuxTvHostWiring.onCaptureMonitorOrigin = { appWindow.captureCurrentWindowOrigin() }
    val remoteAgent = DesktopRemoteAgentController(
        dataDir = DesktopCache.dataDirectory(),
        initialPreset = controller.state.value.preferences.activePreset,
        companionPort = controller.state.value.preferences.companionPort,
        onLocalPromptShown = { prompt ->
            controller.onTrayNotification?.invoke(
                "Remote Approval Required",
                "${prompt.caller} requested ${prompt.action} (${prompt.tier.name}). Open Settings to approve or deny.",
            )
        },
    ).also { DesktopRemoteAgentController.activeInstance = it }
    val controlServer = if (!controlApiEnabled) null else {
        val target = DesktopControlTarget(controller)
        val dispatcher = ControlDispatcher(target)
        DesktopControlServer(
            dataDir = DesktopCache.dataDirectory(),
            requestedPort = cli.controlApiPort,
            handler = dispatcher::dispatchRaw,
        )
    }
    val tray = DesktopSystemTray(
        onShowWindow = { appWindow.show() },
        onOpenPhoneLink = {
            controller.navigate(DesktopRoute.PHONE_LINK)
            appWindow.show()
        },
        onSyncClipboard = {
            appScope.launch { controller.phoneLink.pullClipboard() }
        },
        onQuit = { appWindow.close() },
        onRemotePlayPause = {
            val active = controller.universalHandoff.activeRemoteSession.value
            if (active != null) {
                controller.universalHandoff.sendRemoteControl(if (active.isPlaying) "pause" else "play")
            }
        },
        onPullToHere = {
            controller.universalHandoff.pullToHere()
            appWindow.show()
        },
        onOpenHandoffPicker = {
            controller.openHandoff()
            appWindow.show()
        },
        onToggleFocusDnd = { controller.dnd.toggleOverride() },
        focusDndLabelProvider = { controller.dnd.trayLabel() },
        isFocusDndActive = { controller.dnd.isDndActive() },
        onQuickPasteClipboard = { idx ->
            controller.clipboardSync.history.value.getOrNull(idx)?.let {
                controller.clipboardSync.pasteFromHistory(it)
            }
        },
        onHideWindow = { appWindow.hide() },
        isWindowVisible = { appWindow.isWindowVisible },
        onToggleRemoteAgent = { remoteAgent.toggleEnabled() },
        onOpenSwitchCraft = {
            controller.navigate(DesktopRoute.SWITCHCRAFT)
            appWindow.show()
        },
        onOpenSettings = {
            controller.navigate(DesktopRoute.SETTINGS)
            appWindow.show()
        },
        onCheckUpdates = {
            controller.updateManager.checkNow(userInitiated = true)
            appWindow.show()
        },
        onEnterCastOnly = { windowsCastRuntime.enterCastOnlyMode(autoFullscreen = true) },
        onEnterTvMode = { windowsCastRuntime.enterTvBigPicture(autoFullscreen = true) },
        onExitToDesktop = { windowsCastRuntime.exitToDesktop() },
    )

    var exitCode = 0
    val closedOnce = java.util.concurrent.atomic.AtomicBoolean(false)
    fun shutdownOnce() {
        if (!closedOnce.compareAndSet(false, true)) return
        runCatching { nativeCoordinator.close() }
        runCatching { singleInstanceIpc.close() }
        runCatching { windowsCastRuntime.close() }
        runCatching { controlServer?.close() }
        runCatching { remoteAgent.close() }
        runCatching { tray.close() }
        runCatching { controller.close() }
        runCatching { interactiveHandoff?.close() }
    }
    appWindow.onClose = { reason ->
        if (reason is DirectCompositionCloseReason.Failure) {
            exitCode = 1
            appWindow.close()
        } else if (!controlApiEnabled && System.getProperty("os.name").startsWith("Windows") && tray.install()) {
            appWindow.hide()
            tray.showNotification(DesktopProjectIdentity.displayName, "Running in background for Phone Link")
        } else {
            appWindow.close()
        }
    }

    try {
        val targetMode = de.faserf.desktop.shell.MonitorTargetMode.fromWire(launchPlan.monitorTarget.wire)
        appWindow.run(
            widthDp = 1280,
            heightDp = 780,
            startHidden = cli.minimized,
            startFullscreen = launchPlan.startFullscreen,
            monitorTarget = targetMode,
            rememberedPoint = launchPlan.rememberedOrigin,
        ) {
            val styleState by DesktopWallpaperStyleStore.state.collectAsState()
            val isDark = styleState.style.themeMode != MaterialYouThemeMode.LIGHT
            appWindow.SyncDarkTitleBar(isDark)

            LaunchedEffect(cli.link) {
                controlServer?.start()
                remoteAgent.start()
                nativeCoordinator.start()
                val installed = tray.install()
                controller.onTrayNotification = { title, body ->
                    val prefs = controller.state.value.preferences
                    WindowsToastBridge.showToast(
                        title = title,
                        body = body,
                        appUserModelId = LauncherWindowsSupport.APP_USER_MODEL_ID,
                        appLabel = LauncherWindowsSupport.APP_LABEL,
                        mutedApps = prefs.mutedNotificationApps,
                        respectFocusAssist = prefs.respectFocusAssist,
                        fallbackTrayNotify = { t, b -> if (installed) tray.showNotification(t, b) },
                    )
                }
                val initialLink = cli.link
                if (initialLink != null && handleNotificationDeepLink(initialLink, controller, appScope)) {
                    controller.start(initialDeepLink = null)
                } else {
                    controller.start(initialDeepLink = initialLink)
                }
                controller.phoneLink.startDiscovery()
                windowsCastRuntime.start(
                    scope = appScope,
                    startQrIfNeeded = cli.forceOobe || (launchPlan.enterCastOnly && !controller.state.value.preferences.setupCompleted),
                )
                if (launchPlan.enterTvMode && !cli.minimized) {
                    windowsCastRuntime.syncDisplayAwake(true)
                }
                launch {
                    controller.clipboardSync.history.collect { entries ->
                        tray.updateClipboardHistoryItems(entries.map { it.text })
                    }
                }
                launch {
                    remoteAgent.state.collect { snap ->
                        tray.setRemoteAgentStatus(snap.toPanelState().statusLabel)
                    }
                }
            }
            DisposableEffect(Unit) {
                onDispose { shutdownOnce() }
            }

            val remoteSnap by remoteAgent.state.collectAsState()
            val remoteCallbacks = remember(remoteAgent) { remoteAgent.toPanelCallbacks() }
            CompositionLocalProvider(
                LocalDirectCompositionHost provides true,
                LocalDirectCompositionNativeHandle provides appWindow.nativeWindowHandle,
            ) {
                DesktopShell(
                    controller = controller,
                    onToggleFullscreen = { appWindow.toggleFullscreen() },
                    remoteAgentState = remoteSnap.toPanelState(),
                    remoteAgentCallbacks = remoteCallbacks,
                    forceOobe = cli.forceOobe,
                )
            }
        }
    } finally {
        runCatching { appScope.cancel() }
        shutdownOnce()
    }
    if (exitCode != 0) exitProcess(exitCode)
}

private fun runHeadlessService(
    cli: Cli,
    controller: DesktopAppController,
    controlApiEnabled: Boolean,
    appScope: CoroutineScope,
) {
    DesktopLog.i("Main") { "Starting ${DesktopProjectIdentity.displayName} in headless service mode (dataDir=${DesktopCache.dataDirectory()})" }
    val remoteAgent = DesktopRemoteAgentController(
        dataDir = DesktopCache.dataDirectory(),
        initialPreset = controller.state.value.preferences.activePreset,
        companionPort = controller.state.value.preferences.companionPort,
    ).also { DesktopRemoteAgentController.activeInstance = it }
    val spotifyConnect = de.faserf.desktop.audio.DesktopSpotifyConnectReceiver(
        dataDir = DesktopCache.dataDirectory().toFile(),
        deviceNameProvider = { "${DesktopProjectIdentity.displayName} Service" },
    )
    val controlServer = if (!controlApiEnabled) null else {
        val dispatcher = ControlDispatcher(DesktopControlTarget(controller))
        DesktopControlServer(
            dataDir = DesktopCache.dataDirectory(),
            requestedPort = cli.controlApiPort,
            handler = dispatcher::dispatchRaw,
        )
    }
    val stopLatch = CountDownLatch(1)
    val closedOnce = AtomicBoolean(false)
    fun shutdownHeadless() {
        if (!closedOnce.compareAndSet(false, true)) return
        runCatching { spotifyConnect.stop() }
        runCatching { controlServer?.close() }
        runCatching { remoteAgent.close() }
        runCatching { controller.close() }
        runCatching { appScope.cancel() }
        stopLatch.countDown()
    }
    Runtime.getRuntime().addShutdownHook(Thread(::shutdownHeadless, "cevlon-headless-shutdown"))
    runCatching { controlServer?.start() }
    runCatching { remoteAgent.start() }
    runCatching { controller.start(initialDeepLink = cli.link) }
    runCatching { controller.phoneLink.startDiscovery() }
    runCatching { spotifyConnect.start() }
    try {
        stopLatch.await()
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
    } finally {
        shutdownHeadless()
    }
}

internal fun handleNotificationDeepLink(
    rawLink: String,
    controller: DesktopAppController,
    scope: CoroutineScope,
): Boolean {
    val uri = runCatching { URI(rawLink) }.getOrNull() ?: return false
    val schemeOk = Cli.ACCEPTED_SCHEMES.any { uri.scheme.equals(it, ignoreCase = true) }
    if (!schemeOk || !uri.host.equals("notif", ignoreCase = true)) {
        return false
    }
    val params = uri.rawQuery.orEmpty()
        .split('&')
        .mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) null
            else part.substring(0, eq) to URLDecoder.decode(part.substring(eq + 1), Charsets.UTF_8)
        }
        .toMap()
    val key = params["key"].orEmpty()
    if (key.isBlank()) return false
    return when (uri.path.trim('/')) {
        "dismiss" -> {
            scope.launch { controller.phoneLink.dismissNotification(key) }
            true
        }
        "reply" -> {
            val text = params["text"].orEmpty()
            if (text.isNotBlank()) {
                scope.launch { controller.phoneLink.replyNotification(key, text) }
            }
            true
        }
        else -> false
    }
}
