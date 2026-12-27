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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.home.DbfWidgetState
import app.flick.tv.home.SmartWidgetId
import app.flick.tv.home.transitSeverityColor
import app.flick.tv.home.walkAdviceColor
import app.flick.tv.home.widgetFallbackSubtitle
import app.flick.tv.home.widgetHealthAccent
import app.flick.tv.home.widgetIconFor
import app.flick.tv.weather.WeatherReading
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.OsDateTimeFormat
import de.faserf.common.widgets.WidgetActionSpec
import de.faserf.common.widgets.WidgetFreshnessFormatter
import de.faserf.common.widgets.WidgetHealth
import de.faserf.common.widgets.WidgetSnapshot
import de.faserf.integration.transit.TransitDensity
import de.faserf.integration.transit.TransitDepartureFormatter
import de.faserf.integration.transit.TransitLocationResolver
import java.util.Date

/**
 * Rich live content renderers for Phone Home Grid Smart Widgets (WEATHER, DBF_DEPARTURES,
 * LIVE_UPDATES, FLEET_STATUS, PRIVATE_DNS, TAILSCALE, OPENWRT, SHIELD_DNS, AEGIS_BOT,
 * FINANCE_HUB, PAPERLESS_NGX, AT_A_GLANCE, CALENDAR).
 */
