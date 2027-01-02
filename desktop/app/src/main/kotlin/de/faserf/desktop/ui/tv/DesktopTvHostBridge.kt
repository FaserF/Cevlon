// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import de.faserf.cevlon.tvui.CevlonTvShell
import de.faserf.cevlon.tvui.CevlonTvUiState
import de.faserf.cevlon.tvui.TvAppTileModel
import de.faserf.cevlon.tvui.TvHeroModel
import de.faserf.cevlon.tvui.TvHomeLayoutStyle
import de.faserf.cevlon.tvui.TvLauncherTab
import de.faserf.cevlon.tvui.TvMediaItemModel
import de.faserf.cevlon.tvui.TvStoreEntryModel
import de.faserf.cevlon.tvui.TvSystemSettingsSnapshot
import de.faserf.desktop.cast.DesktopExternalCastHost
import de.faserf.desktop.cast.DesktopQrPairingController
import de.faserf.desktop.linux.LinuxTvRuntime
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.state.clearNotifications
import de.faserf.desktop.state.openMediaById
import de.faserf.desktop.state.recordTvUserActivity
import de.faserf.desktop.ui.HermesHubView
import de.faserf.tvshell.AdaptiveUiMode
import de.faserf.tvshell.CastReceiverConfig
import de.faserf.tvshell.TvOperatingMode
import de.faserf.tvui.LocalTvPlatformBridge
import de.faserf.tvui.TvAmbientPill
import de.faserf.tvui.TvAmbientState
import de.faserf.tvui.TvZeroTouchSetupState
import kotlinx.coroutines.launch

/** Shared runtime holder linking Linux TV OS runner with Compose `DesktopTvShellHost`. */
internal object LinuxTvHostWiring {
    @Volatile var qrPairing: DesktopQrPairingController? = null
    @Volatile var externalCastHost: DesktopExternalCastHost? = null
    @Volatile var localPinProvider: () -> String = { "" }
    @Volatile var onModeExitToDesktop: (() -> Unit)? = null
    @Volatile var onSyncDisplayAwake: ((Boolean) -> Unit)? = null
    @Volatile var onCaptureMonitorOrigin: (() -> Pair<Int, Int>?)? = null
}

/**
 * Wires live `DesktopAppController` + `LinuxTvRuntime` directly into the shared
 * 1:1 `CevlonTvShell` from `:shared:tv-ui-desktop` (zero duplicated UI code).
 */
