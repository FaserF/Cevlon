// SPDX-License-Identifier: MIT
package app.flick.tv.home

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Train
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.widgets.WidgetDesignSpec
import de.faserf.common.widgets.WidgetHealth

internal fun widgetIconFor(id: SmartWidgetId): ImageVector = when (id) {
    SmartWidgetId.AT_A_GLANCE -> Icons.Rounded.AutoAwesome
    SmartWidgetId.WEATHER -> Icons.Rounded.Cloud
    SmartWidgetId.CALENDAR -> Icons.Rounded.CalendarMonth
    SmartWidgetId.HOME_CONTROLS -> Icons.Rounded.Home
    SmartWidgetId.MEDIA_NOW_PLAYING -> Icons.Rounded.MusicNote
    SmartWidgetId.QUICK_ACTIONS -> Icons.Rounded.Widgets
    SmartWidgetId.PRIVATE_DNS -> Icons.Rounded.Security
    SmartWidgetId.TAILSCALE -> Icons.Rounded.Dns
    SmartWidgetId.DBF_DEPARTURES -> Icons.Rounded.Train
    SmartWidgetId.FINANCE_HUB -> Icons.Rounded.Savings
    SmartWidgetId.OPENWRT -> Icons.Rounded.Router
    SmartWidgetId.SHIELD_DNS -> Icons.Rounded.Shield
    SmartWidgetId.AEGIS_BOT -> Icons.Rounded.SmartToy
    SmartWidgetId.PAPERLESS_NGX -> Icons.Rounded.Description
    SmartWidgetId.HERMES_AI -> Icons.Rounded.AutoAwesome
    SmartWidgetId.JELLYFIN_PICKS -> Icons.Rounded.Movie
    SmartWidgetId.LIVE_UPDATES -> Icons.Rounded.NotificationsActive
    SmartWidgetId.FLEET_STATUS -> Icons.Rounded.Hub
}

@Composable
internal fun WidgetCardShell(
    accent: Color,
    isPhone: Boolean,
    isHero: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    customizeBar: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val radius = (if (isHero) WidgetDesignSpec.CORNER_HERO_DP else WidgetDesignSpec.CORNER_CARD_DP).dp
    val shape = RoundedCornerShape(radius)
    val bgBrush = Brush.linearGradient(
        listOf(
            M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.86f),
            accent.copy(alpha = 0.14f),
        ),
    )
    val inner: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(bgBrush)
                .padding(if (isHero) 20.dp else if (isPhone) 15.dp else 17.dp),
            verticalArrangement = Arrangement.spacedBy(if (isHero) 12.dp else 9.dp),
        ) {
            content()
            if (customizeBar != null) customizeBar()
        }
    }

    if (isPhone) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .clip(shape)
                .border(1.dp, accent.copy(alpha = 0.22f), shape)
                .clickable(onClick = onClick),
        ) { inner() }
    } else {
        Surface(
            onClick = onClick,
            shape = ClickableSurfaceDefaults.shape(shape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = Color.Transparent,
                focusedContainerColor = M3Theme.colorScheme.surfaceContainerHighest.copy(alpha = 0.42f),
            ),
            border = ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(1.dp, M3Theme.colorScheme.outlineVariant.copy(alpha = 0.45f)), shape = shape),
                focusedBorder = Border(BorderStroke(2.4.dp, M3Theme.colorScheme.onSurface), shape = shape),
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.025f),
            modifier = modifier.fillMaxWidth(),
        ) { inner() }
    }
}

@Composable
internal fun WidgetBadgePill(
    label: String,
    icon: ImageVector,
    accent: Color,
    isPhone: Boolean = true,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(if (isPhone) 24.dp else 28.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.20f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = accent, modifier = Modifier.size(if (isPhone) 14.dp else 16.dp))
        }
        Text(
            text = label,
            color = accent,
            fontSize = if (isPhone) 11.sp else 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun WidgetStatusChip(
    text: String,
    accent: Color,
    showDot: Boolean = false,
    isPhone: Boolean = true,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(accent.copy(alpha = 0.18f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (showDot) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(accent),
            )
        }
        Text(
            text = text,
            color = accent,
            fontSize = if (isPhone) 10.5.sp else 11.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
internal fun WidgetActionChip(
    label: String,
    accent: Color,
    icon: ImageVector? = null,
    isPhone: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(999.dp)
    val contentRow: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .padding(horizontal = if (isPhone) 12.dp else 14.dp, vertical = if (isPhone) 7.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (icon != null) Icon(icon, null, tint = accent, modifier = Modifier.size(if (isPhone) 14.dp else 16.dp))
            Text(
                text = label,
                color = Color.White,
                fontSize = if (isPhone) 12.sp else 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    if (isPhone) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .sizeIn(minHeight = 40.dp)
                .clip(shape)
                .background(accent.copy(alpha = 0.20f))
                .border(0.8.dp, accent.copy(alpha = 0.45f), shape)
                .clickable(onClick = onClick),
        ) { contentRow() }
    } else {
        Surface(
            onClick = onClick,
            shape = ClickableSurfaceDefaults.shape(shape),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = accent.copy(alpha = 0.20f),
                focusedContainerColor = accent.copy(alpha = 0.42f),
            ),
            border = ClickableSurfaceDefaults.border(
                border = Border(BorderStroke(0.8.dp, accent.copy(alpha = 0.45f)), shape = shape),
                focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = shape),
            ),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        ) { contentRow() }
    }
}

@Composable
internal fun WidgetMiniBar(
    percent: Int,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val clamped = (percent.coerceIn(0, 100)) / 100f
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(5.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(Color.White.copy(alpha = 0.12f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(clamped)
                .fillMaxHeight()
                .clip(RoundedCornerShape(999.dp))
                .background(accent),
        )
    }
}

@Composable
internal fun WidgetSkeletonBody(accent: Color = M3ExpressiveTokens.AccentPrimary) {
    val transition = rememberInfiniteTransition(label = "widget_skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.72f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "widget_skeleton_alpha",
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.alpha(alpha)) {
        Box(
            Modifier
                .fillMaxWidth(0.55f)
                .height(14.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(accent.copy(alpha = 0.24f)),
        )
        Box(
            Modifier
                .fillMaxWidth(0.85f)
                .height(11.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.White.copy(alpha = 0.14f)),
        )
    }
}

internal fun healthStatusLabel(health: WidgetHealth, german: Boolean): String = when (health) {
    WidgetHealth.OK -> if (german) "LIVE" else "LIVE"
    WidgetHealth.WARN -> if (german) "PRÜFEN" else "WARN"
    WidgetHealth.ERROR -> if (german) "ALARM" else "ALERT"
    WidgetHealth.OFFLINE -> "OFFLINE"
    WidgetHealth.UNCONFIGURED -> if (german) "SETUP" else "SETUP"
    WidgetHealth.LOADING -> if (german) "LÄDT" else "SYNC"
}
