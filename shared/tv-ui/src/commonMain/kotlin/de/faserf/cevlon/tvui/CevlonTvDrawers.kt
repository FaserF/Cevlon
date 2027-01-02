// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cevlon.tvui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import de.faserf.tvshell.AdaptiveUiMode
import de.faserf.tvshell.CastReceiverConfig
import de.faserf.tvshell.TvOobeStep
import de.faserf.tvshell.TvOperatingMode
import de.faserf.tvui.TvFinalModeChoiceStep
import de.faserf.tvui.TvFocusSurface
import de.faserf.tvui.TvLazyPanel
import de.faserf.tvui.TvPanel
import de.faserf.tvui.TvSectionHeader
import de.faserf.tvui.TvSettingRow
import de.faserf.tvui.TvToggleRow

/** Right-side Settings drawer matching `docs/screenshots/settings.webp` 1:1. */
@Composable
fun CevlonTvSettingsDrawer(
    section: String,
    settings: TvSystemSettingsSnapshot,
    exclusiveApps: List<TvAppTileModel>,
    exclusiveAppsEnabled: Map<String, Boolean>,
    onNavigateSection: (String) -> Unit,
    onSelectWallpaper: (String) -> Unit,
    onSelectLayoutStyle: (TvHomeLayoutStyle) -> Unit,
    onSelectUiMode: (AdaptiveUiMode) -> Unit,
    onToggleClock24: (Boolean) -> Unit,
    onToggleWeather: (Boolean) -> Unit,
    onSetIdleSleepMinutes: (Int) -> Unit,
    onToggleExclusiveApp: (String, Boolean) -> Unit,
    onOpenDesktopSettings: () -> Unit,
    onTriggerUpdateCheck: () -> Unit,
    onSwitchToDesktop: () -> Unit,
    onBack: () -> Unit,
    onOpenCecSettings: () -> Unit = onOpenDesktopSettings,
    onOpenAboutInfo: () -> Unit = onOpenDesktopSettings,
    onOpenCompanionApi: () -> Unit = onOpenDesktopSettings,
    onSelectOperatingMode: (TvOperatingMode) -> Unit = {},
    onUpdateCastReceivers: (CastReceiverConfig) -> Unit = {},
) {
    when (section) {
        "wallpapers" -> TvPanel(title = "Wallpapers", onBack = { onNavigateSection("root") }) {
            TvWallpaperOption.BUILT_IN.forEach { wp ->
                TvSettingRow(
                    title = wp.title,
                    icon = Icons.Default.Wallpaper,
                    selected = settings.wallpaperId == wp.id,
                    onClick = { onSelectWallpaper(wp.id) },
                )
            }
        }
        "home" -> TvPanel(title = "Home screen", onBack = { onNavigateSection("root") }) {
            TvSectionHeader("Layout")
            TvHomeLayoutStyle.entries.forEach { style ->
                TvSettingRow(
                    title = style.label,
                    subtitle = if (style == TvHomeLayoutStyle.CLASSIC_DOCK) "Minimal wallpaper + floating dock" else "Top tabs + hero + rows",
                    icon = Icons.Default.Home,
                    selected = settings.layoutStyle == style,
                    onClick = { onSelectLayoutStyle(style) },
                )
            }
            if (exclusiveApps.isNotEmpty()) {
                TvSectionHeader("Exclusive Linux Apps on TV")
                exclusiveApps.forEach { app ->
                    val enabled = exclusiveAppsEnabled[app.id] ?: true
                    TvToggleRow(
                        title = app.title,
                        subtitle = app.category,
                        checked = enabled,
                        onCheckedChange = { onToggleExclusiveApp(app.id, it) },
                    )
                }
            }
        }
        "clock" -> TvPanel(title = "Clock & weather", onBack = { onNavigateSection("root") }) {
            TvToggleRow("24-hour clock", checked = settings.clock24, onCheckedChange = onToggleClock24)
            TvToggleRow("Show weather", checked = settings.showWeather, onCheckedChange = onToggleWeather)
        }
        "device" -> TvPanel(title = "Device & Power", onBack = { onNavigateSection("root") }) {
            TvSectionHeader("UI Mode")
            listOf(AdaptiveUiMode.AUTO, AdaptiveUiMode.TV, AdaptiveUiMode.DESKTOP, AdaptiveUiMode.MOBILE).forEach { mode ->
                TvSettingRow(
                    title = mode.name.lowercase().replaceFirstChar { it.uppercase() },
                    icon = if (mode == AdaptiveUiMode.TV) Icons.Default.Tv else Icons.Default.DesktopWindows,
                    selected = settings.uiMode == mode,
                    onClick = { onSelectUiMode(mode) },
                )
            }
            TvSectionHeader("Power & HDMI-CEC")
            TvSettingRow(title = "HDMI-CEC", subtitle = settings.cecStatus, icon = Icons.Default.Tv, onClick = onOpenCecSettings)
            listOf(0 to "Never", 5 to "5 min", 15 to "15 min", 30 to "30 min").forEach { (mins, label) ->
                TvSettingRow(
                    title = "Idle sleep: $label",
                    icon = Icons.Default.PowerSettingsNew,
                    selected = settings.idleSleepMinutes == mins,
                    onClick = { onSetIdleSleepMinutes(mins) },
                )
            }
            if (settings.canSwitchToDesktop) {
                TvSettingRow(title = "Switch to Desktop UI", icon = Icons.Default.DesktopWindows, onClick = onSwitchToDesktop)
            }
        }
        "cast" -> TvPanel(title = "Cast & Receivers", onBack = { onNavigateSection("root") }) {
            TvSectionHeader("Operating Mode")
            TvOperatingMode.entries.forEach { mode ->
                TvSettingRow(
                    title = mode.localizedLabel(settings.language),
                    subtitle = mode.localizedDescription(settings.language),
                    icon = Icons.Default.Tv,
                    selected = settings.operatingMode == mode,
                    onClick = { onSelectOperatingMode(mode) },
                )
            }
            TvSectionHeader("Receivers")
            val rx = settings.castReceivers
            TvToggleRow("Screen & Audio Mirror", checked = rx.screenMirrorEnabled, onCheckedChange = { onUpdateCastReceivers(rx.copy(screenMirrorEnabled = it)) })
            TvToggleRow("Spotify Connect", checked = rx.spotifyConnectEnabled, onCheckedChange = { onUpdateCastReceivers(rx.copy(spotifyConnectEnabled = it)) })
            TvToggleRow("YouTube Lounge (DIAL)", checked = rx.youtubeLoungeEnabled, onCheckedChange = { onUpdateCastReceivers(rx.copy(youtubeLoungeEnabled = it)) })
            TvToggleRow("DLNA MediaRenderer", checked = rx.dlnaDmrEnabled, onCheckedChange = { onUpdateCastReceivers(rx.copy(dlnaDmrEnabled = it)) })
            TvToggleRow("AirPlay (uxplay)", checked = rx.airplayEnabled, onCheckedChange = { onUpdateCastReceivers(rx.copy(airplayEnabled = it)) })
        }
        "about" -> TvPanel(title = "About", onBack = { onNavigateSection("root") }) {
            TvSettingRow(title = settings.platformLabel, subtitle = "Version ${settings.appVersion}", icon = Icons.Default.Info, onClick = onOpenAboutInfo)
            TvSettingRow(title = "Companion API", subtitle = "LAN Port :${settings.companionPort}", icon = Icons.Default.Hub, onClick = onOpenCompanionApi)
            TvSettingRow(title = "Updates", subtitle = settings.updateSummary, icon = Icons.Default.SystemUpdate, onClick = onTriggerUpdateCheck)
            TvSettingRow(title = "Full Desktop Settings", icon = Icons.Default.DesktopWindows, onClick = onOpenDesktopSettings)
        }
        else -> TvPanel(title = "Settings", onBack = onBack) {
            TvSettingRow("Wallpapers", icon = Icons.Default.Wallpaper, showChevron = true) { onNavigateSection("wallpapers") }
            TvSettingRow("Home screen", subtitle = settings.layoutStyle.label, icon = Icons.Default.Home, showChevron = true) { onNavigateSection("home") }
            TvSettingRow("Home Assistant", subtitle = settings.haSummary, icon = Icons.Default.Hub, showChevron = true) { onOpenDesktopSettings() }
            TvSettingRow("Clock & weather", icon = Icons.Default.Schedule, showChevron = true) { onNavigateSection("clock") }
            TvSettingRow("Profiles", subtitle = settings.profileName, icon = Icons.Default.Person, showChevron = true) { onOpenDesktopSettings() }
            TvSettingRow("Device", subtitle = "${settings.uiMode.name} · ${settings.cecStatus}", icon = Icons.Default.Tv, showChevron = true) { onNavigateSection("device") }
            TvSettingRow("Cast & Receivers", subtitle = settings.operatingMode.localizedLabel(settings.language), icon = Icons.Default.Tv, showChevron = true) { onNavigateSection("cast") }
            TvSettingRow("Updates", subtitle = settings.updateSummary, icon = Icons.Default.SystemUpdate) { onTriggerUpdateCheck() }
            TvSettingRow("About", subtitle = settings.appVersion, icon = Icons.Default.Info, showChevron = true) { onNavigateSection("about") }
        }
    }
}