@Composable
fun DesktopTvShellHost(
    controller: DesktopAppController,
    linuxRuntime: LinuxTvRuntime?,
    forceOobe: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    onSwitchToDesktop: () -> Unit,
) {
    val state by controller.state.collectAsState()
    val pluginState by controller.pluginHost.state.collectAsState()
    val prefs = state.preferences
    val platformBridge = remember { DesktopTvPlatformBridge() }
    val isLinux = remember { de.faserf.desktop.linux.LinuxPlatform.isLinux() }

    val disabledExclusive = remember(prefs.tvExclusiveAppsDisabledCsv) {
        prefs.tvExclusiveAppsDisabledCsv.split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet()
    }
    val exclusiveApps = remember(disabledExclusive) {
        DesktopExclusiveAppsCatalog.buildCurated().map { app ->
            TvAppTileModel(
                id = app.id,
                title = app.title,
                category = app.category,
                accentHex = 0xFF1A2840,
                badge = app.badge,
                isExclusiveLinux = true,
            ) to !disabledExclusive.contains(app.id)
        }
    }

    LaunchedEffect(linuxRuntime) {
        linuxRuntime?.onRemoteAction = { _ -> controller.recordTvUserActivity("remote") }
    }

    LaunchedEffect(Unit) {
        LinuxTvHostWiring.onSyncDisplayAwake?.invoke(true)
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { LinuxTvHostWiring.onSyncDisplayAwake?.invoke(false) }
    }

    val hostScope = rememberCoroutineScope()
    val previewPlayer = remember { DesktopTvInlinePreviewPlayer() }
    val previewResolver = remember(controller) {
        DesktopTvPreviewResolver(
            http = controller.okHttpClient,
            baseUrlProvider = {
                val p = controller.state.value.preferences
                p.launcherAccountBaseUrl.ifBlank { p.mediaHubBaseUrl }
            },
            tokenProvider = { controller.getSecret("launcher_bearer_token") },
        )
    }
    var resolvedPreviews by remember { mutableStateOf<Map<String, ResolvedTvPreviewEndpoint>>(emptyMap()) }
    val previewCoordinator = remember(hostScope) {
        de.faserf.tvui.preview.TvInlinePreviewCoordinator(
            scope = hostScope,
            initialConfig = de.faserf.tvui.preview.TvInlinePreviewConfig(
                isTv = true,
                enabled = prefs.tvInlinePreviewEnabled,
                dwellMode = de.faserf.tvui.preview.TvPreviewDwellMode.fromWire(prefs.tvInlinePreviewDwellMode),
                maxHeight = prefs.tvInlinePreviewMaxHeight,
            ),
        )
    }
    LaunchedEffect(prefs.tvInlinePreviewEnabled, prefs.tvInlinePreviewDwellMode, prefs.tvInlinePreviewMaxHeight) {
        previewCoordinator.updateConfig(
            de.faserf.tvui.preview.TvInlinePreviewConfig(
                isTv = true,
                enabled = prefs.tvInlinePreviewEnabled,
                dwellMode = de.faserf.tvui.preview.TvPreviewDwellMode.fromWire(prefs.tvInlinePreviewDwellMode),
                maxHeight = prefs.tvInlinePreviewMaxHeight,
            ),
        )
        if (!prefs.tvInlinePreviewEnabled) previewPlayer.release()
    }
    LaunchedEffect(
        state.cinemaItems,
        prefs.tvInlinePreviewEnabled,
        prefs.mediaHubBaseUrl,
        prefs.launcherAccountBaseUrl,
        prefs.tvInlinePreviewMaxHeight,
        state.vault.activeServer?.id,
    ) {
        if (!prefs.tvInlinePreviewEnabled) return@LaunchedEffect
        val serverId = state.vault.activeServer?.id.orEmpty()
        val updated = LinkedHashMap<String, ResolvedTvPreviewEndpoint>()
        for (item in state.cinemaItems.take(20)) {
            val trailer = item.remoteTrailers.firstOrNull { it.startsWith("http") }.orEmpty()
            val resolved = previewResolver.resolve(
                itemId = item.id,
                sourcePlugin = "jellyfin",
                mediaKind = item.type.lowercase().ifBlank { "video" },
                trailerUrl = trailer,
                resumePositionMs = item.playbackPositionMs,
                maxHeight = prefs.tvInlinePreviewMaxHeight,
                serverId = serverId,
            )
            if (resolved != null) updated[item.id] = resolved
        }
        if (updated != resolvedPreviews) resolvedPreviews = updated
    }
    androidx.compose.runtime.DisposableEffect(previewCoordinator, previewPlayer) {
        onDispose {
            previewCoordinator.onOverlayOrBackground()
            previewPlayer.release()
        }
    }
    val exitToDesktopAction: () -> Unit = {
        LinuxTvHostWiring.onModeExitToDesktop?.invoke() ?: onSwitchToDesktop()
    }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    androidx.compose.runtime.DisposableEffect(isLinux, focusManager) {
        val gamepads = if (!isLinux && System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)) {
            de.faserf.desktop.windows.XInputGamepads(object : de.faserf.desktop.windows.GamepadEvents {
                override fun button(button: de.faserf.desktop.windows.GamepadButton, down: Boolean) {
                    if (!down) return
                    when (button) {
                        de.faserf.desktop.windows.GamepadButton.DPAD_UP ->
                            hostScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                                focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Up)
                            }
                        de.faserf.desktop.windows.GamepadButton.DPAD_DOWN ->
                            hostScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                                focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Down)
                            }
                        de.faserf.desktop.windows.GamepadButton.DPAD_LEFT ->
                            hostScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                                focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Left)
                            }
                        de.faserf.desktop.windows.GamepadButton.DPAD_RIGHT ->
                            hostScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                                focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Right)
                            }
                        de.faserf.desktop.windows.GamepadButton.A ->
                            de.faserf.desktop.ui.dispatchGamepadConfirmKey()
                        de.faserf.desktop.windows.GamepadButton.B,
                        de.faserf.desktop.windows.GamepadButton.BACK,
                        -> exitToDesktopAction()
                        de.faserf.desktop.windows.GamepadButton.Y,
                        de.faserf.desktop.windows.GamepadButton.START,
                        -> controller.togglePause()
                        else -> Unit
                    }
                }
                override fun stick(x: Float, y: Float) = Unit
                override fun disconnected() = Unit
            }).apply { resume() }
        } else {
            null
        }
        onDispose { gamepads?.close() }
    }

    val coreDock = remember {
        listOf(
            TvAppTileModel("route:cinema", "Cinema", "Hubs", accentHex = 0xFF1A2E4B),
            TvAppTileModel("route:music", "Music", "Hubs", accentHex = 0xFF173832),
            TvAppTileModel("route:home", "Home Assistant", "Hubs", accentHex = 0xFF332A16),
            TvAppTileModel("route:hermes", "Hermes AI", "Hubs", accentHex = 0xFF282047),
            TvAppTileModel("route:store", "App Store", "Hubs", accentHex = 0xFF3A1D2F),
            TvAppTileModel("route:video", "Video", "Hubs", accentHex = 0xFF16324A),
        )
    }

    val allApps = remember(coreDock, exclusiveApps) {
        coreDock + exclusiveApps.map { it.first }
    }

    val mediaItems = remember(state.cinemaItems, resolvedPreviews) {
        state.cinemaItems.take(20).map { item ->
            val resolved = resolvedPreviews[item.id]
            val trailerUrl = item.remoteTrailers.firstOrNull { it.startsWith("http") } ?: resolved?.trailerUrl
            val progress = when {
                (item.runTimeMs ?: 0L) > 0L -> (item.playbackPositionMs.toFloat() / item.runTimeMs!!.toFloat()).coerceIn(0f, 1f)
                item.playedPercentage != null -> (item.playedPercentage!! / 100.0).toFloat().coerceIn(0f, 1f)
                else -> 0f
            }
            TvMediaItemModel(
                id = item.id,
                title = item.name,
                subtitle = item.type,
                artworkUrl = item.backdropImageUrl ?: item.thumbImageUrl ?: item.primaryImageUrl,
                progress = progress,
                landscape = true,
                previewStreamUrl = resolved?.previewStreamUrl?.takeIf { it.isNotBlank() },
                trailerUrl = trailerUrl,
                resumePositionMs = item.playbackPositionMs.coerceAtLeast(0L),
            )
        }
    }
    val heroMedia = mediaItems.firstOrNull()

    val musicItems = remember(state.musicTracks) {
        state.musicTracks.take(16).map { track ->
            TvMediaItemModel(
                id = track.id,
                title = track.title,
                subtitle = track.artist,
                artworkUrl = track.artworkUrl,
                landscape = true,
            )
        }
    }

    val storeEntries = remember(pluginState.officialPlugins, pluginState.installedPlugins, pluginState.configs, isLinux) {
        val installedSlugs = pluginState.installedPlugins.map { it.slug }.toSet()
        pluginState.officialPlugins
            .filterNot { isLinux && it.slug.equals("switchcraft", ignoreCase = true) }
            .map { p ->
                TvStoreEntryModel(
                    id = p.slug,
                    title = p.name,
                    description = p.description,
                    kind = "Plugin",
                    installed = (p.builtin || p.slug in installedSlugs) && (pluginState.configs[p.slug]?.enabled ?: p.defaultEnabled),
                )
            }
    }

    val castReceivers = CastReceiverConfig(
        castOnlyMode = prefs.castOnlyMode,
        spotifyConnectEnabled = prefs.spotifyConnectEnabled,
        youtubeLoungeEnabled = prefs.youtubeLoungeEnabled,
        dlnaDmrEnabled = prefs.dlnaDmrEnabled,
        airplayEnabled = prefs.airplayEnabled,
        screenMirrorEnabled = prefs.screenMirrorEnabled,
    )
    val qrSetupState = LinuxTvHostWiring.qrPairing?.state?.collectAsState()?.value ?: TvZeroTouchSetupState()
    val ytCode = LinuxTvHostWiring.externalCastHost?.youtubePairingCode.orEmpty()
    val ambientPills = if (prefs.showYoutubePairingCodeOnAmbient && ytCode.isNotBlank()) {
        listOf(TvAmbientPill(id = "yt_code", label = "YT Code: $ytCode"))
    } else {
        emptyList()
    }
    val isPlaybackActive = state.playback != null
    val activeTrack = state.activeTrack
    val ambientState = TvAmbientState(
        deviceName = prefs.receiverName.ifBlank { "Cevlon TV" },
        backdropUrl = activeTrack?.artworkUrl ?: musicItems.firstOrNull()?.artworkUrl,
        mediaArtworkUrl = activeTrack?.artworkUrl,
        mediaTitle = activeTrack?.title ?: state.playback?.title.orEmpty(),
        mediaArtist = activeTrack?.artist.orEmpty(),
        isMediaPlaying = activeTrack != null && state.playback == null,
        language = prefs.language.ifBlank { "en" },
        companionHintUrl = "http://${DesktopQrPairingController.resolveLanIp()}:${prefs.companionPort}",
        activeReceivers = castReceivers.activeProtocolLabels(),
        subtlePills = ambientPills,
        showExitHint = true,
    )

    val uiState = CevlonTvUiState(
        hero = TvHeroModel(
            title = heroMedia?.title ?: "Cevlon TV",
            subtitle = heroMedia?.subtitle?.takeIf { it.isNotBlank() }
                ?: "Unified Media, Music, Home Assistant & Plugins across every screen.",
            backdropUrl = heroMedia?.artworkUrl ?: musicItems.firstOrNull()?.artworkUrl,
            primaryLabel = if (mediaItems.isNotEmpty()) "Open Media" else "Explore",
            secondaryLabel = "Store",
            previewStreamUrl = heroMedia?.previewStreamUrl,
            trailerUrl = heroMedia?.trailerUrl,
            resumePositionMs = heroMedia?.resumePositionMs ?: 0L,
        ),
        dockApps = coreDock,
        allApps = allApps,
        continueWatching = mediaItems.take(8),
        recommendations = mediaItems.drop(8).ifEmpty { mediaItems.take(8) },
        musicRow = musicItems,
        storeEntries = storeEntries,
        exclusiveAppsEnabled = exclusiveApps.associate { it.first.id to it.second },
        settings = TvSystemSettingsSnapshot(
            layoutStyle = TvHomeLayoutStyle.fromId(prefs.tvHomeLayoutStyle),
            wallpaperId = prefs.tvWallpaperId,
            tvInlinePreviewEnabled = prefs.tvInlinePreviewEnabled,
            tvInlinePreviewDwellMode = prefs.tvInlinePreviewDwellMode,
            tvInlinePreviewMaxHeight = prefs.tvInlinePreviewMaxHeight,
            language = prefs.language.ifBlank { "en" },
            clock24 = prefs.clock24,
            showWeather = prefs.showWeather,
            profileName = prefs.receiverName.ifBlank { "Home" },
            uiMode = AdaptiveUiMode.fromWire(prefs.uiMode),
            operatingMode = castReceivers.operatingMode,
            castReceivers = castReceivers,
            haConnected = prefs.haUrl.isNotBlank(),
            haSummary = if (prefs.haUrl.isNotBlank()) "Connected" else "Not configured",
            hubConnected = prefs.mediaHubBaseUrl.isNotBlank(),
            cecStatus = linuxRuntime?.cecStatusSummary() ?: "Software bridge (HA / :8765)",
            idleSleepMinutes = prefs.idleSleepMinutes,
            appVersion = de.faserf.desktop.ui.DesktopAboutMetadata.buildAboutInfo().versionName,
            platformLabel = if (isLinux) "Cevlon Linux TV OS" else "Cevlon Windows TV Mode",
            companionPort = prefs.companionPort,
            canSwitchToDesktop = true,
        ),
        visibleTabs = TvLauncherTab.entries,
        statusToast = state.toast,
        isPlaybackActive = isPlaybackActive,
        ambient = ambientState,
        qrSetup = qrSetupState,
    )

    CompositionLocalProvider(LocalTvPlatformBridge provides platformBridge) {
        Box(modifier = Modifier.fillMaxSize().desktopBackKey { exitToDesktopAction() }) {
            CevlonTvShell(
                state = uiState,
                forceOobe = forceOobe || !prefs.setupCompleted,
                onHeroPrimary = { exitToDesktopAction(); controller.navigate(DesktopRoute.CINEMA) },
                onAppClick = { app ->
                    when (app.id) {
                        "route:cinema" -> { exitToDesktopAction(); controller.navigate(DesktopRoute.CINEMA) }
                        "route:music" -> { exitToDesktopAction(); controller.navigate(DesktopRoute.MUSIC) }
                        "route:home" -> { exitToDesktopAction(); controller.navigate(DesktopRoute.GOOGLE_HOME) }
                        "route:hermes" -> { exitToDesktopAction(); controller.navigate(DesktopRoute.HERMES_CHAT) }
                        "route:store" -> { exitToDesktopAction(); controller.navigate(DesktopRoute.STORE) }
                        "route:video" -> { exitToDesktopAction(); controller.navigate(DesktopRoute.VIDEO) }
                        else -> linuxRuntime?.openWebApp(app.id)
                    }
                },
                onMediaClick = { item -> exitToDesktopAction(); controller.openMediaById(item.id) },
                onStoreInstall = { entry -> controller.pluginHost.setPluginEnabled(entry.id, !entry.installed) },
                onClearNotifications = { controller.clearNotifications() },
                onSelectWallpaper = { id -> controller.updatePreferences { it.copy(tvWallpaperId = id) } },
                onSelectLayoutStyle = { style -> controller.updatePreferences { it.copy(tvHomeLayoutStyle = style.id) } },
                onSelectUiMode = { mode -> controller.setUiMode(mode) },
                onToggleClock24 = { enabled -> controller.updatePreferences { it.copy(clock24 = enabled) } },
                onToggleWeather = { enabled -> controller.updatePreferences { it.copy(showWeather = enabled) } },
                onSetIdleSleepMinutes = { mins -> controller.updatePreferences { it.copy(idleSleepMinutes = mins) } },
                onToggleExclusiveApp = { id, enabled ->
                    controller.updatePreferences { p ->
                        val set = p.tvExclusiveAppsDisabledCsv.split(',').map { it.trim() }.filter { it.isNotBlank() }.toMutableSet()
                        if (enabled) set.remove(id) else set.add(id)
                        p.copy(tvExclusiveAppsDisabledCsv = set.sorted().joinToString(","))
                    }
                },
                onOpenDesktopSettings = { exitToDesktopAction(); controller.navigate(DesktopRoute.SETTINGS) },
                onTriggerUpdateCheck = { controller.updateManager.checkNow() },
                onSwitchToDesktop = exitToDesktopAction,
                onFinishOobe = { controller.updatePreferences { it.copy(setupCompleted = true) } },
                onUserActivity = { controller.recordTvUserActivity("ui") },
                onSelectOperatingMode = { mode ->
                    controller.updatePreferences { it.copy(castOnlyMode = mode == TvOperatingMode.CAST_ONLY) }
                },
                onUpdateCastReceivers = { cfg ->
                    controller.updatePreferences {
                        it.copy(
                            spotifyConnectEnabled = cfg.spotifyConnectEnabled,
                            youtubeLoungeEnabled = cfg.youtubeLoungeEnabled,
                            dlnaDmrEnabled = cfg.dlnaDmrEnabled,
                            airplayEnabled = cfg.airplayEnabled,
                            screenMirrorEnabled = cfg.screenMirrorEnabled,
                        )
                    }
                    LinuxTvHostWiring.externalCastHost?.applyConfig(cfg)
                },
                onRefreshQr = {
                    LinuxTvHostWiring.qrPairing?.startSession(hostScope, localPin = LinuxTvHostWiring.localPinProvider())
                },
                onLocalRemoteInteraction = {
                    LinuxTvHostWiring.qrPairing?.recordLocalRemoteInteraction()
                },
                isTv = true,
                previewCoordinator = previewCoordinator,
                previewVideoSlot = { previewState, onProgress ->
                    DesktopTvInlinePreviewSlot(
                        player = previewPlayer,
                        state = previewState,
                        maxHeight = prefs.tvInlinePreviewMaxHeight,
                        onProgress = onProgress,
                        fallbackFramesProvider = { id ->
                            resolvedPreviews[id]?.storyboardFrames
                                ?: heroMedia?.id?.let { resolvedPreviews[it]?.storyboardFrames }
                                ?: emptyList()
                        },
                    )
                },
                onPreviewActivate = { itemId, startSeconds ->
                    previewCoordinator.onOverlayOrBackground()
                    previewPlayer.release()
                    if (itemId != null) {
                        controller.openMediaById(itemId, startSeconds = startSeconds)
                    } else if (heroMedia != null && startSeconds > 0.0) {
                        controller.openMediaById(heroMedia.id, startSeconds = startSeconds)
                    } else {
                        controller.navigate(DesktopRoute.CINEMA)
                    }
                },
                hermesSlot = { HermesHubView(controller) },
            )
        }
    }
}
