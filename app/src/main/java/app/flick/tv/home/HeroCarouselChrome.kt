// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.common.JellyfinLibraryBadgeMapper
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SeerrWallpaperItem

@Composable
internal fun HeroKenBurnsBackdrop(
    request: ImageRequest,
    contentDescription: String,
    allowAmbientZoom: Boolean,
) {
    val zoomModifier = if (allowAmbientZoom) {
        val kenBurns = rememberInfiniteTransition(label = "heroKenBurns")
        val zoom by kenBurns.animateFloat(
            initialValue = 1.0f,
            targetValue = 1.045f,
            animationSpec = infiniteRepeatable(tween(14_000, easing = LinearEasing), RepeatMode.Reverse),
            label = "heroAmbientZoom",
        )
        Modifier.graphicsLayer { scaleX = zoom; scaleY = zoom }
    } else {
        Modifier
    }
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize().then(zoomModifier),
    )
}

@Composable
internal fun HeroSourcePill(label: String, accent: Color, isAi: Boolean) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(accent.copy(alpha = 0.22f))
            .border(0.8.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(999.dp))
            .padding(horizontal = 9.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isAi) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = accent, modifier = Modifier.size(11.dp))
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = accent, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
internal fun HeroChip(label: String, bg: Color, fg: Color) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = fg,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
internal fun HeroChevronIndicator(
    left: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(Color(0x880F172A))
            .border(0.6.dp, Color(0x33FFFFFF), CircleShape)
            .focusable()
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (left) Icons.Rounded.ChevronLeft else Icons.Rounded.ChevronRight,
            contentDescription = if (left) "Previous" else "Next",
            tint = Color.White,
            modifier = Modifier.size(20.dp),
        )
    }
}

internal fun heroSourceBadgeLabel(
    item: SeerrWallpaperItem,
    badgeMappingSpec: String = JellyfinLibraryBadgeMapper.DEFAULT_MAPPING_SPEC,
): String = HeroCarouselPluginBridge.resolveSourceBadge(item, badgeMappingSpec).uppercase()

internal fun heroSourceAccent(source: String): Color = when (source.lowercase()) {
    "streamhub", "ai" -> Color(0xFF7DD3FC)
    "jellyfin", "local" -> Color(0xFFA78BFA)
    "seerr" -> Color(0xFF34D399)
    else -> M3ExpressiveTokens.AccentPrimary
}
