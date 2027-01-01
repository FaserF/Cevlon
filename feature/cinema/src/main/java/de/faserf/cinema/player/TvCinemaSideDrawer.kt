// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import de.faserf.cinema.R
import de.faserf.designsystem.tv.rememberTvGraphicsCapabilityTier
import de.faserf.designsystem.tv.tvAdaptiveGlass

internal enum class TvDrawerSection(val label: String) {
    AUDIO("Audio"),
    SUBTITLES("Subs"),
    QUALITY("Video"),
    SHADERS("Shaders"),
    SYNC("Sync"),
    CHAPTERS("Chapters"),
    INFO("Info"),
}

/**
 * Dedicated 10-foot right-hand slide-over TV side drawer replacing the mobile bottom-sheet
 * on Android TV for Audio, Subtitles, Quality, Chapters, Speed, and Stats-for-Nerds.
 */
@Composable
internal fun TvCinemaSideDrawer(
    visible: Boolean,
    state: CinemaPlayerUiState,
    callbacks: CinemaPlayerCallbacks,
    onDismiss: () -> Unit,
) {
    var section by remember { mutableStateOf(TvDrawerSection.AUDIO) }
    val firstTabFocus = remember { FocusRequester() }
    val tvTier = rememberTvGraphicsCapabilityTier()

    LaunchedEffect(visible) {
        if (visible) runCatching { firstTabFocus.requestFocus() }
    }

    AnimatedVisibility(visible = visible, enter = fadeIn(tween(180)), exit = fadeOut(tween(160))) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(onClick = onDismiss), // tv-touch-backdrop
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = slideInHorizontally(tween(220)) { it / 2 } + fadeIn(tween(180)),
                exit = slideOutHorizontally(tween(180)) { it / 2 } + fadeOut(tween(140)),
                modifier = Modifier.align(Alignment.CenterEnd),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(420.dp)
                        .tvAdaptiveGlass(
                            tier = tvTier,
                            shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp),
                            baseFill = Color(0xE80B1120),
                        )
                        .border(
                            BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                            RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp),
                        )
                        .clickable( // tv-touch-backdrop
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                        .padding(horizontal = 24.dp, vertical = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Player Options",
                                color = Color.White,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "${state.activeEngineLabel} · ${state.speed}x",
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 14.sp,
                            )
                        }
                        TvDrawerPill(
                            label = "Close",
                            selected = false,
                            onClick = onDismiss,
                            icon = { Icon(Icons.Rounded.Close, "Close", tint = Color.White) },
                        )
                    }

                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(TvDrawerSection.entries) { idx, tab ->
                            TvDrawerPill(
                                label = tab.label,
                                selected = section == tab,
                                onClick = { section = tab },
                                modifier = if (idx == 0) Modifier.focusRequester(firstTabFocus) else Modifier,
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        when (section) {
                            TvDrawerSection.AUDIO -> {
                                if (state.audioTracks.isEmpty()) {
                                    Text(stringResource(R.string.cinema_no_alternate_audio), color = Color.White.copy(alpha = 0.7f), fontSize = 15.sp)
                                }
                                state.audioTracks.forEach { track ->
                                    TvDrawerOptionRow(
                                        title = track.title ?: track.language ?: "Audio ${track.id}",
                                        detail = listOfNotNull(track.language, track.codec).filter { !it.isNullOrBlank() }.joinToString(" · "),
                                        selected = track.selected,
                                        onClick = { callbacks.onSelectAudio(track.id) },
                                    )
                                }
                                TvDrawerOptionRow("Audio Delay -50ms", "${state.audioOffsetMs} ms", false) { callbacks.onAdjustAudioOffset(-50) }
                                TvDrawerOptionRow("Audio Delay +50ms", "${state.audioOffsetMs} ms", false) { callbacks.onAdjustAudioOffset(50) }
                            }
                            TvDrawerSection.SUBTITLES -> {
                                TvDrawerOptionRow(
                                    title = stringResource(R.string.cinema_sub_off),
                                    detail = "Disable subtitles",
                                    selected = state.subtitleTracks.none { it.selected },
                                    onClick = { callbacks.onSelectSubtitle(null) },
                                )
                                state.subtitleTracks.forEach { track ->
                                    val ext = if (track.isExternal) "External" else "Embedded"
                                    TvDrawerOptionRow(
                                        title = track.title ?: track.language ?: "Subtitle ${track.id}",
                                        detail = listOfNotNull(track.language, track.codec, ext).filter { !it.isNullOrBlank() }.joinToString(" · "),
                                        selected = track.selected,
                                        onClick = { callbacks.onSelectSubtitle(track.id) },
                                    )
                                }
                                TvDrawerOptionRow("Sub Delay -100ms", "${state.subtitleOffsetMs} ms", false) { callbacks.onAdjustSubtitleOffset(-100) }
                                TvDrawerOptionRow("Sub Delay +100ms", "${state.subtitleOffsetMs} ms", false) { callbacks.onAdjustSubtitleOffset(100) }
                                TvDrawerOptionRow("Secondary Sub Off", "Dual subtitles", state.secondarySubtitleId == null) { callbacks.onSelectSecondarySubtitle(null) }
                                state.subtitleTracks.take(6).forEach { track ->
                                    TvDrawerOptionRow(
                                        title = "2nd: ${track.title ?: track.language ?: "Sub ${track.id}"}",
                                        detail = "Secondary track",
                                        selected = state.secondarySubtitleId == track.id,
                                        onClick = { callbacks.onSelectSecondarySubtitle(track.id) },
                                    )
                                }
                                TvDrawerOptionRow(
                                    title = if (state.isSearchingSubtitles) "Searching…" else "Search Online Subtitles",
                                    detail = "OpenSubtitles / Server plugin",
                                    selected = false,
                                    onClick = { callbacks.onSearchRemoteSubtitles("en") },
                                )
                                state.remoteSubtitles.take(5).forEach { remote ->
                                    TvDrawerOptionRow(
                                        title = "DL: ${remote.name}",
                                        detail = listOfNotNull(remote.language, remote.format).joinToString(" · "),
                                        selected = false,
                                        onClick = { callbacks.onDownloadRemoteSubtitle(remote.id) },
                                    )
                                }
                            }
                            TvDrawerSection.QUALITY -> {
                                listOf("direct" to "Direct Play", "1080p_20" to "1080p · 20 Mbps", "1080p_10" to "1080p · 10 Mbps", "720p_4" to "720p · 4 Mbps").forEach { (id, lbl) ->
                                    TvDrawerOptionRow(lbl, "Stream quality", state.activeQualityId == id) { callbacks.onSelectQuality(id) }
                                }
                                TvDrawerOptionRow("Sleep at End of Media", if (state.sleepAtEndOfMedia) "Active" else "Off", state.sleepAtEndOfMedia) { callbacks.onSleepAtEndOfMedia() }
                                CinemaPlayerStateLogic.SPEED_PRESETS.forEach { spd ->
                                    TvDrawerOptionRow(
                                        title = "Speed ${spd}x",
                                        detail = if (spd == 1.0) "Normal playback" else "Adjusted tempo",
                                        selected = state.speed == spd,
                                        onClick = { callbacks.onSelectSpeed(spd) },
                                    )
                                }
                                CinemaZoomPreset.entries.forEach { zoom ->
                                    TvDrawerOptionRow(
                                        title = "Aspect: ${zoom.label}",
                                        detail = "Zoom ${state.zoomPercent}%",
                                        selected = state.zoomPreset == zoom,
                                        onClick = { callbacks.onSelectZoom(state.zoomPercent, zoom) },
                                    )
                                }
                                TvDrawerOptionRow(
                                    title = "Ambient Glow",
                                    detail = if (state.ambientGlowEnabled) "Enabled" else "Disabled",
                                    selected = state.ambientGlowEnabled,
                                    onClick = callbacks.onToggleAmbientGlow,
                                )
                                TvDrawerOptionRow(
                                    title = "Sleep Timer Off",
                                    detail = state.sleepTimerRemainingMin?.let { "Active: ${it}m" } ?: "Inactive",
                                    selected = state.sleepTimerRemainingMin == null,
                                    onClick = { callbacks.onSetSleepTimer(null) },
                                )
                                CinemaPlayerStateLogic.SLEEP_TIMER_PRESETS_MIN.forEach { min ->
                                    TvDrawerOptionRow(
                                        title = "Sleep in ${min}m",
                                        detail = "Auto-pause playback",
                                        selected = state.sleepTimerRemainingMin == min,
                                        onClick = { callbacks.onSetSleepTimer(min) },
                                    )
                                }
                            }
                            TvDrawerSection.SHADERS -> {
                                de.faserf.cinemaproto.settings.ShaderPreset.entries.forEach { preset ->
                                    TvDrawerOptionRow(preset.label, "GLSL upscaler/enhancer", state.activeShader == preset) { callbacks.onSelectShader(preset) }
                                }
                                TvDrawerOptionRow("Import Custom Shader", "Load .glsl file", false) { callbacks.onImportCustomShader() }
                                TvDrawerOptionRow("Import Subtitle Font", "Load .ttf/.otf file", false) { callbacks.onImportCustomFont() }
                            }
                            TvDrawerSection.SYNC -> {
                                SyncOffsetScope.entries.forEach { scopeOpt ->
                                    TvDrawerOptionRow("Scope: ${scopeOpt.name}", "Offset memory scope", state.syncScope == scopeOpt) { callbacks.onSetSyncScope(scopeOpt) }
                                }
                                TvDrawerOptionRow("Audio -50ms", "${state.audioOffsetMs} ms", false) { callbacks.onAdjustAudioOffset(-50) }
                                TvDrawerOptionRow("Audio +50ms", "${state.audioOffsetMs} ms", false) { callbacks.onAdjustAudioOffset(50) }
                                TvDrawerOptionRow("Audio Reset", "0 ms", state.audioOffsetMs == 0) { callbacks.onSetAudioOffsetMs(0) }
                                TvDrawerOptionRow("Sub -100ms", "${state.subtitleOffsetMs} ms", false) { callbacks.onAdjustSubtitleOffset(-100) }
                                TvDrawerOptionRow("Sub +100ms", "${state.subtitleOffsetMs} ms", false) { callbacks.onAdjustSubtitleOffset(100) }
                                TvDrawerOptionRow("Sub Reset", "0 ms", state.subtitleOffsetMs == 0) { callbacks.onSetSubtitleOffsetMs(0) }
                            }
                            TvDrawerSection.CHAPTERS -> {
                                if (state.chapters.isEmpty()) {
                                    Text(stringResource(R.string.cinema_no_chapters), color = Color.White.copy(alpha = 0.7f), fontSize = 15.sp)
                                }
                                state.chapters.forEachIndexed { idx, ch ->
                                    val active = state.positionMs >= ch.startPositionMs &&
                                        (idx == state.chapters.lastIndex || state.positionMs < state.chapters[idx + 1].startPositionMs)
                                    TvDrawerOptionRow(
                                        title = ch.name.ifBlank { "Chapter ${idx + 1}" },
                                        detail = CinemaPlayerStateLogic.formatTimeMs(ch.startPositionMs),
                                        selected = active,
                                        onClick = { callbacks.onJumpToChapter(ch.startPositionMs); onDismiss() },
                                    )
                                }
                            }
                            TvDrawerSection.INFO -> {
                                TvDrawerOptionRow(
                                    title = "Stats for Nerds",
                                    detail = if (state.statsVisible) "Visible on screen" else "Hidden",
                                    selected = state.statsVisible,
                                    onClick = { callbacks.onToggleStats(!state.statsVisible) },
                                )
                                TvDrawerOptionRow(
                                    title = "Deinterlace",
                                    detail = if (state.deinterlaceEnabled) "Enabled" else "Off",
                                    selected = state.deinterlaceEnabled,
                                    onClick = { callbacks.onToggleDeinterlace(!state.deinterlaceEnabled) },
                                )
                                TvDrawerOptionRow(
                                    title = stringResource(R.string.cinema_open_externally),
                                    detail = state.fileInfoSummary.ifBlank { "External video player" },
                                    selected = false,
                                    onClick = { onDismiss(); callbacks.onPlayExternally() },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvDrawerPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: (@Composable () -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.06f else 1.0f, tween(140), label = "tvDrawerPillScale")
    val shape = RoundedCornerShape(999.dp)
    val bg = when {
        focused -> Color.White
        selected -> MaterialTheme.colorScheme.primary
        else -> Color.White.copy(alpha = 0.12f)
    }
    val fg = if (focused || selected) Color(0xFF070C18) else Color.White
    Box(
        modifier = modifier
            .heightIn(min = 40.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(bg)
            .border(BorderStroke(if (focused) 2.dp else 1.dp, if (focused) Color.White else Color.White.copy(alpha = 0.18f)), shape)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) icon()
        else Text(label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun TvDrawerOptionRow(
    title: String,
    detail: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.03f else 1.0f, tween(130), label = "tvDrawerRowScale")
    val shape = RoundedCornerShape(14.dp)
    val bg = when {
        focused -> Color.White.copy(alpha = 0.94f)
        selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
        else -> Color.White.copy(alpha = 0.08f)
    }
    val fg = if (focused) Color(0xFF070C18) else Color.White
    val subFg = if (focused) Color(0xFF1E293B) else Color.White.copy(alpha = 0.72f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(bg)
            .border(
                BorderStroke(
                    if (focused) 2.dp else if (selected) 1.5.dp else 1.dp,
                    when {
                        focused -> Color.White
                        selected -> MaterialTheme.colorScheme.primary
                        else -> Color.White.copy(alpha = 0.12f)
                    },
                ),
                shape,
            )
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) {
                Text(detail, color = subFg, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (selected) {
            Text("ON", color = if (focused) Color(0xFF070C18) else MaterialTheme.colorScheme.primary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}
