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
import de.faserf.designsystem.widgets.FaserfSlimWidgetStatusRow
import de.faserf.designsystem.widgets.FaserfWidgetHeader
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.integration.transit.TransitDensity
import de.faserf.integration.transit.TransitDepartureFormatter
import de.faserf.integration.transit.TransitLocationResolver
import java.util.Date

/**
 * Rich live content renderers for Phone Home Grid Smart Widgets (WEATHER, DBF_DEPARTURES,
 * CALENDAR, LIVE_UPDATES, AT_A_GLANCE, FLEET_STATUS, PRIVATE_DNS, TAILSCALE, OPENWRT,
 * SHIELD_DNS, AEGIS_BOT, FINANCE_HUB, PAPERLESS_NGX).
 */
@Composable
internal fun LivePhoneSmartWidgetContent(
    tile: PhoneGridItem.SmartWidgetTile,
    eco: FaserfRuntimeConfig,
    weather: WeatherReading?,
    haEntities: List<HaLiveEntity> = emptyList(),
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
            val haWeather = haEntities.firstOrNull {
                it.domain == "weather" && !it.state.equals("unavailable", true)
            }
            val tempText = weather?.let { "${it.temperature}°" }
                ?: haWeather?.currentTemp?.takeIf(String::isNotBlank)?.let { if (it.endsWith("°")) it else "$it°" }
            val condText = weather?.condition?.label?.takeIf(String::isNotBlank)
                ?: haWeather?.state?.replace('_', ' ')?.replaceFirstChar(Char::uppercase)
            val hiLo = weather?.takeIf { it.highTemp != null && it.lowTemp != null }
                ?.let { "H ${it.highTemp}° / L ${it.lowTemp}°" }
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                FaserfWidgetHeader(
                    title = tile.titleOverride.ifBlank { snapshot?.title?.ifBlank { meta.title } ?: meta.title },
                    icon = meta.icon,
                    accent = meta.accent,
                    badge = hiLo,
                    isStale = snapshot?.isStale == true || snapshot?.cachedFallback == true,
                    onRefresh = if (!isResizing) onRefresh else null,
                )
                if (!tempText.isNullOrBlank()) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(tempText, color = cs.onSurface, fontSize = 23.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        if (!condText.isNullOrBlank()) {
                            Text(condText, color = cs.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 3.dp))
                        }
                    }
                    val feels = weather?.apparentTemp?.takeIf { it != weather.temperature }
                    if (feels != null && (tile.spanX < 3 || weather.hourlySlots.isEmpty())) {
                        Text("${if (german) "Gefühlt" else "Feels"} ${feels}°", color = cs.onSurfaceVariant, fontSize = 10.sp, maxLines = 1)
                    } else if (tile.spanX >= 3 && weather?.hourlySlots?.isNotEmpty() == true) {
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
                    val reason = snapshot?.errorReason?.takeIf(String::isNotBlank)
                        ?: snapshot?.subtitle?.takeIf { it.isNotBlank() && !it.contains("Tap for forecast", true) }
                        ?: if (german) "Keine Live-Wetterdaten" else "No live weather data"
                    FaserfSlimWidgetStatusRow(
                        title = if (german) "Offline" else "Unavailable",
                        subtitle = reason,
                        icon = meta.icon,
                        accent = meta.accent,
                        actionLabel = if (!isResizing) (if (german) "Retry" else "Retry") else null,
                        onAction = if (!isResizing) onRefresh else null,
                    )
                }
            }
        }
        "DBF_DEPARTURES" -> {
            val meta = resolveGenericWidgetMeta(id, eco, weather, german)
            val deps = dbfState?.displayDepartures.orEmpty()
            val haTransit = if (deps.isEmpty()) {
                haEntities.filter {
                    it.domain == "sensor" &&
                        (it.entityId.contains("depart", true) || it.entityId.contains("db_infoscreen", true)) &&
                        !it.state.equals("unavailable", true) && !it.state.equals("unknown", true)
                }.take(2)
            } else emptyList()
            val accent = deps.firstOrNull()?.let { transitSeverityColor(it.severity) } ?: meta.accent
            val stationTitle = tile.titleOverride.ifBlank {
                (snapshot?.title?.ifBlank { meta.title } ?: meta.title)
                    .substringBefore(" via ").substringBefore(",").trim()
            }
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                FaserfWidgetHeader(
                    title = stationTitle,
                    icon = meta.icon,
                    accent = accent,
                    badge = if (deps.isNotEmpty() || haTransit.isNotEmpty()) "LIVE" else snapshot?.badge?.takeIf(String::isNotBlank),
                    isStale = snapshot?.isStale == true || snapshot?.cachedFallback == true,
                    onRefresh = if (!isResizing) onRefresh else null,
                )
                when {
                    deps.isNotEmpty() -> deps.take(if (tile.spanY >= 2) 3 else 2).forEach { dep ->
                        val summary = TransitDepartureFormatter.formatDeparture(dep, TransitDensity.WIDGET_ROW, german)
                        val rowAccent = transitSeverityColor(summary.severity)
                        val walk = TransitLocationResolver.computeWalkAdvice(dep, dbfState?.walkMinutes ?: eco.dbfWalkTimeMinutes, german)
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(cs.surfaceContainerHighest.copy(alpha = 0.55f)).padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(summary.headline, color = cs.onSurface, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            if (walk.label.isNotBlank() && tile.spanX >= 3) {
                                Text(walk.label, color = walkAdviceColor(walk.reachability), fontSize = 9.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                            Text(summary.badge, color = rowAccent, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                    haTransit.isNotEmpty() -> haTransit.forEach { ent ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(cs.surfaceContainerHighest.copy(alpha = 0.55f)).padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(ent.name.substringBefore(" via ").trim(), color = cs.onSurface, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(ent.state, color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                    else -> FaserfSlimWidgetStatusRow(
                        title = if (german) "Keine Abfahrten" else "Offline",
                        subtitle = snapshot?.errorReason?.takeIf(String::isNotBlank)
                            ?: snapshot?.subtitle?.ifBlank { if (german) "Feed nicht erreichbar" else "Feed unreachable" }
                            ?: if (german) "Feed nicht erreichbar" else "Feed unreachable",
                        icon = meta.icon,
                        accent = accent,
                        isStale = snapshot?.isStale == true || snapshot?.cachedFallback == true,
                        actionLabel = if (!isResizing && tile.spanX >= 3) (if (german) "Retry" else "Retry") else null,
                        onAction = if (!isResizing && tile.spanX >= 3) onRefresh else null,
                    )
                }
            }
        }
        "CALENDAR" -> {
            val meta = resolveGenericWidgetMeta(id, eco, weather, german)
            val haCalendars = haEntities.filter {
                it.domain == "calendar" && !it.state.equals("unavailable", true) && !it.state.equals("unknown", true)
            }
            val eventLines = snapshot?.extraLines?.filter(String::isNotBlank).orEmpty().ifEmpty {
                haCalendars.filter { it.state.equals("on", true) }.map { it.name }.take(2)
            }
            val headline = snapshot?.headline?.takeIf { it.isNotBlank() && !it.matches(Regex("""^[A-Za-z]{3},\s*\d{2}\.\d{2}\.\d{4}$""")) }
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                FaserfWidgetHeader(
                    title = tile.titleOverride.ifBlank { if (german) "Heute" else "Today" },
                    icon = meta.icon,
                    accent = meta.accent,
                    badge = if (eventLines.isNotEmpty()) "${eventLines.size}" else OsDateTimeFormat.formatShortDate(context, Date()).substringBefore(","),
                )
                when {
                    eventLines.isNotEmpty() -> eventLines.take(2).forEach { ev ->
                        Text("• $ev", color = cs.onSurface, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    headline != null -> Text(headline, color = cs.onSurface, fontSize = 11.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    else -> Text(
                        if (german) "Keine weiteren Termine heute" else "Clear schedule today",
                        color = cs.onSurfaceVariant,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        "AT_A_GLANCE" -> {
            val meta = resolveGenericWidgetMeta(id, eco, weather, german)
            val dateStr = OsDateTimeFormat.formatShortDate(context, Date())
            val tempStr = weather?.let { "${it.temperature}° ${it.condition.label}" }.orEmpty()
            val detail = snapshot?.headline?.takeIf(String::isNotBlank)
                ?: snapshot?.subtitle?.takeIf(String::isNotBlank)
                ?: snapshot?.metrics?.firstOrNull()?.displayText().orEmpty()
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(dateStr, color = cs.onSurface, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.weight(1f))
                    if (tempStr.isNotBlank()) {
                        Text(tempStr, color = cs.primary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val metricsText = snapshot?.metrics?.take(2)?.joinToString(" · ") { it.displayText() }.orEmpty()
                    Text(
                        detail.ifBlank { meta.subtitle },
                        color = cs.onSurfaceVariant,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (metricsText.isNotBlank() && metricsText != detail) {
                        Text(
                            metricsText,
                            color = cs.onSurface,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(cs.surfaceContainerHighest.copy(alpha = 0.7f)).padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
        "LIVE_UPDATES" -> {
            val meta = resolveGenericWidgetMeta(id, eco, weather, german)
            val accent = snapshot?.let { widgetHealthAccent(it.health) } ?: meta.accent
            val count = snapshot?.heroValue?.trim()?.toIntOrNull()
            val extras = snapshot?.extraLines?.filter(String::isNotBlank).orEmpty()
            val isQuiet = count == 0 && extras.isEmpty()
            val badge = if (isQuiet) (if (german) "RUHIG" else "QUIET") else snapshot?.badge?.takeIf(String::isNotBlank)
            if (isQuiet) {
                FaserfSlimWidgetStatusRow(
                    title = tile.titleOverride.ifBlank { meta.title },
                    subtitle = if (german) "Ruhig · Keine aktiven Hinweise" else "Quiet · No active alerts",
                    icon = meta.icon,
                    accent = accent,
                )
            } else {
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    FaserfWidgetHeader(
                        title = tile.titleOverride.ifBlank { meta.title },
                        icon = meta.icon,
                        accent = accent,
                        badge = badge,
                    )
                    when {
                        extras.isNotEmpty() -> extras.take(2).forEach { line ->
                            Text("• $line", color = cs.onSurface, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        else -> Text(
                            snapshot?.subtitle?.ifBlank { meta.subtitle } ?: meta.subtitle,
                            color = cs.onSurfaceVariant,
                            fontSize = 11.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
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
                FaserfWidgetHeader(
                    title = title,
                    icon = smartId?.let { widgetIconFor(it) } ?: meta.icon,
                    accent = accent,
                    badge = badge,
                    isStale = snapshot?.isStale == true || snapshot?.cachedFallback == true,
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


