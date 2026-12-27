// SPDX-License-Identifier: MIT
package app.flick.tv.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.widgets.WidgetActionSpec
import de.faserf.common.widgets.WidgetFreshnessFormatter

/**
 * Unified M3 Expressive Bento card for integration & telemetry widgets.
 * Built on [WidgetCardShell] so TV D-pad focus rings and scaling work identically everywhere.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun IntegrationBentoWidgetCard(
    title: String,
    subtitle: String,
    badge: String,
    accent: Color,
    icon: ImageVector,
    isPhone: Boolean,
    onClick: () -> Unit,
    heroValue: String = "",
    metrics: List<String> = emptyList(),
    actions: List<WidgetActionSpec> = emptyList(),
    onAction: ((WidgetActionSpec) -> Unit)? = null,
    updatedAtEpochMs: Long = 0L,
    isStale: Boolean = false,
    isLoading: Boolean = false,
    german: Boolean = false,
    customizeBar: (@Composable () -> Unit)? = null,
) {
    WidgetCardShell(
        accent = accent,
        isPhone = isPhone,
        onClick = onClick,
        customizeBar = customizeBar,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            WidgetBadgePill(
                label = title.uppercase(),
                icon = icon,
                accent = accent,
                isPhone = isPhone,
            )
            WidgetStatusChip(
                text = badge,
                accent = accent,
                showDot = !isLoading,
                isPhone = isPhone,
            )
        }

        if (isLoading) {
            WidgetSkeletonBody(accent)
        } else {
            if (heroValue.isNotBlank()) {
                Text(
                    text = heroValue,
                    color = Color.White,
                    fontSize = if (isPhone) 22.sp else 26.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = subtitle,
                color = if (heroValue.isNotBlank()) M3ExpressiveTokens.OnSurfaceMuted else Color.White.copy(alpha = 0.92f),
                fontSize = if (isPhone) 12.5.sp else 13.5.sp,
                fontWeight = if (heroValue.isNotBlank()) FontWeight.Normal else FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val visibleMetrics = metrics.filter(String::isNotBlank).take(3)
            if (visibleMetrics.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    visibleMetrics.forEach { metric ->
                        Text(
                            text = metric,
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = if (isPhone) 11.sp else 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White.copy(alpha = 0.09f))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }
            if (actions.isNotEmpty() && onAction != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    actions.take(2).forEach { action ->
                        WidgetActionChip(
                            label = action.label,
                            accent = if (action.isPrimary) accent else M3ExpressiveTokens.OnSurfaceSubtle,
                            isPhone = isPhone,
                            onClick = { onAction(action) },
                        )
                    }
                }
            }
            if (isStale && updatedAtEpochMs > 0L) {
                val age = WidgetFreshnessFormatter.formatRelativeAge(updatedAtEpochMs, german)
                if (age.isNotBlank()) {
                    Text(
                        text = if (german) "Zwischengespeichert · $age" else "Cached · $age",
                        color = M3ExpressiveTokens.OnSurfaceSubtle,
                        fontSize = if (isPhone) 10.5.sp else 11.sp,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
internal fun RenderLiveIntegrationCard(
    id: SmartWidgetId,
    snapshot: de.faserf.common.widgets.WidgetSnapshot?,
    isLoading: Boolean,
    german: Boolean,
    isPhone: Boolean,
    onClick: () -> Unit,
    onAction: (WidgetActionSpec) -> Unit,
    customizeBar: (@Composable () -> Unit)? = null,
) {
    val accent = snapshot?.let { widgetHealthAccent(it.health) } ?: when (id) {
        SmartWidgetId.PRIVATE_DNS -> M3ExpressiveTokens.AccentPrimary
        SmartWidgetId.TAILSCALE, SmartWidgetId.FINANCE_HUB -> de.faserf.designsystem.tokens.FaserfDarkColors.Ok
        SmartWidgetId.AEGIS_BOT -> androidx.compose.material3.MaterialTheme.colorScheme.error
        SmartWidgetId.SHIELD_DNS -> M3ExpressiveTokens.AccentTertiary
        else -> androidx.compose.material3.MaterialTheme.colorScheme.primary
    }
    IntegrationBentoWidgetCard(
        title = snapshot?.title?.ifBlank { widgetFallbackTitle(id, german) } ?: widgetFallbackTitle(id, german),
        subtitle = snapshot?.subtitle?.ifBlank { widgetFallbackSubtitle(id, german) } ?: widgetFallbackSubtitle(id, german),
        badge = snapshot?.badge?.ifBlank { widgetFallbackBadge(id, german) } ?: widgetFallbackBadge(id, german),
        accent = accent,
        icon = widgetIconFor(id),
        isPhone = isPhone,
        onClick = onClick,
        heroValue = snapshot?.heroValue.orEmpty(),
        metrics = snapshot?.metrics?.map { it.displayText() }.orEmpty(),
        actions = snapshot?.actions.orEmpty(),
        onAction = onAction,
        updatedAtEpochMs = snapshot?.updatedAtEpochMs ?: 0L,
        isStale = snapshot?.isStale == true || snapshot?.health == de.faserf.common.widgets.WidgetHealth.OFFLINE,
        isLoading = isLoading,
        german = german,
        customizeBar = customizeBar,
    )
}
