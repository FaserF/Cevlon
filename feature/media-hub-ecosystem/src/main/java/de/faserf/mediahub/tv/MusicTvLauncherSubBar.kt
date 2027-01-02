// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.tv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import de.faserf.mediahub.R
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.MusicProviderFilter

/**
 * Single sleek 10-ft sub-chip bar rendered beneath the persistent TV Launcher top bar
 * (`GoogleTvTopTabs`) when `MusicAudioTvScreen` is fused inside the Launcher.
 */
@Composable
internal fun MusicTvLauncherSubBar(
    activeTab: MusicTvHubTab,
    activePanel: TvMusicPanel,
    activeSource: MusicProviderFilter,
    linkedAccountCount: Int?,
    currentTrack: PlaybackTrack?,
    isPlaying: Boolean,
    entryFocus: FocusRequester,
    onSelectTab: (MusicTvHubTab) -> Unit,
    onOpenSources: () -> Unit,
    onOpenOptions: () -> Unit,
    onOpenNowPlaying: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onMoveToHeader: (() -> Unit)?,
    controller: FaserfPlaybackController? = null,
    modifier: Modifier = Modifier,
) {
    val tabs = listOf(
        Triple(MusicTvHubTab.HOME, "Home", Icons.Rounded.Explore),
        Triple(MusicTvHubTab.SEARCH, "Search", Icons.Rounded.Search),
        Triple(MusicTvHubTab.LIBRARY, "Library", Icons.Rounded.LibraryMusic),
        Triple(MusicTvHubTab.RADIO_PODS, "Radio & Pods", Icons.Rounded.Radio),
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 44.dp, vertical = 6.dp)
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp && onMoveToHeader != null) {
                    onMoveToHeader()
                    true
                } else {
                    false
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            tabs.forEachIndexed { idx, (tab, label, icon) ->
                val selected = activePanel == TvMusicPanel.NONE && activeTab == tab
                SubBarPill(
                    label = label,
                    icon = icon,
                    selected = selected,
                    onClick = { onSelectTab(tab) },
                    modifier = if (idx == 0) Modifier.focusRequester(entryFocus) else Modifier,
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (currentTrack != null) {
                Box(modifier = Modifier.widthIn(max = 260.dp)) {
                    TvFloatingMiniPlayerPill(
                        track = currentTrack,
                        isPlaying = isPlaying,
                        onOpen = onOpenNowPlaying,
                        onTogglePlay = onTogglePlayPause,
                        controller = controller,
                    )
                }
            }
            SubBarPill(
                label = "${activeSource.shortLabel} ▾",
                icon = null,
                selected = activeSource != MusicProviderFilter.ALL,
                onClick = onOpenSources,
            )
            SubBarPill(
                label = if (linkedAccountCount != null && linkedAccountCount > 0) "Options · $linkedAccountCount" else "Options",
                icon = Icons.Rounded.MoreHoriz,
                selected = activePanel != TvMusicPanel.NONE,
                onClick = onOpenOptions,
            )
        }
    }
}

@Composable
private fun SubBarPill(
    label: String,
    icon: ImageVector?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.08f),
            contentColor = if (selected) Color.White else Color.White.copy(alpha = 0.85f),
            focusedContainerColor = FaserfTvTokens.FocusFill,
            focusedContentColor = FaserfTvTokens.FocusInverseText,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, if (selected) M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.14f)), shape = RoundedCornerShape(999.dp)),
            focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, Color.White), shape = RoundedCornerShape(999.dp)),
        ),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(label, fontSize = 13.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun MusicTvSourcePickerDialog(
    activeSource: MusicProviderFilter,
    onSelect: (MusicProviderFilter) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(400.dp)
                .background(Color(0xF00F172A), RoundedCornerShape(22.dp))
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.media_music_source), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            MusicProviderFilter.entries.forEach { src ->
                val selected = src == activeSource
                Surface(
                    onClick = { onSelect(src); onDismiss() },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (selected) M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f),
                        contentColor = Color.White,
                        focusedContainerColor = FaserfTvTokens.FocusFill,
                        focusedContentColor = FaserfTvTokens.FocusInverseText,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).background(if (selected) M3ExpressiveTokens.AccentPrimary else Color.White.copy(alpha = 0.3f), CircleShape))
                        Spacer(Modifier.width(12.dp))
                        Text(src.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
internal fun MusicTvOptionsSheet(
    linkedAccountCount: Int?,
    isImmersive: Boolean,
    hasConfigStore: Boolean,
    onOpenAccounts: () -> Unit,
    onOpenStudio: () -> Unit,
    onOpenCast: () -> Unit,
    onOpenTools: () -> Unit,
    onToggleLook: () -> Unit,
    onOpenWebFallback: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(460.dp)
                .background(Color(0xEB0F172A), RoundedCornerShape(24.dp))
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(stringResource(R.string.media_music_options), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            if (hasConfigStore) {
                val acctLabel = if (linkedAccountCount != null && linkedAccountCount > 0) "Connected Accounts ($linkedAccountCount linked)" else "Connected Accounts"
                OptionRow(Icons.Rounded.AccountCircle, acctLabel, "Spotify, YouTube & Phone-to-TV sync") { onDismiss(); onOpenAccounts() }
            }
            OptionRow(Icons.Rounded.GraphicEq, "Audio Lab & DSP", "EQ, Crossfade, Loudness & Sleep Timer") { onDismiss(); onOpenStudio() }
            OptionRow(Icons.Rounded.Group, "Listen Together", "Shared synced playback rooms & extensions") { onDismiss(); onOpenStudio() }
            OptionRow(Icons.Rounded.Cast, "Cast Queue", "Send active queue to TV or speaker") { onDismiss(); onOpenCast() }
            OptionRow(Icons.Rounded.Tune, "Library Tools", "Import/export CSV, M3U & JSON playlists") { onDismiss(); onOpenTools() }
            OptionRow(Icons.Rounded.DarkMode, if (isImmersive) "Theme: Immersive Stage" else "Theme: OLED Black", "Switch background contrast mode") { onToggleLook(); onDismiss() }
            OptionRow(Icons.Rounded.OpenInBrowser, "Emergency Web Player", "Open Spotify / YTM web fallback") { onDismiss(); onOpenWebFallback() }
        }
    }
}

@Composable
private fun OptionRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.White.copy(alpha = 0.06f),
            contentColor = Color.White,
            focusedContainerColor = FaserfTvTokens.FocusFill,
            focusedContentColor = FaserfTvTokens.FocusInverseText,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Column {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, fontSize = 11.5.sp, color = LocalContentColor.current.copy(alpha = 0.72f))
            }
        }
    }
}
