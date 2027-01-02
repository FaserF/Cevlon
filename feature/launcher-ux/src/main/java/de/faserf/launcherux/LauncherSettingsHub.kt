// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.launcherux

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Tv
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.TuningConfigStore
import de.faserf.common.UnifiedWallpaperStore

/**
 * Centered glassmorphic 3-way Launcher Virtual App modal:
 *  - Android System Settings (DEFAULT focus)
 *  - Hermes Agent
 *  - Launcher Settings
 */
@Composable
fun LauncherThreeWayPrompt(
    onSystemSettings: () -> Unit,
    onHermesAgent: () -> Unit,
    onLauncherSettings: () -> Unit,
    onDismiss: () -> Unit,
    isPhoneMode: Boolean = false,
) {
    val systemSubtitle = if (isPhoneMode) "System, display & network" else "TV system, display & network"
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.87f)), contentAlignment = Alignment.Center) {
        de.faserf.designsystem.components.AdaptiveChoiceSheet(
            title = de.faserf.common.ProjectIdentityDefaults.DISPLAY_NAME,
            subtitle = stringResource(R.string.ux_choose_destination),
            options = listOf(
                de.faserf.designsystem.components.AdaptiveChoiceOption(
                    id = "system",
                    title = "Android Settings",
                    subtitle = systemSubtitle,
                    icon = Icons.Default.Tv,
                    accent = MaterialTheme.colorScheme.primary,
                    onSelect = onSystemSettings,
                ),
                de.faserf.designsystem.components.AdaptiveChoiceOption(
                    id = "hermes",
                    title = "Hermes Agent",
                    subtitle = "Inspector, vitals & screensaver",
                    icon = Icons.Default.SmartToy,
                    accent = MaterialTheme.colorScheme.secondary,
                    onSelect = onHermesAgent,
                ),
                de.faserf.designsystem.components.AdaptiveChoiceOption(
                    id = "launcher",
                    title = "Launcher Settings",
                    subtitle = "Layout, MQTT & backups",
                    icon = Icons.Default.Settings,
                    accent = MaterialTheme.colorScheme.tertiary,
                    onSelect = onLauncherSettings,
                ),
            ),
            footerContent = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Surface(
                        onClick = onDismiss,
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                        colors = ClickableSurfaceDefaults.colors(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.27f), MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.inverseSurface, MaterialTheme.colorScheme.inverseOnSurface),
                    ) {
                        Text(stringResource(R.string.ux_close), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                    }
                }
            },
        )
    }
}

/**
 * Full-screen two-pane Google TV OS-style Settings UI:
 * Left category rail + right detail pane with smooth crossfade transitions.
 */
@Composable
fun LauncherSettingsHub(
    configStore: EcosystemConfigStore,
    onOpenCoreSettings: () -> Unit,
    onOpenAndroidSettings: () -> Unit,
    onOpenHermes: () -> Unit,
    onOpenMediaHub: () -> Unit,
    onOpenScreensaverSettings: () -> Unit,
    onResetDefaultLayout: () -> Unit,
    onRestoreLauncherTile: () -> Unit,
    onTriggerBackup: () -> Unit,
    onTriggerRestore: () -> Unit,
    tuningStore: TuningConfigStore? = null,
    ambilightStatusText: String = "",
    onAmbilightCalibrate: () -> Unit = {},
    onAmbilightRestore: () -> Unit = {},
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val cfg by configStore.state.collectAsState()
    var wallState by remember { mutableStateOf(UnifiedWallpaperStore.get(context)) }
    var selected by remember { mutableStateOf(SettingsCategory.System) }
    var notice by remember { mutableStateOf("") }
    BackHandler(onBack = onBack)

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.surfaceVariant)))
            .padding(horizontal = 36.dp, vertical = 22.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Column(Modifier.width(260.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.ux_settings), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp, bottom = 10.dp))
            SettingsCategory.entries.forEach { cat ->
                val active = cat == selected
                Surface(
                    onClick = { selected = cat },
                    modifier = Modifier.fillMaxWidth(),
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.20f) else Color.Transparent,
                        contentColor = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        focusedContainerColor = MaterialTheme.colorScheme.primary,
                        focusedContentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(cat.icon, null, modifier = Modifier.size(18.dp))
                        Text(cat.label, fontSize = 14.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Surface(
                onClick = onBack,
                modifier = Modifier.fillMaxWidth(),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                colors = ClickableSurfaceDefaults.colors(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.27f), MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.inverseSurface, MaterialTheme.colorScheme.inverseOnSurface),
            ) {
                Text(stringResource(R.string.ux_back_to_launcher), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.53f))
                .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.13f), RoundedCornerShape(20.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(selected.label, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                if (notice.isNotBlank()) Text(notice, color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
            }
            AnimatedContent(
                targetState = selected,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                modifier = Modifier.weight(1f),
                label = "SettingsPane",
            ) { cat ->
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 28.dp)) {
                    renderSettingsCategoryItems(
                        cat = cat, context = context, cfg = cfg, wallState = wallState,
                        configStore = configStore, tuningStore = tuningStore, ambilightStatusText = ambilightStatusText,
                        onUpdateWallState = { wallState = it }, onNotice = { notice = it },
                        onOpenCoreSettings = onOpenCoreSettings, onOpenAndroidSettings = onOpenAndroidSettings,
                        onOpenHermes = onOpenHermes, onOpenMediaHub = onOpenMediaHub,
                        onOpenScreensaverSettings = onOpenScreensaverSettings, onResetDefaultLayout = onResetDefaultLayout,
                        onRestoreLauncherTile = onRestoreLauncherTile, onTriggerBackup = onTriggerBackup,
                        onTriggerRestore = onTriggerRestore, onAmbilightCalibrate = onAmbilightCalibrate,
                        onAmbilightRestore = onAmbilightRestore,
                    )
                }
            }
        }
    }
}
