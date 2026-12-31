// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.home.SmartWidgetId
import app.flick.tv.home.widgetFallbackSubtitle
import app.flick.tv.home.widgetHealthAccent
import app.flick.tv.home.widgetIconFor
import app.flick.tv.weather.WeatherReading
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.widgets.ResolvedWidgetVisualConfig
import de.faserf.common.widgets.WidgetActionSpec
import de.faserf.common.widgets.WidgetFreshnessState
import de.faserf.common.widgets.WidgetHealth
import de.faserf.common.widgets.WidgetSnapshot
import de.faserf.widgetui.FaserfQuietAmbientStrip
import de.faserf.widgetui.FaserfWidgetActionBar
import de.faserf.widgetui.FaserfWidgetMetricRow
import de.faserf.widgetui.WidgetLayoutInfo

/**
 * Compact, telemetry-first renderer for infrastructure & service widgets
 * (`SHIELD_DNS`, `PRIVATE_DNS`, `OPENWRT`, `TAILSCALE`, `FINANCE_HUB`, `PAPERLESS_NGX`,
 * `AEGIS_BOT`, `FLEET_STATUS`, `QUICK_ACTIONS`).
 *
 * Replaces the generic duplicate header+box template with live status dots, crisp
 * inline action pills, and compact single-row setup strips when unconfigured.
 */
@Composable
internal fun PhoneInfraWidgetCard(
    tile: PhoneGridItem.SmartWidgetTile,
    eco: FaserfRuntimeConfig,
    weather: WeatherReading?,
    snapshot: WidgetSnapshot?,
    smartId: SmartWidgetId?,
    visual: ResolvedWidgetVisualConfig,
    layout: WidgetLayoutInfo,
    freshness: WidgetFreshnessState,
    accentOverride: Color?,
    german: Boolean,
    isResizing: Boolean,
    onQuickAction: (SmartWidgetId, WidgetActionSpec) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val id = tile.widgetId.uppercase()
    val meta = resolveGenericWidgetMeta(id, eco, weather, german)
    val accent = accentOverride ?: snapshot?.let { widgetHealthAccent(it.health) } ?: meta.accent
    val icon = smartId?.let { widgetIconFor(it) } ?: meta.icon
    val title = tile.titleOverride.ifBlank { snapshot?.title?.ifBlank { meta.title } ?: meta.title }
    val subtitle = snapshot?.subtitle?.takeIf(String::isNotBlank)
        ?: smartId?.let { widgetFallbackSubtitle(it, german) } ?: meta.subtitle
    val heroVal = snapshot?.heroValue?.trim().orEmpty()
    val isIdleFleet = id == "FLEET_STATUS" &&
        (heroVal.isBlank() || heroVal == "-" || heroVal == "—") &&
        snapshot?.extraLines.isNullOrEmpty()
    val isUnconfigured = snapshot?.health == WidgetHealth.UNCONFIGURED

    if (isIdleFleet && visual.smartQuietEnabled) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
            FaserfQuietAmbientStrip(
                icon = icon,
                label = title,
                detail = if (german) "Alle Nodes ruhig" else "All idle",
                accent = accent,
                trailingPill = snapshot?.badge?.takeIf(String::isNotBlank) ?: if (german) "RUHIG" else "IDLE",
            )
        }
        return
    }

    if (isUnconfigured && layout.isSingleRow) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
            FaserfQuietAmbientStrip(
                icon = icon,
                label = title,
                detail = subtitle,
                accent = cs.onSurfaceVariant,
                trailingPill = if (german) "SETUP" else "SETUP",
            )
        }
        return
    }

    val statusDotColor = when (snapshot?.health) {
        WidgetHealth.OK -> Color(0xFF10B981)
        WidgetHealth.WARN -> Color(0xFFF59E0B)
        WidgetHealth.ERROR, WidgetHealth.OFFLINE -> Color(0xFFEF4444)
        else -> accent
    }
    val primaryAction = snapshot?.actions?.firstOrNull()?.takeIf {
        visual.showQuickActions && !isUnconfigured && smartId != null
    }
    val displayActions = remember(snapshot?.actions, id, layout.isCompactWidth) {
        snapshot?.actions.orEmpty().map { act ->
            if (id == "SHIELD_DNS" && layout.isCompactWidth) {
                act.copy(label = act.label.removePrefix("Pause ").removePrefix("Pausieren ").trim())
            } else act
        }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(if (layout.isCompactWidth) 22.dp else 26.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(accent.copy(alpha = 0.20f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(if (layout.isCompactWidth) 13.dp else 15.dp))
            }
            Text(
                text = title,
                color = cs.onSurface,
                fontSize = if (layout.isCompactWidth) 11.5.sp else 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (primaryAction != null && layout.isSingleRow && smartId != null) {
                Text(
                    text = displayActions.first().label,
                    color = accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(accent.copy(alpha = 0.16f))
                        .clickable(enabled = !isResizing) { onQuickAction(smartId, primaryAction) }
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (freshness == WidgetFreshnessState.LIVE && !isUnconfigured) {
                        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(statusDotColor))
                    }
                    val badgeText = snapshot?.badge?.takeIf(String::isNotBlank)
                        ?: if (isUnconfigured) "SETUP" else ""
                    if (badgeText.isNotBlank() && !layout.isCompactWidth) {
                        Text(
                            text = badgeText,
                            color = statusDotColor,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        if (heroVal.isNotBlank() && heroVal != "-" && heroVal != "—") {
            Text(
                text = heroVal,
                color = cs.onSurface,
                fontSize = if (layout.isCompactWidth) 14.5.sp else 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Text(
                text = subtitle,
                color = cs.onSurfaceVariant,
                fontSize = if (layout.isCompactWidth) 10.5.sp else 11.5.sp,
                maxLines = if (layout.isSingleRow) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (!layout.isSingleRow && visual.showQuickActions && !isUnconfigured && smartId != null && displayActions.isNotEmpty()) {
            FaserfWidgetActionBar(
                actions = displayActions,
                accent = accent,
                compact = layout.isCompactWidth,
                onAction = { act -> if (!isResizing) onQuickAction(smartId, act) },
            )
        } else if (!layout.isCompactWidth && snapshot?.metrics?.isNotEmpty() == true) {
            FaserfWidgetMetricRow(metrics = snapshot.metrics, accent = accent, maxItems = 2)
        }
    }
}
