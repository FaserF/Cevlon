// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.phone.ai.OnDeviceAiSummaryCoordinator
import app.flick.tv.phone.ai.SummarySourceBadge
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.news.ArticleSummaryResult
import de.faserf.common.news.NewsArticle
import de.faserf.common.news.SummarySource
import kotlinx.coroutines.launch

/**
 * Auto-summarizing inline preview for the Discover Hero story (runs on-device when Gemini Nano
 * is available and thermal budget allows; cached 24h).
 */
@Composable
internal fun HeroAutoSummaryPreview(
    article: NewsArticle,
    german: Boolean,
    ecoConfig: FaserfRuntimeConfig?,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val coordinator = remember(ctx) { OnDeviceAiSummaryCoordinator.get(ctx) }
    var summary by remember(article.url) { mutableStateOf<ArticleSummaryResult?>(null) }

    LaunchedEffect(article.url) {
        coordinator.maybePrepareOnWifi()
        if (!coordinator.runtime.hasOnDeviceAccelerator()) return@LaunchedEffect
        val res = coordinator.summarizeArticle(
            title = article.title,
            paragraphs = emptyList(),
            fallbackSummary = article.summary,
            german = german,
            ecoConfig = ecoConfig,
            bulletCount = 2,
        )
        if (res.source == SummarySource.ON_DEVICE_NANO || res.source == SummarySource.OMNIROUTE_AI) {
            summary = res
        }
    }

    val active = summary ?: return
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(cs.tertiaryContainer.copy(alpha = 0.28f))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SummarySourceBadge(active.source)
            Text(
                text = if (german) "Kurzfassung" else "TL;DR",
                color = cs.onSurfaceVariant,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            text = active.text,
            color = cs.onSurface,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Compact sparkle `"TL;DR"` chip and expandable 2-bullet inline summary for secondary
 * Discover news cards (strictly on-demand tap, 24h cached).
 */
@Composable
internal fun MagazineInlineTldrRow(
    article: NewsArticle,
    german: Boolean,
    ecoConfig: FaserfRuntimeConfig?,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val coordinator = remember(ctx) { OnDeviceAiSummaryCoordinator.get(ctx) }
    var expanded by remember(article.url) { mutableStateOf(false) }
    var loading by remember(article.url) { mutableStateOf(false) }
    var summary by remember(article.url) { mutableStateOf<ArticleSummaryResult?>(null) }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(cs.tertiaryContainer.copy(alpha = 0.52f))
                    .clickable {
                        if (summary != null) {
                            expanded = !expanded
                        } else if (!loading) {
                            expanded = true
                            loading = true
                            scope.launch {
                                summary = coordinator.summarizeArticle(
                                    title = article.title,
                                    paragraphs = emptyList(),
                                    fallbackSummary = article.summary,
                                    german = german,
                                    ecoConfig = ecoConfig,
                                    bulletCount = 2,
                                )
                                loading = false
                            }
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (loading) {
                    CircularProgressIndicator(modifier = Modifier.size(11.dp), strokeWidth = 1.5.dp, color = cs.onTertiaryContainer)
                } else {
                    Icon(Icons.Rounded.AutoAwesome, null, tint = cs.onTertiaryContainer, modifier = Modifier.size(12.dp))
                }
                Text(
                    text = if (expanded && summary != null) (if (german) "TL;DR ausblenden" else "Hide TL;DR") else "TL;DR",
                    color = cs.onTertiaryContainer,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            summary?.let { SummarySourceBadge(it.source) }
        }
        AnimatedVisibility(visible = expanded && summary != null) {
            val active = summary
            if (active != null && active.text.isNotBlank()) {
                Text(
                    text = active.text,
                    color = cs.onSurface,
                    fontSize = 11.5.sp,
                    lineHeight = 15.5.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(cs.surfaceContainerHighest.copy(alpha = 0.65f))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                )
            }
        }
    }
}
