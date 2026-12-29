// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import de.faserf.mediahub.controller.NativePlayerUiState
import de.faserf.mediahub.controller.RecapStoryAggregator
import de.faserf.mediahub.controller.RecapStoryCard
import de.faserf.mediahub.controller.RecapStoryKind
import androidx.compose.ui.res.stringResource
import de.faserf.mediahub.R

private fun storyGradient(kind: RecapStoryKind, accent: Color): List<Color> = when (kind) {
    RecapStoryKind.SUMMARY -> listOf(accent.copy(alpha = 0.85f), Color(0xFF1A1025))
    RecapStoryKind.FAVORITES -> listOf(Color(0xFFB33771), Color(0xFF1F1120))
    RecapStoryKind.LIBRARY -> listOf(Color(0xFF1B7F79), Color(0xFF0E1B24))
    RecapStoryKind.QUEUE -> listOf(Color(0xFF3B4CCA), Color(0xFF14182E))
    RecapStoryKind.AUDIO_LAB -> listOf(Color(0xFF5D4037), Color(0xFF181414))
}

@Composable
fun RecapStoriesCarousel(
    ui: NativePlayerUiState,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
        val localNote = ui.localStatsSummary.takeIf { it.totalPlays7d > 0 }?.let { s ->
            "7d: ${s.totalPlays7d} plays · ${s.totalMinutes7d} min" + if (s.topArtist.isNotBlank()) " · Top: ${s.topArtist}" else ""
        }
        val stories = remember(
        ui.replaySummary,
        ui.localStatsSummary,
        ui.track?.id,
        ui.likedTrackIds.size,
        ui.libraryTracks.size,
        ui.localTracks.size,
        ui.queue.size,
        ui.queueHistoryCount,
        ui.eqPreset.name,
        ui.codecBadge,
    ) {
        val base = RecapStoryAggregator.buildStories(ui)
        if (localNote != null && ui.replaySummary.isBlank() && base.isNotEmpty()) {
            listOf(base.first().copy(subtitle = localNote)) + base.drop(1)
        } else base
    }

    var activeIndex by remember { mutableIntStateOf(0) }
    var showStoryDialog by remember { mutableStateOf(false) }
    val primary = MaterialTheme.colorScheme.primary

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Recap Stories",
                color = primary,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
            )
            OutlinedButton(onClick = onRefresh) { Text(stringResource(R.string.media_refresh), fontSize = 11.sp) }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(stories, key = { _, item -> item.id }) { idx, card ->
                RecapStoryTile(
                    card = card,
                    accent = primary,
                    onClick = {
                        activeIndex = idx
                        showStoryDialog = true
                    },
                )
            }
        }
    }

    if (showStoryDialog && stories.isNotEmpty()) {
        val safeIdx = activeIndex.coerceIn(0, stories.lastIndex)
        val current = stories[safeIdx]
        Dialog(onDismissRequest = { showStoryDialog = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Brush.verticalGradient(storyGradient(current.kind, primary)))
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    stories.indices.forEach { dotIdx ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(3.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(
                                    if (dotIdx <= safeIdx) Color.White else Color.White.copy(alpha = 0.25f),
                                ),
                        )
                    }
                }
                Text(current.eyebrow, color = Color.White.copy(alpha = 0.78f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(current.headline, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                Text(current.metricValue, color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Black)
                Text(current.metricLabel, color = Color.White.copy(alpha = 0.78f), fontSize = 12.sp)
                Text(current.body, color = Color.White.copy(alpha = 0.92f), fontSize = 14.sp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    OutlinedButton(
                        enabled = safeIdx > 0,
                        onClick = { activeIndex = (safeIdx - 1).coerceAtLeast(0) },
                    ) { Text(stringResource(R.string.mediahub_prev)) }
                    Button(
                        onClick = {
                            if (safeIdx < stories.lastIndex) activeIndex = safeIdx + 1 else showStoryDialog = false
                        },
                    ) { Text(if (safeIdx < stories.lastIndex) "Next" else "Done") }
                }
            }
        }
    }
}

@Composable
private fun RecapStoryTile(
    card: RecapStoryCard,
    accent: Color,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(156.dp)
            .height(148.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Brush.verticalGradient(storyGradient(card.kind, accent)))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(card.eyebrow, color = Color.White.copy(alpha = 0.8f), fontSize = 10.sp, fontWeight = FontWeight.Bold)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(card.metricValue, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black, maxLines = 1)
            Text(card.headline, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
