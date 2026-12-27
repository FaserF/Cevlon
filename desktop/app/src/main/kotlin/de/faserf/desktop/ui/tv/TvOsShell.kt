// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.tv

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.desktop.linux.LinuxTvRuntime
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.style.DesktopWallpaperStyleStore
import de.faserf.desktop.ui.DesktopPlayerOverlay
import de.faserf.desktop.ui.DesktopRouteContent
import de.faserf.desktop.ui.RemoteAgentPanelCallbacks
import de.faserf.desktop.ui.RemoteAgentPanelState
import de.faserf.tvshell.TvOobeState
import de.faserf.tvshell.TvShellTab
import de.faserf.wallpaperstyle.WallpaperCatalogRegistry
import kotlinx.coroutines.delay
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * 1:1 Google TV / Apple TV-inspired 10-ft `TV_TONAL_GLASS` shell shared identically across:
 * - Cevlon Linux TV OS (iMac12,2 & Dell Precision HDMI)
 * - Windows Gaming PC Couch TV Mode
 */
@Composable
fun TvOsShell(
    controller: DesktopAppController,
    linuxRuntime: LinuxTvRuntime? = null,
    forceOobe: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    onExitTvModeToDesktop: () -> Unit = {},
) {
    val state by controller.state.collectAsState()
    val phoneLinkState by controller.phoneLink.state.collectAsState()
    val updateState by controller.updateManager.state.collectAsState()
    val styleState by DesktopWallpaperStyleStore.state.collectAsState()

    val language = if (state.preferences.language.startsWith("de", true)) "de" else "en"
    var activeTab by remember { mutableStateOf(TvShellTab.FOR_YOU) }
    var showSettings by remember { mutableStateOf(false) }
    var showNotifications by remember { mutableStateOf(false) }
    var showOobe by remember {
        mutableStateOf(
            !TvOobeState.shouldAutoBypass(
                forceOobe = forceOobe,
                alreadyCompleted = state.preferences.setupCompleted,
                bootstrapSkipOobe = false,
            ),
        )
    }

    var clockText by remember { mutableStateOf(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))) }
    LaunchedEffect(Unit) {
        while (true) {
            clockText = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
            delay(15_000L)
        }
    }

    val unreadCount = phoneLinkState.notifications.size + if (updateState.available != null) 1 else 0
    val wpEntry = remember(styleState.selectedWallpaperId) {
        WallpaperCatalogRegistry.findById(styleState.selectedWallpaperId)
    }
    val accent = wpEntry?.let { Color(it.accentHintArgb) } ?: Color(0xFF38BDF8)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF070A0F))
            .testTag("tv-os-shell"),
    ) {
        // Ambient TV wallpaper gradient backdrop
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            accent.copy(alpha = 0.24f),
                            Color(0xFF0B101B),
                            Color(0xFF05070B),
                        ),
                    ),
                ),
        )

        // Subtle top header scrim mirroring Android TV GoogleTvShell
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.56f),
                            Color.Black.copy(alpha = 0.20f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )

        Column(modifier = Modifier.fillMaxSize()) {
            TvTopHeaderBar(
                selectedTab = activeTab,
                language = language,
                clockText = clockText,
                unreadCount = unreadCount,
                accentColor = accent,
                onSelectTab = { activeTab = it },
                onOpenSearch = { controller.toggleQuickSearch(true) },
                onOpenNotifications = {
                    showSettings = false
                    showNotifications = !showNotifications
                },
                onOpenSettings = {
                    showNotifications = false
                    showSettings = !showSettings
                },
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 40.dp, vertical = 12.dp),
            ) {
                when (activeTab) {
                    TvShellTab.FOR_YOU -> TvHomeScreen(
                        controller = controller,
                        linuxRuntime = linuxRuntime,
                        language = language,
                        accentColor = accent,
                        onOpenTab = { activeTab = it },
                        onOpenSettings = { showSettings = true },
                    )
                    TvShellTab.MOVIES, TvShellTab.SERIES, TvShellTab.COLLECTIONS, TvShellTab.SEERR, TvShellTab.LIVE_TV -> {
                        LaunchedEffect(activeTab) { controller.navigate(DesktopRoute.CINEMA) }
                        DesktopRouteContent(state, controller, androidx.compose.runtime.rememberCoroutineScope(), { showSettings = true }, RemoteAgentPanelState(), RemoteAgentPanelCallbacks())
                    }
                    TvShellTab.MUSIC -> {
                        LaunchedEffect(activeTab) { controller.navigate(DesktopRoute.MUSIC) }
                        DesktopRouteContent(state, controller, androidx.compose.runtime.rememberCoroutineScope(), { showSettings = true }, RemoteAgentPanelState(), RemoteAgentPanelCallbacks())
                    }
                    TvShellTab.HOME_ASSISTANT -> {
                        LaunchedEffect(activeTab) { controller.navigate(DesktopRoute.GOOGLE_HOME) }
                        DesktopRouteContent(state, controller, androidx.compose.runtime.rememberCoroutineScope(), { showSettings = true }, RemoteAgentPanelState(), RemoteAgentPanelCallbacks())
                    }
                    TvShellTab.HERMES -> {
                        LaunchedEffect(activeTab) { controller.navigate(DesktopRoute.HUB) }
                        DesktopRouteContent(state, controller, androidx.compose.runtime.rememberCoroutineScope(), { showSettings = true }, RemoteAgentPanelState(), RemoteAgentPanelCallbacks())
                    }
                    TvShellTab.AGENTS -> {
                        LaunchedEffect(activeTab) { controller.navigate(DesktopRoute.AGENTS) }
                        DesktopRouteContent(state, controller, androidx.compose.runtime.rememberCoroutineScope(), { showSettings = true }, RemoteAgentPanelState(), RemoteAgentPanelCallbacks())
                    }
                    TvShellTab.STORE -> TvStoreScreen(
                        controller = controller,
                        linuxRuntime = linuxRuntime,
                        language = language,
                        accentColor = accent,
                    )
                    TvShellTab.WIDGETS -> TvHomeScreen(
                        controller = controller,
                        linuxRuntime = linuxRuntime,
                        language = language,
                        accentColor = accent,
                        onOpenTab = { activeTab = it },
                        onOpenSettings = { showSettings = true },
                        widgetsOnly = true,
                    )
                }
            }
        }

        // Fullscreen video playback overlay
        state.playback?.takeIf { !it.isAudioOnly }?.let { playback ->
            DesktopPlayerOverlay(
                playback = playback,
                controller = controller,
                onToggleFullscreen = onToggleFullscreen,
            )
        }

        // Slide-over Notification Center
        AnimatedVisibility(
            visible = showNotifications,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            TvNotificationDrawer(
                controller = controller,
                language = language,
                onClose = { showNotifications = false },
            )
        }

        // Slide-over TV OS System Settings
        AnimatedVisibility(
            visible = showSettings,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            TvOsSettingsOverlay(
                controller = controller,
                linuxRuntime = linuxRuntime,
                language = language,
                onOpenOobe = {
                    showSettings = false
                    showOobe = true
                },
                onSwitchToDesktop = onExitTvModeToDesktop,
                onClose = { showSettings = false },
            )
        }

        // Google-TV-style Smart First-Run Setup (OOBE)
        if (showOobe) {
            TvOobeWizard(
                controller = controller,
                linuxRuntime = linuxRuntime,
                language = language,
                accentColor = accent,
                onFinished = {
                    controller.updatePreferences { it.copy(setupCompleted = true) }
                    showOobe = false
                },
            )
        }
    }
}

