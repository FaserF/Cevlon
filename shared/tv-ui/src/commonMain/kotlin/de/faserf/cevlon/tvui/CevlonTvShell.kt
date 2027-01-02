// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cevlon.tvui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import de.faserf.tvshell.AdaptiveUiMode
import de.faserf.tvshell.CastReceiverConfig
import de.faserf.tvshell.TvOobeState
import de.faserf.tvshell.TvOobeStep
import de.faserf.tvshell.TvOperatingMode
import de.faserf.tvui.TvAmbientScreensaver
import de.faserf.tvui.TvBackdropHost
import de.faserf.tvui.TvClassicMinimalHeader
import de.faserf.tvui.TvDesignTheme
import de.faserf.tvui.TvGoogleTopHeader
import de.faserf.tvui.TvLayout
import de.faserf.tvui.TvTopTabItem
import de.faserf.tvui.TvZeroTouchSetupScreen

/**
 * Single-source 1:1 Cevlon TV OS shell compiled identically for Android TV,
 * Linux TV OS (iMac12,2 / Dell / HA FUTRO S740), and Windows Gaming PC TV Mode.
 */
@Composable
fun CevlonTvShell(
    state: CevlonTvUiState,
    forceOobe: Boolean = false,
    onHeroPrimary: () -> Unit = {},
    onHeroSecondary: () -> Unit = {},
    onAppClick: (TvAppTileModel) -> Unit = {},
    onMediaClick: (TvMediaItemModel) -> Unit = {},
    onHaToggle: (TvHaTileModel) -> Unit = {},
    onStoreInstall: (TvStoreEntryModel) -> Unit = {},
    onClearNotifications: () -> Unit = {},
    onSelectWallpaper: (String) -> Unit = {},
    onSelectLayoutStyle: (TvHomeLayoutStyle) -> Unit = {},
    onSelectUiMode: (AdaptiveUiMode) -> Unit = {},
    onToggleClock24: (Boolean) -> Unit = {},
    onToggleWeather: (Boolean) -> Unit = {},
    onSetIdleSleepMinutes: (Int) -> Unit = {},
    onToggleExclusiveApp: (String, Boolean) -> Unit = { _, _ -> },
    onOpenDesktopSettings: () -> Unit = {},
    onTriggerUpdateCheck: () -> Unit = {},
    onSwitchToDesktop: () -> Unit = {},
    onFinishOobe: () -> Unit = {},
    onUserActivity: () -> Unit = {},
    onOpenCecSettings: () -> Unit = onOpenDesktopSettings,
    onOpenAboutInfo: () -> Unit = onOpenDesktopSettings,
    onOpenCompanionApi: () -> Unit = onOpenDesktopSettings,
    onNotificationClick: (TvNotificationModel) -> Unit = {},
    onSelectOperatingMode: (TvOperatingMode) -> Unit = {},
    onUpdateCastReceivers: (CastReceiverConfig) -> Unit = {},
    onRefreshQr: () -> Unit = {},
    onLocalRemoteInteraction: () -> Unit = {},
    isTv: Boolean = false,
    previewCoordinator: de.faserf.tvui.preview.TvInlinePreviewCoordinator? = null,
    onPreviewActivate: ((itemId: String?, startSeconds: Double) -> Unit)? = null,
    previewVideoSlot: (@Composable (de.faserf.tvui.preview.TvActivePreviewState, (Long, Long, Boolean, Boolean) -> Unit) -> Unit)? = null,
    hermesSlot: (@Composable () -> Unit)? = null,
    subTabOverrideSlot: (@Composable (TvLauncherTab) -> Unit)? = null,
) {
    var drawer by remember(forceOobe) { mutableStateOf(TvDrawerState(showOobe = forceOobe)) }
    var focusedBackdrop by remember { mutableStateOf<String?>(null) }
    var oobeSelectedMode by remember { mutableStateOf(state.settings.operatingMode) }
    var hadLocalRemote by remember { mutableStateOf(state.qrSetup.hadLocalRemoteInteraction) }

    val activeBackdrop = focusedBackdrop
        ?.takeIf { it.isNotBlank() }
        ?: state.hero.backdropUrl?.takeIf { it.isNotBlank() }
        ?: TvWallpaperOption.resolve(state.settings.wallpaperId)
    val isSubTab = drawer.selectedTab != TvLauncherTab.FOR_YOU
    val exclusiveApps = remember(state.allApps) { state.allApps.filter { it.isExclusiveLinux } }

    TvDesignTheme {
        // Screen 1 Zero-Touch QR Setup fullscreen takeover
        if (drawer.showOobe && drawer.oobeStep == TvOobeStep.PAIRING_REMOTE && state.qrSetup.qrUrl.isNotBlank()) {
            TvZeroTouchSetupScreen(
                state = state.qrSetup.copy(
                    hadLocalRemoteInteraction = hadLocalRemote,
                    selectedModeWire = oobeSelectedMode.wire,
                    language = state.settings.language,
                ),
                onSelectMode = { wire ->
                    hadLocalRemote = true
                    onLocalRemoteInteraction()
                    oobeSelectedMode = TvOperatingMode.fromWire(wire)
                    onSelectOperatingMode(oobeSelectedMode)
                },
                onContinueWithRemote = {
                    hadLocalRemote = true
                    onLocalRemoteInteraction()
                    oobeSelectedMode = TvOperatingMode.FULL_TV
                    drawer = drawer.copy(oobeStep = TvOobeStep.LANGUAGE)
                },
                onRefreshQr = onRefreshQr,
                onSkip = {
                    drawer = drawer.copy(showOobe = false)
                    onFinishOobe()
                },
            )
            return@TvDesignTheme
        }

        // Permanent Chromecast-style Ambient Screensaver in Cast-Only mode when idle
        val showCastOnlyAmbient = state.settings.operatingMode == TvOperatingMode.CAST_ONLY &&
            !state.isPlaybackActive &&
            !drawer.showOobe &&
            !drawer.showSettings
        if (showCastOnlyAmbient) {
            TvAmbientScreensaver(
                state = state.ambient.copy(
                    backdropUrl = state.ambient.backdropUrl ?: activeBackdrop,
                    clock24 = state.settings.clock24,
                    language = state.settings.language,
                    weatherTempC = state.ambient.weatherTempC ?: state.settings.weatherTempC,
                    weatherLabel = state.ambient.weatherLabel.ifBlank { state.settings.weatherLabel },
                    activeReceivers = state.settings.castReceivers.activeProtocolLabels(),
                ),
                onRequestExitCastOnly = {
                    onUserActivity()
                    drawer = drawer.copy(showSettings = true, settingsSection = "cast")
                },
            )
            return@TvDesignTheme
        }

        Box(modifier = Modifier.fillMaxSize()) {
            TvBackdropHost(
                imageModel = activeBackdrop,
                showScrims = true,
                subTabScrimAlpha = if (isSubTab) TvLayout.SubTabScrimAlpha else 0f,
            )

            // Main Content (Home or Sub-Tab)
            if (!isSubTab) {
                CevlonTvHomeContent(
                    state = state,
                    onFocusBackdrop = { url -> onUserActivity(); focusedBackdrop = url },
                    onHeroPrimary = { onUserActivity(); onHeroPrimary() },
                    onHeroSecondary = { onUserActivity(); drawer = drawer.copy(selectedTab = TvLauncherTab.STORE); onHeroSecondary() },
                    onAppClick = { onUserActivity(); onAppClick(it) },
                    onOpenAllApps = { onUserActivity(); drawer = drawer.copy(showAllApps = true, showSettings = false, showNotifications = false) },
                    onMediaClick = { onUserActivity(); onMediaClick(it) },
                    onHaToggle = { onUserActivity(); onHaToggle(it) },
                    isTv = isTv,
                    previewCoordinator = previewCoordinator,
                    onPreviewActivate = onPreviewActivate,
                    previewVideoSlot = previewVideoSlot,
                )
            } else {
                CevlonTvSubTabContent(
                    tab = drawer.selectedTab,
                    state = state,
                    onFocusBackdrop = { url -> onUserActivity(); focusedBackdrop = url },
                    onMediaClick = { onUserActivity(); onMediaClick(it) },
                    onHaToggle = { onUserActivity(); onHaToggle(it) },
                    onStoreInstall = { onUserActivity(); onStoreInstall(it) },
                    onAppClick = { onUserActivity(); onAppClick(it) },
                    hermesSlot = hermesSlot,
                    subTabOverrideSlot = subTabOverrideSlot,
                )
            }

            // Header (Google TV Tabs default or Classic Minimal Dock header)
            if (state.settings.layoutStyle == TvHomeLayoutStyle.CLASSIC_DOCK && !isSubTab) {
                TvClassicMinimalHeader(
                    profileLabel = state.settings.profileName,
                    onOpenProfiles = { onUserActivity(); drawer = drawer.copy(showSettings = true, settingsSection = "root") },
                    onOpenHomeAssistant = { onUserActivity(); drawer = drawer.copy(selectedTab = TvLauncherTab.HOME) },
                    onOpenSettings = { onUserActivity(); drawer = drawer.copy(showSettings = true, settingsSection = "root", showNotifications = false, showAllApps = false) },
                    clock24 = state.settings.clock24,
                    language = state.settings.language,
                    showWeather = state.settings.showWeather,
                    weatherTempC = state.settings.weatherTempC,
                    weatherLabel = state.settings.weatherLabel,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            } else {
                TvGoogleTopHeader(
                    tabs = state.visibleTabs.map { TvTopTabItem(it.id, it.label) },
                    selectedTabId = drawer.selectedTab.id,
                    onSelectTab = { id ->
                        onUserActivity()
                        val tab = TvLauncherTab.entries.firstOrNull { it.id == id } ?: TvLauncherTab.FOR_YOU
                        drawer = drawer.copy(selectedTab = tab)
                        if (tab == TvLauncherTab.FOR_YOU) focusedBackdrop = null
                    },
                    onOpenSettings = { onUserActivity(); drawer = drawer.copy(showSettings = true, settingsSection = "root", showNotifications = false, showAllApps = false) },
                    onOpenNotifications = { onUserActivity(); drawer = drawer.copy(showNotifications = true, showSettings = false, showAllApps = false) },
                    onOpenProfiles = { onUserActivity(); drawer = drawer.copy(showSettings = true, settingsSection = "root") },
                    profileLabel = state.settings.profileName,
                    notificationCount = state.notifications.size,
                    isScrolled = isSubTab,
                    clock24 = state.settings.clock24,
                    language = state.settings.language,
                    showWeather = state.settings.showWeather,
                    weatherTempC = state.settings.weatherTempC,
                    weatherLabel = state.settings.weatherLabel,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            }

            // Right-side sliding TV drawers matching docs/screenshots/settings.webp
            val anyDrawerOpen = drawer.showSettings || drawer.showNotifications || drawer.showAllApps || drawer.showOobe
            AnimatedVisibility(
                visible = anyDrawerOpen,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.25f))
                        .then(
                            if (!drawer.showOobe) {
                                Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    onUserActivity()
                                    drawer = drawer.copy(showSettings = false, showNotifications = false, showAllApps = false)
                                }
                            } else {
                                Modifier
                            },
                        ),
                )
            }
            AnimatedVisibility(
                visible = anyDrawerOpen,
                enter = slideInHorizontally { it },
                exit = slideOutHorizontally { it },
                modifier = Modifier.align(Alignment.CenterEnd),
            ) {
                when {
                    drawer.showOobe -> CevlonTvOobeDrawer(
                        step = drawer.oobeStep,
                        companionPort = state.settings.companionPort,
                        selectedOperatingMode = oobeSelectedMode,
                        hadLocalRemoteInteraction = hadLocalRemote,
                        language = state.settings.language,
                        onSelectOperatingMode = { mode ->
                            oobeSelectedMode = mode
                            onSelectOperatingMode(mode)
                        },
                        onNext = {
                            onUserActivity()
                            val next = TvOobeState(currentStep = drawer.oobeStep).next().currentStep
                            if (drawer.oobeStep == TvOobeStep.DONE || drawer.oobeStep == TvOobeStep.MODE_CHOICE || next == drawer.oobeStep) {
                                onSelectOperatingMode(oobeSelectedMode)
                                drawer = drawer.copy(showOobe = false)
                                onFinishOobe()
                            } else {
                                drawer = drawer.copy(oobeStep = next)
                            }
                        },
                        onSkip = { drawer = drawer.copy(showOobe = false); onFinishOobe() },
                    )
                    drawer.showSettings -> CevlonTvSettingsDrawer(
                        section = drawer.settingsSection,
                        settings = state.settings,
                        exclusiveApps = exclusiveApps,
                        exclusiveAppsEnabled = state.exclusiveAppsEnabled,
                        onNavigateSection = { drawer = drawer.copy(settingsSection = it) },
                        onSelectWallpaper = onSelectWallpaper,
                        onSelectLayoutStyle = onSelectLayoutStyle,
                        onSelectUiMode = onSelectUiMode,
                        onToggleClock24 = onToggleClock24,
                        onToggleWeather = onToggleWeather,
                        onSetIdleSleepMinutes = onSetIdleSleepMinutes,
                        onToggleExclusiveApp = onToggleExclusiveApp,
                        onOpenDesktopSettings = onOpenDesktopSettings,
                        onTriggerUpdateCheck = onTriggerUpdateCheck,
                        onSwitchToDesktop = onSwitchToDesktop,
                        onBack = { drawer = drawer.copy(showSettings = false, settingsSection = "root") },
                        onOpenCecSettings = onOpenCecSettings,
                        onOpenAboutInfo = onOpenAboutInfo,
                        onOpenCompanionApi = onOpenCompanionApi,
                        onSelectOperatingMode = onSelectOperatingMode,
                        onUpdateCastReceivers = onUpdateCastReceivers,
                    )
                    drawer.showNotifications -> CevlonTvNotificationsDrawer(
                        notifications = state.notifications,
                        onClearAll = onClearNotifications,
                        onBack = { drawer = drawer.copy(showNotifications = false) },
                        onNotificationClick = onNotificationClick,
                    )
                    drawer.showAllApps -> CevlonTvAllAppsDrawer(
                        apps = state.allApps,
                        onLaunch = { drawer = drawer.copy(showAllApps = false); onAppClick(it) },
                        onBack = { drawer = drawer.copy(showAllApps = false) },
                    )
                }
            }

            if (!state.statusToast.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 24.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xE6101827))
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                ) {
                    Text(state.statusToast, style = MaterialTheme.typography.bodyMedium, color = Color.White)
                }
            }
        }
    }
}
