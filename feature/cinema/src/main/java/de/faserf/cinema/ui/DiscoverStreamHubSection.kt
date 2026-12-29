// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.recommendation.EveningPresetSelector
import de.faserf.recommendation.RecommendationCandidate

/**
 * Compact 7-preset quick-picker and recommendation cards backed by StreamHub EveningFeed (Spec v2.1).
 */
@Composable
internal fun DiscoverStreamHubSection(
    candidates: List<RecommendationCandidate>,
    selectedPresetId: String,
    onSelectPreset: (String) -> Unit,
    onOpenCandidate: (RecommendationCandidate) -> Unit,
) {
    val filtered = EveningPresetSelector.select(candidates, selectedPresetId, limit = 24)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "StreamHub For You",
            color = CinemaColors.TextPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(EveningPresetSelector.PRESETS, key = { it.id }) { preset ->
                FilterChip(
                    selected = selectedPresetId == preset.id,
                    onClick = { onSelectPreset(preset.id) },
                    label = { Text(preset.label, maxLines = 1) },
                )
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(filtered, key = { "sh_${it.id}" }) { cand ->
                Surface(
                    onClick = { onOpenCandidate(cand) },
                    shape = RoundedCornerShape(12.dp),
                    color = CinemaColors.SurfaceGlass,
                    modifier = Modifier.width(188.dp),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = cand.title,
                            color = CinemaColors.TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val meta = buildList {
                            cand.matchPercent?.let { add("$it%") }
                            cand.rating?.let { add("★ ${"%.1f".format(it)}") }
                            cand.year?.let { add(it.toString()) }
                        }.joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Text(meta, color = CinemaColors.Accent, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        }
                        if (cand.streamingProviders.isNotEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                cand.streamingProviders.take(2).forEach { prov ->
                                    Text(
                                        text = prov,
                                        color = Color(0xFF93C5FD),
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        } else if (cand.reason.isNotBlank()) {
                            Text(
                                text = cand.reason,
                                color = CinemaColors.TextMuted,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
