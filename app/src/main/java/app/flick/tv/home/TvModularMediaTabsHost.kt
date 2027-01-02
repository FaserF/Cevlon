// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.tv.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.R
import de.faserf.cinema.player.CinemaPlayerIntentBuilder
import de.faserf.cinema.ui.LiveTvEpgTab
import de.faserf.cinema.ui.ModularLibraryMode
import de.faserf.cinema.ui.ModularLibraryView
import de.faserf.cinema.ui.SeerrHubScreen
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.common.FaserfLogger

/**
 * Direct-launch helper for native Cinema playback with authenticated server & settings snapshots.
 * Used across modular tabs (`Movies`, `Series`, `Collections`, `Seerr`, `Live TV`) and Start rails.
 */
internal fun launchNativeCinemaItem(
    context: Context,
    ecosystem: FaserfEcosystemHost,
    itemId: String,
    serverId: String = "",
    title: String = "",
    startMs: Long = 0L,
    mediaSourceId: String? = null,
) {
    val vault = ecosystem.cinemaVaultManager.vault.value
    val targetServer = if (serverId.isNotBlank()) vault.findById(serverId) else vault.activeServer
    val srvJson = targetServer?.toJson()?.toString()
    val cfgJson = ecosystem.cinemaSettingsStore.current.exportJson(0)
    val intent = CinemaPlayerIntentBuilder.playItem(
        context = context,
        serverId = targetServer?.id ?: serverId,
        itemId = itemId,
        title = title,
        mediaSourceId = mediaSourceId,
        startMs = startMs,
        serverSnapshotJson = srvJson,
        settingsSnapshotJson = cfgJson,
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
        .onFailure { FaserfLogger.w("TvCinemaHost", "Native Cinema launch failed for $itemId", it) }
}

internal fun launchNativeCinemaChannel(
    context: Context,
    ecosystem: FaserfEcosystemHost,
    serverId: String,
    channelId: String,
    title: String,
) {
    val vault = ecosystem.cinemaVaultManager.vault.value
    val targetServer = vault.findById(serverId) ?: vault.activeServer
    val srvJson = targetServer?.toJson()?.toString()
    val cfgJson = ecosystem.cinemaSettingsStore.current.exportJson(0)
    val intent = CinemaPlayerIntentBuilder.playLiveChannel(
        context = context,
        serverId = targetServer?.id ?: serverId,
        channelId = channelId,
        title = title,
        serverSnapshotJson = srvJson,
        settingsSnapshotJson = cfgJson,
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
        .onFailure { FaserfLogger.w("TvCinemaHost", "Live TV launch failed for $channelId", it) }
}

@Composable
internal fun TvModularMediaTabContent(
    tab: LauncherTab,
    context: Context,
    ecosystem: FaserfEcosystemHost,
    topContentInset: Dp,
    onSelectTab: (LauncherTab) -> Unit = {},
    onMoveToHeader: (() -> Unit)? = null,
    onBindFocusAction: ((() -> Unit) -> Unit)?,
    onOpenExternalStream: (title: String, url: String) -> Unit,
) {
    val openDetail: (MediaItem) -> Unit = { item ->
        ecosystem.openOverlay(EcosystemOverlay.Cinema(initialItemId = item.id, serverId = item.serverId))
    }
    val playDirect: (MediaItem) -> Unit = { item ->
        launchNativeCinemaItem(
            context = context,
            ecosystem = ecosystem,
            itemId = item.id,
            serverId = item.serverId,
            title = item.name,
            startMs = item.playbackPositionMs,
        )
    }

    val mediaTabs = listOf(
        LauncherTab.Movies to "Movies",
        LauncherTab.Series to "Series",
        LauncherTab.Collections to "Collections",
        LauncherTab.Seerr to "Seerr",
        LauncherTab.LiveTv to "Live TV",
    )
    var extraMediaSection by rememberSaveable { mutableStateOf<String?>(null) }
    Column(modifier = Modifier.fillMaxSize().padding(top = topContentInset)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 44.dp, vertical = 6.dp)
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp && onMoveToHeader != null) {
                        onMoveToHeader(); true
                    } else false
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            mediaTabs.forEach { (mTab, label) ->
                val selected = extraMediaSection == null && tab == mTab
                Surface(
                    onClick = {
                        extraMediaSection = null
                        onSelectTab(mTab)
                    },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (selected) Color(0x3D60A5FA) else Color.White.copy(alpha = 0.09f),
                        contentColor = if (selected) Color.White else Color.White.copy(alpha = 0.85f),
                        focusedContainerColor = Color.White,
                        focusedContentColor = Color(0xFF0F172A),
                    ),
                    border = ClickableSurfaceDefaults.border(
                        border = Border(BorderStroke(1.dp, if (selected) Color(0xB860A5FA) else Color.White.copy(alpha = 0.16f)), shape = RoundedCornerShape(999.dp)),
                        focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(999.dp)),
                    ),
                ) {
                    Text(label, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp), fontSize = 13.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                }
            }
            val extraChips = listOf(
                "video" to stringResource(R.string.media_tab_videos),
                "shorts" to stringResource(R.string.tv_media_tab_shorts),
                "streaming" to stringResource(R.string.tv_media_tab_streaming),
            )
            extraChips.forEach { (id, label) ->
                val selected = extraMediaSection == id
                Surface(
                    onClick = { extraMediaSection = id },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (selected) Color(0x3D60A5FA) else Color.White.copy(alpha = 0.09f),
                        contentColor = if (selected) Color.White else Color.White.copy(alpha = 0.85f),
                        focusedContainerColor = Color.White,
                        focusedContentColor = Color(0xFF0F172A),
                    ),
                    border = ClickableSurfaceDefaults.border(
                        border = Border(BorderStroke(1.dp, if (selected) Color(0xB860A5FA) else Color.White.copy(alpha = 0.16f)), shape = RoundedCornerShape(999.dp)),
                        focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(999.dp)),
                    ),
                ) { Text(label, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp), fontSize = 13.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium) }
            }
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (extraMediaSection) {
                "video" -> de.faserf.videohub.ui.NativeVideoHubScreen(
                    controller = ecosystem.videoHubController,
                    configStore = ecosystem.configStore,
                    isTv = true,
                    embedded = true,
                    onBack = { extraMediaSection = null },
                    onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings(), pushToBackStack = true) },
                )
                "shorts" -> de.faserf.shortshub.ui.ShortsVirtualAppScreen(
                    controller = ecosystem.shortsHubController,
                    isTv = true,
                    onBack = { extraMediaSection = null },
                    onOpenInMedia = { extraMediaSection = "video" },
                )
                "streaming" -> de.faserf.streaminghub.StreamingHubScreen(
                    controller = ecosystem.pluginRuntime.streamingHubController,
                    isTv = true,
                    embedded = true,
                    onOpenPluginSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings(), pushToBackStack = true) },
                )
                else -> when (tab) {
                LauncherTab.Movies -> ModularLibraryView(
                    mode = ModularLibraryMode.MOVIES,
                    coordinator = ecosystem.cinemaCoordinator,
                    onOpenItem = openDetail,
                    onPlayRandom = playDirect,
                    topContentInset = 0.dp,
                    onBindFocusAction = onBindFocusAction,
                )
                LauncherTab.Series -> ModularLibraryView(
                    mode = ModularLibraryMode.SERIES,
                    coordinator = ecosystem.cinemaCoordinator,
                    onOpenItem = openDetail,
                    onPlayRandom = playDirect,
                    topContentInset = 0.dp,
                    onBindFocusAction = onBindFocusAction,
                )
                LauncherTab.Collections -> ModularLibraryView(
                    mode = ModularLibraryMode.COLLECTIONS,
                    coordinator = ecosystem.cinemaCoordinator,
                    onOpenItem = openDetail,
                    onPlayRandom = playDirect,
                    topContentInset = 0.dp,
                    onBindFocusAction = onBindFocusAction,
                )
                LauncherTab.Seerr -> SeerrHubScreen(
                    coordinator = ecosystem.cinemaCoordinator,
                    onOpenLocalItem = openDetail,
                    onPlayStreamHub = onOpenExternalStream,
                    topContentInset = 0.dp,
                    onBindFocusAction = onBindFocusAction,
                )
                LauncherTab.LiveTv -> Box(modifier = Modifier.fillMaxSize()) {
                    LiveTvEpgTab(
                        coordinator = ecosystem.cinemaCoordinator,
                        onTuneChannel = { srvId, chId, title ->
                            launchNativeCinemaChannel(context, ecosystem, srvId, chId, title)
                        },
                    )
                }
                else -> Unit
            }
            }
        }
    }
}
