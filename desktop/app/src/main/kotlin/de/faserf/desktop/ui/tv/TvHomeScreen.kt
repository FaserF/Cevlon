// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Store
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.desktop.linux.LinuxTvRuntime
import de.faserf.desktop.state.DesktopAppController
import de.faserf.tvshell.TvShellTab

private data class TvDockEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val tint: Color,
    val onOpen: () -> Unit,
)

/**
 * 1:1 Google TV 10-ft `Start` screen: Hero Spotlight, Apps & PWAs Dock,
 * Continue Watching, Music Continue, and Smart Home quick actions.
 */
@Composable
fun TvHomeScreen(
    controller: DesktopAppController,
    linuxRuntime: LinuxTvRuntime?,
    language: String,
    accentColor: Color,
    onOpenTab: (TvShellTab) -> Unit,
    onOpenSettings: () -> Unit,
    widgetsOnly: Boolean = false,
) {
    val state by controller.state.collectAsState()
    val de = language == "de"

    val pwaEntries = remember(state.preferences.activePreset) { controller.pwaLauncher.loadVisible() }
    val installedLinuxApps = remember(linuxRuntime) {
        linuxRuntime?.appCatalog?.listInstalledApps()?.take(10).orEmpty()
    }

    val coreDock = remember(language, onOpenTab, onOpenSettings) {
        listOf(
            TvDockEntry("cinema", if (de) "Kino" else "Cinema", "Jellyfin / MPV", Icons.Default.Movie, Color(0xFF38BDF8)) { onOpenTab(TvShellTab.MOVIES) },
            TvDockEntry("music", if (de) "Musik" else "Music", "Multi-Provider", Icons.Default.LibraryMusic, Color(0xFF34D399)) { onOpenTab(TvShellTab.MUSIC) },
            TvDockEntry("home", if (de) "Zuhause" else "Smart Home", "Home Assistant", Icons.Default.Home, Color(0xFFFBBF24)) { onOpenTab(TvShellTab.HOME_ASSISTANT) },
            TvDockEntry("hermes", "Hermes AI", if (de) "Assistent" else "Assistant", Icons.Default.AutoAwesome, Color(0xFFA78BFA)) { onOpenTab(TvShellTab.HERMES) },
            TvDockEntry("store", "App Store", if (de) "Plugins & Apps" else "Plugins & Apps", Icons.Default.Store, Color(0xFFF472B6)) { onOpenTab(TvShellTab.STORE) },
            TvDockEntry("livetv", "Live TV", "EPG & Streams", Icons.Default.Tv, Color(0xFF60A5FA)) { onOpenTab(TvShellTab.LIVE_TV) },
            TvDockEntry("settings", if (de) "Einstellungen" else "Settings", "BT · Wi-Fi · OTA", Icons.Default.Settings, Color(0xFF94A3B8), onOpenSettings),
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(26.dp),
        contentPadding = PaddingValues(bottom = 36.dp),
    ) {
        if (!widgetsOnly) {
            item {
                val hero = state.cinemaItems.firstOrNull()
                TvHeroSpotlight(
                    title = hero?.name ?: if (de) "Willkommen bei Cevlon TV" else "Welcome to Cevlon TV",
                    subtitle = if (hero != null) {
                        "${hero.year ?: ""} · ${if (de) "Bereit zum Weiterschauen" else "Ready to resume"}"
                    } else {
                        if (de) "Dein minimalistisches Mini-OS mit 58 Plugins, Kino, Musik & Home Assistant"
                        else "Your minimal Mini-OS with 58 plugins, Cinema, Music & Home Assistant"
                    },
                    primaryLabel = if (de) "Starten" else "Watch Now",
                    accentColor = accentColor,
                    onPrimary = { onOpenTab(TvShellTab.MOVIES) },
                    onSecondary = { onOpenTab(TvShellTab.STORE) },
                    secondaryLabel = if (de) "App Store öffnen" else "Open Store",
                )
            }
        }

        item {
            TvRowTitle(if (de) "Deine Apps & Hubs" else "Your Apps & Hubs")
            Spacer(Modifier.height(10.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                items(coreDock, key = { it.id }) { item ->
                    TvGlassCard(
                        title = item.title,
                        subtitle = item.subtitle,
                        icon = item.icon,
                        accent = item.tint,
                        onClick = item.onOpen,
                    )
                }
            }
        }

        if (state.cinemaItems.isNotEmpty()) {
            item {
                TvRowTitle(if (de) "Weiterschauen" else "Continue Watching")
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(state.cinemaItems.take(12), key = { it.id }) { media ->
                        TvGlassCard(
                            title = media.name,
                            subtitle = media.year?.toString() ?: "Cinema",
                            icon = Icons.Default.PlayArrow,
                            accent = accentColor,
                            onClick = { onOpenTab(TvShellTab.MOVIES) },
                        )
                    }
                }
            }
        }

        if (pwaEntries.isNotEmpty() || installedLinuxApps.isNotEmpty()) {
            item {
                TvRowTitle(if (de) "Web- & System-Apps" else "Web & System Apps")
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(pwaEntries, key = { "pwa-${it.id}" }) { pwa ->
                        TvGlassCard(
                            title = pwa.name,
                            subtitle = "Web PWA",
                            icon = Icons.Default.Apps,
                            accent = Color(0xFF2DD4BF),
                            onClick = {
                                if (linuxRuntime != null) {
                                    linuxRuntime.launchWebApp(pwa.url, tvKiosk = true)
                                } else {
                                    controller.pwaLauncher.launch(pwa.url)
                                }
                            },
                        )
                    }
                    items(installedLinuxApps, key = { "lin-${it.id}" }) { app ->
                        TvGlassCard(
                            title = app.name,
                            subtitle = "Linux App",
                            icon = Icons.Default.Apps,
                            accent = Color(0xFF818CF8),
                            onClick = { linuxRuntime?.appCatalog?.launchApp(app) },
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                TvStatusTile(
                    label = "Cevlon Hub",
                    value = if (state.preferences.launcherAccountBaseUrl.isNotBlank()) "Connected" else "Standalone",
                    color = if (state.preferences.launcherAccountBaseUrl.isNotBlank()) Color(0xFF34D399) else Color(0xFF94A3B8),
                    modifier = Modifier.weight(1f),
                )
                TvStatusTile(
                    label = "Home Assistant",
                    value = if (state.preferences.haUrl.isNotBlank()) "Configured" else "Ready to pair",
                    color = if (state.preferences.haUrl.isNotBlank()) Color(0xFF38BDF8) else Color(0xFFFBBF24),
                    modifier = Modifier.weight(1f),
                )
                TvStatusTile(
                    label = "Companion Remote",
                    value = ":${state.preferences.companionPort}",
                    color = Color(0xFFA78BFA),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun TvHeroSpotlight(
    title: String,
    subtitle: String,
    primaryLabel: String,
    secondaryLabel: String,
    accentColor: Color,
    onPrimary: () -> Unit,
    onSecondary: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(210.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        accentColor.copy(alpha = 0.28f),
                        Color(0xFF111827).copy(alpha = 0.88f),
                        Color(0xFF090D16).copy(alpha = 0.94f),
                    ),
                ),
            )
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(24.dp))
            .padding(28.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.align(Alignment.CenterStart)) {
            Text(title, color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Color.White.copy(alpha = 0.78f), fontSize = 17.sp, maxLines = 2)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                TvActionPill(label = primaryLabel, primary = true, accent = accentColor, onClick = onPrimary)
                TvActionPill(label = secondaryLabel, primary = false, accent = accentColor, onClick = onSecondary)
            }
        }
    }
}

@Composable
private fun TvGlassCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .width(196.dp)
            .height(118.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                if (focused) Color.White.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.08f),
            )
            .border(
                width = if (focused) 2.5.dp else 1.dp,
                color = if (focused) Color.White else Color.White.copy(alpha = 0.12f),
                shape = RoundedCornerShape(18.dp),
            )
            .focusable()
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(28.dp))
        Column {
            Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Color.White.copy(alpha = 0.65f), fontSize = 12.sp, maxLines = 1)
        }
    }
}

@Composable
private fun TvStatusTile(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(16.dp))
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Color.White.copy(alpha = 0.72f), fontSize = 14.sp)
        Text(value, color = color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun TvRowTitle(text: String) {
    Text(text, color = Color.White.copy(alpha = 0.92f), fontSize = 19.sp, fontWeight = FontWeight.Medium)
}

@Composable
internal fun TvActionPill(label: String, primary: Boolean, accent: Color, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(
                when {
                    primary -> if (focused) Color.White else accent
                    focused -> Color.White.copy(alpha = 0.28f)
                    else -> Color.White.copy(alpha = 0.12f)
                },
            )
            .border(if (focused) 2.dp else 1.dp, Color.White.copy(alpha = if (focused) 1f else 0.2f), RoundedCornerShape(999.dp))
            .focusable()
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        Text(
            text = label,
            color = if (primary && focused) Color(0xFF0B101B) else if (primary) Color(0xFF06101B) else Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
