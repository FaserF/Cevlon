// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WatchLater
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface as TvSurface
import de.faserf.designsystem.components.FaserfGlassSearchBar
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.videohub.R
import de.faserf.videohub.VideoHubDesign
import de.faserf.videohub.VideoHubSection

@Composable
internal fun VideoHubHeaderBar(
    title: String,
    configVersion: String,
    incognito: Boolean,
    liquidGlass: Boolean,
    isSignedIn: Boolean,
    onBack: (() -> Unit)?,
    onToggleIncognito: () -> Unit,
    onToggleGlass: () -> Unit,
    onOpenAuth: () -> Unit,
    onRefresh: () -> Unit,
    onSettings: () -> Unit,
    compact: Boolean = false,
) {
    val cleanVersion = configVersion.trim().takeIf { it.isNotEmpty() && !it.startsWith("Tier ", ignoreCase = true) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = if (compact) 2.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.video_back), tint = Color.White)
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = Color.White,
                fontSize = if (compact) 18.sp else 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!compact && cleanVersion != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(VideoHubDesign.PillRadius))
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(VideoHubDesign.PillRadius))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.video_runtime_config_format, cleanVersion),
                        color = Color.White.copy(alpha = 0.68f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        IconButton(onClick = onToggleIncognito) {
            Icon(Icons.Default.VisibilityOff, contentDescription = stringResource(R.string.video_incognito), tint = if (incognito) VideoHubDesign.AccentAmber else Color.White.copy(alpha = 0.72f))
        }
        IconButton(onClick = onToggleGlass) {
            Icon(Icons.Default.AutoAwesome, contentDescription = stringResource(R.string.video_glass_mode), tint = if (liquidGlass) VideoHubDesign.AccentBlue else Color.White.copy(alpha = 0.62f))
        }
        IconButton(onClick = onRefresh) {
            Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.video_refresh), tint = Color.White)
        }
        IconButton(onClick = onOpenAuth) {
            Icon(Icons.Default.AccountCircle, contentDescription = stringResource(R.string.video_account), tint = if (isSignedIn) VideoHubDesign.AccentGreen else Color.White)
        }
        IconButton(onClick = onSettings) {
            Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.video_settings), tint = Color.White)
        }
    }
}

@Composable
internal fun VideoHubSearchBar(query: String, isSearching: Boolean, onQueryChange: (String) -> Unit, onSubmit: () -> Unit) {
    FaserfGlassSearchBar(
        query = query,
        onQueryChange = onQueryChange,
        onSubmit = onSubmit,
        placeholder = stringResource(R.string.video_search_hint),
        isLoading = isSearching,
        accentColor = VideoHubDesign.AccentBrand,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

@Composable
internal fun VideoHubTvRail(
    activeSection: VideoHubSection,
    incognito: Boolean,
    isSignedIn: Boolean,
    onSelect: (VideoHubSection) -> Unit,
    onToggleIncognito: () -> Unit,
    onOpenAuth: () -> Unit,
    onOpenEmergencyPwa: () -> Unit = {},
    onRefresh: () -> Unit,
    onSettings: () -> Unit,
    onBack: () -> Unit,
) {
    GlassSurface(tier = FaserfGlassTier.TV_TONAL_GLASS, shape = RoundedCornerShape(0.dp), modifier = Modifier.width(204.dp).fillMaxHeight()) {
        val activePrimary = activeSection.toPrimarySection()
        val activeFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { activeFocus.requestFocus() } }
        Column(modifier = Modifier.fillMaxSize().padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TvRailItem(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.video_back), false, onBack)
            Spacer(Modifier.height(6.dp))
            VideoHubSection.PRIMARY_SECTIONS.forEach { sec ->
                TvRailItem(
                    icon = sectionIcon(sec),
                    label = stringResource(sectionLabelRes(sec)),
                    selected = sec == activePrimary,
                    modifier = if (sec == activePrimary) Modifier.focusRequester(activeFocus) else Modifier,
                ) { onSelect(sec) }
            }
            Spacer(Modifier.height(10.dp))
            TvRailItem(Icons.Default.VisibilityOff, stringResource(if (incognito) R.string.video_incognito_on else R.string.video_incognito), incognito, onToggleIncognito)
            TvRailItem(Icons.Default.AccountCircle, stringResource(if (isSignedIn) R.string.video_signed_in else R.string.video_sign_in), isSignedIn, onOpenAuth)
            TvRailItem(Icons.Default.Public, stringResource(R.string.video_emergency_pwa_label), false, onOpenEmergencyPwa)
            TvRailItem(Icons.Default.Refresh, stringResource(R.string.video_refresh), false, onRefresh)
            TvRailItem(Icons.Default.Settings, stringResource(R.string.video_settings), false, onSettings)
        }
    }
}

@Composable
private fun TvRailItem(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) =
    TvRailItem(icon = icon, label = label, selected = selected, modifier = Modifier, onClick = onClick)

@Composable
private fun TvRailItem(icon: ImageVector, label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    TvSurface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) VideoHubDesign.AccentRed.copy(alpha = 0.25f) else Color.Transparent,
            focusedContainerColor = FaserfTvTokens.FocusFill,
            contentColor = Color.White,
            focusedContentColor = FaserfTvTokens.FocusInverseText,
        ),
        modifier = modifier.fillMaxWidth(),
    ) {
        val fg = androidx.tv.material3.LocalContentColor.current
        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
            Text(text = label, color = fg, fontSize = 13.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
        }
    }
}

internal fun sectionIcon(section: VideoHubSection): ImageVector = when (section) {
    VideoHubSection.RECOMMENDED -> Icons.Default.Home
    VideoHubSection.SUBSCRIPTIONS -> Icons.Default.Subscriptions
    VideoHubSection.HISTORY -> Icons.Default.History
    VideoHubSection.WATCH_LATER -> Icons.Default.WatchLater
    VideoHubSection.PLAYLISTS -> Icons.Default.PlaylistPlay
    VideoHubSection.BOOKMARKS -> Icons.Default.Bookmark
    VideoHubSection.LIVE -> Icons.Default.LiveTv
    VideoHubSection.SEARCH -> Icons.Default.Search
    VideoHubSection.LIBRARY -> Icons.Default.VideoLibrary
}

internal fun sectionLabelRes(section: VideoHubSection): Int = when (section) {
    VideoHubSection.RECOMMENDED -> R.string.video_section_recommended
    VideoHubSection.SUBSCRIPTIONS -> R.string.video_section_subscriptions
    VideoHubSection.HISTORY -> R.string.video_section_history
    VideoHubSection.WATCH_LATER -> R.string.video_section_watch_later
    VideoHubSection.PLAYLISTS -> R.string.video_section_playlists
    VideoHubSection.BOOKMARKS -> R.string.video_section_bookmarks
    VideoHubSection.LIVE -> R.string.video_section_live
    VideoHubSection.SEARCH -> R.string.video_section_search
    VideoHubSection.LIBRARY -> R.string.video_section_library
}
