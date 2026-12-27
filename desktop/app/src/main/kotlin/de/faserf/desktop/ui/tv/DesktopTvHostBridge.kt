// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.tv

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import de.faserf.desktop.linux.LinuxTvRuntime
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.state.clearNotifications
import de.faserf.desktop.state.openMediaById
import de.faserf.desktop.state.recordTvUserActivity
import de.faserf.desktop.ui.HermesHubView
import de.faserf.tvshell.AdaptiveUiMode
import de.faserf.tvui.LocalTvPlatformBridge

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

    val mediaItems = remember(state.cinemaItems) {
        state.cinemaItems.take(20).map { item ->
            TvMediaItemModel(
                id = item.id,
                title = item.name,
                subtitle = item.type,
                artworkUrl = null,
                landscape = true,
            )
        }
    }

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
                    installed = p.slug in installedSlugs && (pluginState.configs[p.slug]?.enabled ?: p.defaultEnabled),
                )
            }
    }

    val uiState = CevlonTvUiState(
        hero = TvHeroModel(
            title = "Cevlon TV",
            subtitle = "Unified Cinema, Music, Home Assistant & Plugins across every screen.",
            backdropUrl = musicItems.firstOrNull()?.artworkUrl,
            primaryLabel = if (mediaItems.isNotEmpty()) "Open Cinema" else "Explore",
            secondaryLabel = "Store",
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
            language = prefs.language.ifBlank { "en" },
            clock24 = true,
            showWeather = true,
            profileName = prefs.receiverName.ifBlank { "Home" },
            uiMode = AdaptiveUiMode.fromWire(prefs.uiMode),
            haConnected = prefs.haUrl.isNotBlank(),
            haSummary = if (prefs.haUrl.isNotBlank()) "Connected" else "Not configured",
            hubConnected = prefs.mediaHubBaseUrl.isNotBlank(),
            cecStatus = linuxRuntime?.cecStatusSummary() ?: "Software bridge (HA / :8765)",
            idleSleepMinutes = prefs.idleSleepMinutes,
            appVersion = "1.6.2",
            platformLabel = if (isLinux) "Cevlon Linux TV OS" else "Cevlon Windows TV Mode",
            companionPort = prefs.companionPort,
            canSwitchToDesktop = true,
        ),
        visibleTabs = TvLauncherTab.entries,
        statusToast = state.toast,
    )

    CompositionLocalProvider(LocalTvPlatformBridge provides platformBridge) {
        Box(modifier = Modifier.fillMaxSize().desktopBackKey { onToggleFullscreen() }) {
            CevlonTvShell(
                state = uiState,
                forceOobe = forceOobe || !prefs.setupCompleted,
                onHeroPrimary = { controller.navigate(DesktopRoute.CINEMA) },
                onAppClick = { app ->
                    when (app.id) {
                        "route:cinema" -> controller.navigate(DesktopRoute.CINEMA)
                        "route:music" -> controller.navigate(DesktopRoute.MUSIC)
                        "route:home" -> controller.navigate(DesktopRoute.GOOGLE_HOME)
                        "route:hermes" -> controller.navigate(DesktopRoute.HERMES_CHAT)
                        "route:store" -> controller.navigate(DesktopRoute.STORE)
                        "route:video" -> controller.navigate(DesktopRoute.VIDEO)
                        else -> linuxRuntime?.openWebApp(app.id)
                    }
                },
                onMediaClick = { item -> controller.openMediaById(item.id) },
                onStoreInstall = { entry -> controller.pluginHost.setPluginEnabled(entry.id, !entry.installed) },
                onClearNotifications = { controller.clearNotifications() },
                onSelectWallpaper = { id -> controller.updatePreferences { it.copy(tvWallpaperId = id) } },
                onSelectLayoutStyle = { style -> controller.updatePreferences { it.copy(tvHomeLayoutStyle = style.id) } },
                onSelectUiMode = { mode -> controller.setUiMode(mode) },
                onToggleClock24 = { _ -> },
                onToggleWeather = { _ -> },
                onSetIdleSleepMinutes = { mins -> controller.updatePreferences { it.copy(idleSleepMinutes = mins) } },
                onToggleExclusiveApp = { id, enabled ->
                    controller.updatePreferences { p ->
                        val set = p.tvExclusiveAppsDisabledCsv.split(',').map { it.trim() }.filter { it.isNotBlank() }.toMutableSet()
                        if (enabled) set.remove(id) else set.add(id)
                        p.copy(tvExclusiveAppsDisabledCsv = set.sorted().joinToString(","))
                    }
                },
                onOpenDesktopSettings = { onSwitchToDesktop(); controller.navigate(DesktopRoute.SETTINGS) },
                onTriggerUpdateCheck = { controller.updateManager.checkNow() },
                onSwitchToDesktop = onSwitchToDesktop,
                onFinishOobe = { controller.updatePreferences { it.copy(setupCompleted = true) } },
                onUserActivity = { controller.recordTvUserActivity("ui") },
                hermesSlot = { HermesHubView(controller) },
            )
        }
    }
}