@Composable
private fun TvTopHeaderBar(
    selectedTab: TvShellTab,
    language: String,
    clockText: String,
    unreadCount: Int,
    accentColor: Color,
    onSelectTab: (TvShellTab) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val visibleTabs = remember {
        listOf(
            TvShellTab.FOR_YOU,
            TvShellTab.MOVIES,
            TvShellTab.SERIES,
            TvShellTab.LIVE_TV,
            TvShellTab.MUSIC,
            TvShellTab.HOME_ASSISTANT,
            TvShellTab.HERMES,
            TvShellTab.STORE,
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 40.dp, vertical = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(visibleTabs) { tab ->
                val isSelected = tab == selectedTab
                var focused by remember { mutableStateOf(false) }
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .focusable()
                        .onFocusChanged { focused = it.isFocused }
                        .clickable { onSelectTab(tab) }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = tab.localizedLabel(language),
                        color = when {
                            focused -> Color.White
                            isSelected -> Color.White
                            else -> Color.White.copy(alpha = 0.68f)
                        },
                        fontSize = 18.sp,
                        fontWeight = if (isSelected || focused) FontWeight.SemiBold else FontWeight.Normal,
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .width(if (isSelected || focused) 28.dp else 0.dp)
                            .height(3.dp)
                            .clip(CircleShape)
                            .background(if (focused) accentColor else Color.White),
                    )
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvHeaderIconButton(icon = Icons.Default.Search, contentDescription = "Search", onClick = onOpenSearch)
            Box {
                TvHeaderIconButton(icon = Icons.Default.Notifications, contentDescription = "Notifications", onClick = onOpenNotifications)
                if (unreadCount > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFEF4444)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(unreadCount.coerceAtMost(9).toString(), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            TvHeaderIconButton(icon = Icons.Default.Settings, contentDescription = "Settings", onClick = onOpenSettings)
            Spacer(Modifier.width(8.dp))
            Text(
                text = clockText,
                color = Color.White.copy(alpha = 0.96f),
                fontSize = 40.sp,
                fontWeight = FontWeight.Light,
                letterSpacing = (-1).sp,
            )
        }
    }
}

@Composable
private fun TvHeaderIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (focused) Color.White.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.08f))
            .border(1.dp, if (focused) Color.White else Color.White.copy(alpha = 0.14f), CircleShape)
            .focusable()
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}