@Composable
fun CevlonTvNotificationsDrawer(
    notifications: List<TvNotificationModel>,
    onClearAll: () -> Unit,
    onBack: () -> Unit,
    onNotificationClick: (TvNotificationModel) -> Unit = {},
) {
    TvLazyPanel(title = "Notifications", onBack = onBack) {
        if (notifications.isEmpty()) {
            item {
                Text(
                    "All caught up.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFAAB7CA),
                    modifier = Modifier.padding(12.dp),
                )
            }
        } else {
            item { TvSettingRow("Clear all", icon = Icons.Default.Notifications, onClick = onClearAll) }
            items(notifications, key = { it.id }) { n ->
                TvSettingRow(title = n.title, subtitle = "${n.source} · ${n.body}", icon = Icons.Default.Notifications, onClick = { onNotificationClick(n) })
            }
        }
    }
}

@Composable
fun CevlonTvAllAppsDrawer(
    apps: List<TvAppTileModel>,
    onLaunch: (TvAppTileModel) -> Unit,
    onBack: () -> Unit,
) {
    val grouped = remember(apps) { apps.groupBy { it.category } }
    TvLazyPanel(title = "All apps", onBack = onBack) {
        grouped.forEach { (cat, entries) ->
            item(key = "hdr_$cat") { TvSectionHeader(cat) }
            items(entries, key = { it.id }) { app ->
                TvSettingRow(
                    title = app.title,
                    subtitle = app.badge,
                    icon = Icons.Default.Apps,
                    onClick = { onLaunch(app) },
                )
            }
        }
    }
}

