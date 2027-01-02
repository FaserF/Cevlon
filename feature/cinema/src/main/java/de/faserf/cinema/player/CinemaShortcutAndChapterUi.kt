// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinema.R
import de.faserf.cinemaproto.api.MediaChapter

private val PRESET_KEY_CYCLE: Map<CinemaShortcutAction, List<Int>> = mapOf(
    CinemaShortcutAction.PLAY_PAUSE to listOf(CinemaShortcutMap.KEYCODE_MEDIA_PLAY_PAUSE, CinemaShortcutMap.KEYCODE_SPACE),
    CinemaShortcutAction.TOGGLE_SUBTITLES to listOf(CinemaShortcutMap.KEYCODE_CAPTIONS, CinemaShortcutMap.KEYCODE_S),
    CinemaShortcutAction.TOGGLE_STATS to listOf(CinemaShortcutMap.KEYCODE_INFO, CinemaShortcutMap.KEYCODE_I),
    CinemaShortcutAction.TOGGLE_OSD to listOf(CinemaShortcutMap.KEYCODE_MENU, CinemaShortcutMap.KEYCODE_INFO),
)

/** Compact settings section allowing remapping of Cinema D-Pad/keyboard shortcuts with conflict resolution. */
@Composable
internal fun CinemaShortcutSettingsSection(
    shortcutMap: CinemaShortcutMap,
    onRebind: (CinemaShortcutAction, Int) -> Unit,
    onResetDefaults: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.cinema_shortcuts_title), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            OutlinedButton(onClick = onResetDefaults) { Text(stringResource(R.string.cinema_reset_defaults), fontSize = 11.sp) }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(CinemaShortcutAction.entries, key = { _, action -> action.name }) { _, action ->
                val curKey = shortcutMap.keyCodeFor(action)
                val cycle = PRESET_KEY_CYCLE[action]
                FilterChip(
                    selected = curKey == null || curKey != CinemaShortcutMap.DEFAULT_BINDINGS[action],
                    enabled = cycle != null && cycle.size > 1,
                    onClick = {
                        if (cycle != null && cycle.isNotEmpty()) {
                            val next = if (curKey == null) cycle.first() else cycle[(cycle.indexOf(curKey) + 1) % cycle.size]
                            onRebind(action, next)
                        }
                    },
                    label = { Text("${action.label}: ${curKey?.let(CinemaShortcutMap::formatKeyLabel) ?: "Unbound"}", fontSize = 11.sp) },
                )
            }
        }
    }
}

/** Convenience wrapper backed by [CinemaShortcutPrefs] for [CinemaPlayerSettingsDrawer]. */
@Composable
internal fun CinemaPersistedShortcutSection() {
    val ctx = LocalContext.current
    var map by remember { mutableStateOf(CinemaShortcutPrefs.load(ctx)) }
    var conflictNote by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        CinemaShortcutSettingsSection(
            shortcutMap = map,
            onRebind = { action, code ->
                val (next, conflict) = map.rebind(action, code)
                map = next
                CinemaShortcutPrefs.save(ctx, next)
                conflictNote = conflict?.let { "Cleared conflicting binding for ${it.label}" }
            },
            onResetDefaults = {
                map = map.resetDefaults()
                CinemaShortcutPrefs.save(ctx, map)
                conflictNote = "Shortcuts reset to defaults"
            },
        )
        conflictNote?.let { Text(it, color = MaterialTheme.colorScheme.primary, fontSize = 11.sp) }
    }
}

/** Horizontal chapter card strip displaying [TrickplayTilePreview] thumbnails when available. */
@Composable
internal fun CinemaChapterThumbnailStrip(
    chapters: List<MediaChapter>,
    crops: List<TrickplayTileCrop?>,
    authHeaders: Map<String, String>,
    activePositionMs: Long,
    onJumpToChapter: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (chapters.isEmpty()) return
    LazyRow(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(chapters, key = { idx, ch -> "chap_${idx}_${ch.startPositionMs}" }) { idx, ch ->
            val isActive = activePositionMs >= ch.startPositionMs &&
                (idx == chapters.lastIndex || activePositionMs < chapters[idx + 1].startPositionMs)
            val crop = crops.getOrNull(idx)
            Column(
                modifier = Modifier
                    .width(128.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else Color.Black.copy(alpha = 0.55f))
                    .clickable { onJumpToChapter(ch.startPositionMs) }
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (crop != null) {
                    TrickplayTilePreview(crop = crop, authHeaders = authHeaders, modifier = Modifier.size(116.dp, 65.dp))
                }
                Text(ch.name.ifBlank { "Chapter ${idx + 1}" }, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(CinemaPlayerStateLogic.formatTimeMs(ch.startPositionMs), color = Color.White.copy(alpha = 0.72f), fontSize = 10.sp)
            }
        }
    }
}

/** Dispatches a user-remapped keyboard/remote shortcut key; returns `true` if handled. */
internal fun handleRemappedCinemaKey(
    keyCode: Int,
    shortcutMap: CinemaShortcutMap,
    seekForwardSec: Int,
    seekBackwardSec: Int,
    isLive: Boolean,
    onTogglePlayPause: () -> Unit,
    onSeekByMs: (Long) -> Unit,
    onToggleOsd: () -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    onToggleStats: () -> Unit,
    onToggleSubtitles: () -> Unit = {},
    isRepeat: Boolean = false,
): Boolean {
    val action = shortcutMap.actionForKeyCode(keyCode) ?: return false
    if (isRepeat && action != CinemaShortcutAction.SEEK_FORWARD && action != CinemaShortcutAction.SEEK_BACKWARD) return true
    when (action) {
        CinemaShortcutAction.PLAY_PAUSE -> onTogglePlayPause()
        CinemaShortcutAction.SEEK_FORWARD -> if (!isLive) onSeekByMs(seekForwardSec * 1_000L)
        CinemaShortcutAction.SEEK_BACKWARD -> if (!isLive) onSeekByMs(-seekBackwardSec * 1_000L)
        CinemaShortcutAction.TOGGLE_OSD -> onToggleOsd()
        CinemaShortcutAction.NEXT_TRACK -> onNext()
        CinemaShortcutAction.PREV_TRACK -> onPrev()
        CinemaShortcutAction.TOGGLE_STATS -> onToggleStats()
        CinemaShortcutAction.TOGGLE_SUBTITLES -> onToggleSubtitles()
    }
    return true
}

/** Translucent 30-second "Still watching?" prompt displayed above the player when sleep timer nears expiry. */
@Composable
internal fun CinemaSleepWarningBanner(
    remainingSec: Long,
    onExtend15m: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = Color.Black.copy(alpha = 0.82f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Still watching? Pausing in ${remainingSec}s", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            OutlinedButton(onClick = onExtend15m) { Text("+15m", fontSize = 12.sp) }
            TextButton(onClick = onCancel) { Text(stringResource(R.string.cinema_cancel), color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp) }
        }
    }
}