@Composable
internal fun LivePhoneSmartWidgetContent(
    tile: PhoneGridItem.SmartWidgetTile,
    eco: FaserfRuntimeConfig,
    weather: WeatherReading?,
    snapshot: WidgetSnapshot?,
    dbfState: DbfWidgetState?,
    german: Boolean,
    isResizing: Boolean,
    onQuickAction: (SmartWidgetId, WidgetActionSpec) -> Unit,
    onRefresh: () -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val id = tile.widgetId.uppercase()
    val smartId = PhoneSmartWidgetHelpers.parseSmartWidgetId(id)

    when (id) {
        "WEATHER" -> {
            val meta = resolveGenericWidgetMeta(id, eco, weather, german)
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PhoneWidgetHeader(
                    icon = meta.icon,
                    title = tile.titleOverride.ifBlank { meta.title },
                    accent = meta.accent,
                    badge = weather?.takeIf { it.highTemp != null && it.lowTemp != null }
                        ?.let { "H ${it.highTemp}° / L ${it.lowTemp}°" },
                )
                if (weather != null) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${weather.temperature}°", color = cs.onSurface, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(weather.condition.label, color = cs.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1, modifier = Modifier.padding(bottom = 3.dp))
                    }
                    if (tile.spanX >= 3 && weather.hourlySlots.isNotEmpty()) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            weather.hourlySlots.take(4).forEach { slot ->
                                Column(
                                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(cs.surfaceContainerHighest.copy(alpha = 0.65f)).padding(vertical = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(slot.hourLabel, color = cs.onSurfaceVariant, fontSize = 9.sp, maxLines = 1)
                                    Text("${slot.temperature}°", color = cs.onSurface, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                } else {
                    Text(meta.subtitle, color = cs.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        "DBF_DEPARTURES" -> {
            val meta = resolveGenericWidgetMeta(id, eco, weather, german)
            val deps = dbfState?.displayDepartures.orEmpty()
            val accent = deps.firstOrNull()?.let { transitSeverityColor(it.severity) } ?: meta.accent
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                PhoneWidgetHeader(
                    icon = meta.icon,
                    title = tile.titleOverride.ifBlank { snapshot?.title?.ifBlank { meta.title } ?: meta.title },
                    accent = accent,
                    badge = if (deps.isNotEmpty()) "LIVE" else null,
                    onRefresh = if (!isResizing) onRefresh else null,
                )
                if (deps.isEmpty()) {
                    Text(
                        snapshot?.subtitle?.ifBlank { meta.subtitle } ?: meta.subtitle,
                        color = cs.onSurfaceVariant,
                        fontSize = 11.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    deps.take(if (tile.spanY >= 2) 3 else 2).forEach { dep ->
                        val summary = TransitDepartureFormatter.formatDeparture(dep, TransitDensity.WIDGET_ROW, german)
                        val rowAccent = transitSeverityColor(summary.severity)
                        val walk = TransitLocationResolver.computeWalkAdvice(dep, dbfState?.walkMinutes ?: eco.dbfWalkTimeMinutes, german)
                        val walkAccent = walkAdviceColor(walk.reachability)
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(cs.surfaceContainerHighest.copy(alpha = 0.55f)).padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(summary.headline, color = cs.onSurface, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            if (walk.label.isNotBlank() && tile.spanX >= 3) {
                                Text(walk.label, color = walkAccent, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                            Text(summary.badge, color = rowAccent, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
            }
        }
        "AT_A_GLANCE" -> {
            val meta = resolveGenericWidgetMeta(id, eco, weather, german)
            val line = listOf(
                OsDateTimeFormat.formatShortDate(context, Date()),
                weather?.let { "${it.temperature}° ${it.condition.label}" }.orEmpty(),
            ).filter(String::isNotBlank).joinToString(" · ")
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PhoneWidgetHeader(meta.icon, tile.titleOverride.ifBlank { meta.title }, meta.accent)
                Text(line, color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                snapshot?.headline?.takeIf(String::isNotBlank)?.let {
                    Text(it, color = cs.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        else -> {
            val meta = resolveGenericWidgetMeta(id, eco, weather, german)
            val accent = snapshot?.let { widgetHealthAccent(it.health) } ?: meta.accent
            val title = tile.titleOverride.ifBlank { snapshot?.title?.ifBlank { meta.title } ?: meta.title }
            val subtitle = snapshot?.subtitle?.takeIf(String::isNotBlank)
                ?: smartId?.let { widgetFallbackSubtitle(it, german) }
                ?: meta.subtitle
            val badge = snapshot?.badge?.takeIf(String::isNotBlank)
                ?: if (snapshot?.health == WidgetHealth.UNCONFIGURED) "SETUP" else null

            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                PhoneWidgetHeader(
                    icon = smartId?.let { widgetIconFor(it) } ?: meta.icon,
                    title = title,
                    accent = accent,
                    badge = badge,
                )
                if (!snapshot?.heroValue.isNullOrBlank()) {
                    Text(snapshot?.heroValue.orEmpty(), color = cs.onSurface, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                val extras = snapshot?.extraLines.orEmpty()
                if (extras.isNotEmpty() && tile.spanY >= 2) {
                    extras.take(2).forEach { line ->
                        Text(line, color = cs.onSurface, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    Text(subtitle, color = cs.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                val metricLine = snapshot?.metrics?.take(2)?.joinToString(" · ") { it.displayText() }.orEmpty()
                if (metricLine.isNotBlank() && tile.spanX >= 2) {
                    Text(metricLine, color = cs.onSurface.copy(alpha = 0.85f), fontSize = 10.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val primaryAction = snapshot?.actions?.firstOrNull()
                if (primaryAction != null && smartId != null) {
                    Text(
                        text = primaryAction.label,
                        color = accent,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(accent.copy(alpha = 0.16f))
                            .clickable(enabled = !isResizing) { onQuickAction(smartId, primaryAction) }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                } else if (snapshot?.isStale == true && snapshot.updatedAtEpochMs > 0L) {
                    Text(
                        WidgetFreshnessFormatter.formatRelativeAge(snapshot.updatedAtEpochMs, german),
                        color = cs.onSurfaceVariant.copy(alpha = 0.7f),
                        fontSize = 9.5.sp,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneWidgetHeader(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    accent: Color,
    badge: String? = null,
    onRefresh: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            modifier = Modifier.size(24.dp).clip(CircleShape).background(accent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = accent, modifier = Modifier.size(14.dp))
        }
        Text(
            text = title,
            color = cs.onSurface,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!badge.isNullOrBlank()) {
            Text(
                text = badge,
                color = accent,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(accent.copy(alpha = 0.16f))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
        if (onRefresh != null) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = "Refresh",
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(18.dp).clickable(onClick = onRefresh),
            )
        }
    }
}
