// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import de.faserf.plugin.PluginShelfItem

private data class NexScoreBannerStyle(
    val startColor: Color,
    val endColor: Color,
    val accentColor: Color,
    val icon: ImageVector,
    val label: String,
)

/**
 * Branded 16:9 Android TV banner artwork for NexScore Home channel shelf items so cards
 * never fall back to a flat gray placeholder icon.
 */
@Composable
internal fun NexScoreChannelBanner(
    item: PluginShelfItem,
    modifier: Modifier = Modifier,
    showText: Boolean = true,
) {
    val variant = item.metadata["banner_variant"]?.lowercase().orEmpty()
    val style = when {
        variant == "resume" || item.id.contains("resume", ignoreCase = true) -> NexScoreBannerStyle(
            startColor = Color(0xFF064E3B),
            endColor = Color(0xFF0F172A),
            accentColor = Color(0xFF34D399),
            icon = Icons.Rounded.PlayArrow,
            label = "RESUME MATCH",
        )
        variant == "career" || item.id.contains("career", ignoreCase = true) -> NexScoreBannerStyle(
            startColor = Color(0xFF4C1D95),
            endColor = Color(0xFF0F172A),
            accentColor = Color(0xFFFBBF24),
            icon = Icons.Rounded.EmojiEvents,
            label = "CAREER RANK",
        )
        variant == "quick_play" || item.id.contains("quick_play", ignoreCase = true) -> NexScoreBannerStyle(
            startColor = Color(0xFF0C4A6E),
            endColor = Color(0xFF0F172A),
            accentColor = Color(0xFF38BDF8),
            icon = Icons.Rounded.SportsEsports,
            label = "QUICK PLAY",
        )
        else -> null
    }

    if (style == null) {
        Image(
            painter = painterResource(R.drawable.banner_virtual_nexscore),
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            modifier = modifier.fillMaxSize(),
        )
        return
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.linearGradient(listOf(style.startColor, style.endColor))),
    ) {
        Image(
            painter = painterResource(R.drawable.banner_virtual_nexscore),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().alpha(0.16f),
        )
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(14.dp)
                .size(44.dp)
                .clip(CircleShape)
                .background(style.accentColor.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = style.icon,
                contentDescription = null,
                tint = style.accentColor,
                modifier = Modifier.size(26.dp),
            )
        }
        if (!showText) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(style.accentColor.copy(alpha = 0.25f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = style.label,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = style.accentColor,
                    letterSpacing = 0.6.sp,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(style.accentColor.copy(alpha = 0.25f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = style.label,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            color = style.accentColor,
                            letterSpacing = 0.6.sp,
                        )
                    }
                }
                Text(
                    text = item.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = item.subtitle
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        fontSize = 10.5.sp,
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
