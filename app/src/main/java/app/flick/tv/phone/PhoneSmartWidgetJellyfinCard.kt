// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.JellyfinRecItem
import de.faserf.common.JellyfinRecommendationEngine
import de.faserf.common.widgets.ResolvedWidgetVisualConfig
import de.faserf.widgetui.FaserfUnifiedWidgetHeader
import de.faserf.widgetui.FaserfWidgetStatusBody
import de.faserf.widgetui.WidgetLayoutInfo

/**
 * Bounded Jellyfin Picks card that keeps posters strictly inside card height,
 * falls back from Backdrop to Primary image on error, and keeps the fallback icon
 * in the upper area so it never overlaps title text.
 */
@Composable
internal fun JellyfinPicksWidgetContent(
    tile: PhoneGridItem.SmartWidgetTile,
    visual: ResolvedWidgetVisualConfig,
    layout: WidgetLayoutInfo,
    german: Boolean,
    isResizing: Boolean,
    onOpenItem: (JellyfinRecItem) -> Unit,
    onOpenHub: () -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val eco = EcosystemConfigStore.get(context).current
    var picks by remember { mutableStateOf(JellyfinRecommendationEngine.peekCached().take(4)) }

    LaunchedEffect(context) {
        if (picks.isEmpty() && eco.jellyfinUrl.isNotBlank() && eco.jellyfinApiKey.isNotBlank()) {
            picks = try {
                JellyfinRecommendationEngine.fetchRecommendations(eco, forceRefresh = false, limit = 6).take(4)
            } catch (ex: kotlinx.coroutines.CancellationException) {
                throw ex
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (visual.showHeader) {
            FaserfUnifiedWidgetHeader(
                title = tile.titleOverride.ifBlank { if (german) "Jellyfin-Tipps" else "Jellyfin Picks" },
                icon = Icons.Rounded.Movie,
                accent = cs.secondary,
                layout = layout,
                showChevron = true,
            )
        }
        if (picks.isEmpty()) {
            FaserfWidgetStatusBody(
                title = if (german) "Keine Vorschläge" else "No picks cached",
                subtitle = if (german) "Weiterschauen" else "Continue watching",
                accent = cs.secondary,
                actionLabel = if (german) "Öffnen" else "Open",
                onAction = if (!isResizing) onOpenHub else null,
                compact = layout.isCompactWidth,
            )
        } else {
            val visibleCount = if (tile.spanX >= 3) 3 else 2
            Row(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                picks.take(visibleCount).forEach { item ->
                    val primaryFallback = remember(item.id, eco.jellyfinUrl, eco.jellyfinApiKey) {
                        val base = eco.jellyfinUrl.trimEnd('/')
                        val key = eco.jellyfinApiKey.trim()
                        if (base.isNotBlank() && key.isNotBlank() && item.id.isNotBlank()) {
                            "$base/Items/${item.id}/Images/Primary?maxWidth=480&api_key=$key"
                        } else ""
                    }
                    var useFallback by remember(item.backdropUrl) { mutableStateOf(item.backdropUrl.isBlank()) }
                    var allFailed by remember(item.id, item.backdropUrl) { mutableStateOf(false) }
                    val activeUrl = if (!useFallback) item.backdropUrl else primaryFallback
                    val cardShape = RoundedCornerShape(10.dp)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(cardShape)
                            .background(cs.surfaceContainerHighest.copy(alpha = 0.85f))
                            .clickable(enabled = !isResizing) { onOpenItem(item) },
                    ) {
                        if (activeUrl.isNotBlank() && !allFailed) {
                            AsyncImage(
                                model = activeUrl,
                                contentDescription = item.title,
                                contentScale = ContentScale.Crop,
                                onError = {
                                    if (!useFallback && primaryFallback.isNotBlank() && primaryFallback != item.backdropUrl) {
                                        useFallback = true
                                    } else {
                                        allFailed = true
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Movie,
                                contentDescription = null,
                                tint = cs.onSurfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 8.dp)
                                    .size(20.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        0f to Color.Transparent,
                                        0.38f to Color.Transparent,
                                        1f to Color.Black.copy(alpha = 0.84f),
                                    ),
                                ),
                        )
                        Text(
                            text = item.title,
                            color = Color.White,
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }
    }
}