@Composable
fun CevlonTvOobeDrawer(
    step: TvOobeStep,
    companionPort: Int,
    selectedOperatingMode: TvOperatingMode = TvOperatingMode.FULL_TV,
    hadLocalRemoteInteraction: Boolean = true,
    language: String = "en",
    onSelectOperatingMode: (TvOperatingMode) -> Unit = {},
    onNext: () -> Unit,
    onSkip: () -> Unit,
) {
    TvPanel(title = "Welcome to Cevlon TV", onBack = onSkip) {
        if (step == TvOobeStep.MODE_CHOICE) {
            TvFinalModeChoiceStep(
                selectedModeWire = selectedOperatingMode.wire,
                hadLocalRemoteInteraction = hadLocalRemoteInteraction,
                language = language,
                onSelectMode = { wire -> onSelectOperatingMode(TvOperatingMode.fromWire(wire)) },
                onFinish = onNext,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            return@TvPanel
        }
        val (heading, detail) = when (step) {
            TvOobeStep.PAIRING_REMOTE -> "Pair Remote" to "Use Bluetooth controller, HDMI-CEC TV remote, Smartphone :$companionPort, or Home Assistant."
            TvOobeStep.LANGUAGE -> "Language" to "Choose your preferred display language in Settings anytime."
            TvOobeStep.NETWORK -> "Network" to "Connected via LAN/Wi-Fi. Companion API ready on port :$companionPort."
            TvOobeStep.HUB_AND_HA -> "Hub & Home Assistant" to "Link your account to sync media, settings, and exclusive Linux apps."
            TvOobeStep.DISPLAY_AUDIO -> "Display & Audio Check" to "HDMI output and audio sink are configured for 10-ft TV playback."
            TvOobeStep.MODE_CHOICE -> "Choose Mode" to "Pick Full TV Launcher or Cast-Only Ambient mode."
            TvOobeStep.DONE -> "Ready" to "Enjoy your unified Cevlon TV OS."
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(heading, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TvFocusSurface(
                onClick = onNext,
                shape = RoundedCornerShape(12.dp),
                containerColor = Color.White,
                focusedContainerColor = Color(0xFFDDE8FF),
                focusedContentColor = Color(0xFF0A0E17),
                unfocusedContentColor = Color(0xFF0A0E17),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (step == TvOobeStep.DONE) "Finish" else "Continue",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
            TvSettingRow(title = "Skip setup", onClick = onSkip)
        }
    }
}
