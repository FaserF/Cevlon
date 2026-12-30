// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import app.flick.tv.home.TransitDepartureTimeHelper
import app.flick.tv.home.WidgetStructuredPersistence
import app.flick.tv.home.loadDbfWidgetBoard
import app.flick.tv.home.transitSeverityColor
import app.flick.tv.home.walkAdviceColor
import app.flick.tv.home.widgetFallbackSubtitle
import app.flick.tv.home.widgetHealthAccent
import app.flick.tv.home.widgetIconFor
import app.flick.tv.weather.WeatherLocation
import app.flick.tv.weather.WeatherReading
import app.flick.tv.weather.WeatherRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.OsDateTimeFormat
import de.faserf.common.widgets.ResolvedWidgetVisualConfig
import de.faserf.common.widgets.WidgetActionSpec
import de.faserf.common.widgets.WidgetDataBinding
import de.faserf.common.widgets.WidgetFreshnessState
import de.faserf.common.widgets.WidgetHealth
import de.faserf.common.widgets.WidgetPresentationPolicy
import de.faserf.common.widgets.WidgetSnapshot
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.integration.transit.TransitDensity
import de.faserf.integration.transit.TransitDepartureFormatter
import de.faserf.integration.transit.TransitLocationResolver
import de.faserf.widgetui.FaserfQuietAmbientStrip
import de.faserf.widgetui.FaserfUnifiedWidgetHeader
import de.faserf.widgetui.FaserfWidgetActionBar
import de.faserf.widgetui.FaserfWidgetMetricRow
import de.faserf.widgetui.FaserfWidgetStatusBody
import de.faserf.widgetui.WidgetLayoutInfo
import java.util.Date

/**
 * Unified zero-duplicate-icon live renderers for Phone Home Grid Smart Widgets
 * backed by `de.faserf:widget-ui` (`FaserfUnifiedWidgetHeader`, `FaserfWidgetStatusBody`,
 * `FaserfQuietAmbientStrip`).
 */
@Composable
internal fun LivePhoneSmartWidgetContent(
    tile: PhoneGridItem.SmartWidgetTile,
    eco: FaserfRuntimeConfig,
    weather: WeatherReading?,
    haEntities: List<HaLiveEntity> = emptyList(),
    snapshot: WidgetSnapshot?,
    dbfState: DbfWidgetState?,
    visual: ResolvedWidgetVisualConfig,
    layout: WidgetLayoutInfo,
    dataBinding: WidgetDataBinding = WidgetDataBinding(),
    accentOverride: Color? = null,
    german: Boolean,
    isResizing: Boolean,
    onQuickAction: (SmartWidgetId, WidgetActionSpec) -> Unit,
    onRefresh: () -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val id = tile.widgetId.uppercase()
    val smartId = PhoneSmartWidgetHelpers.parseSmartWidgetId(id)
    val freshness = snapshot?.let {
        WidgetPresentationPolicy.freshnessState(
            updatedAtEpochMs = it.updatedAtEpochMs,
            isStale = it.isStale,
            cachedFallback = it.cachedFallback,
        )
    } ?: WidgetFreshnessState.LIVE

    when (id) {
        "WEATHER" -> {
            val customCity = dataBinding.weatherLocationName.trim()
            val tileWeather by produceState<WeatherReading?>(initialValue = null, customCity) {
                if (customCity.isBlank()) {
                    value = null
                    return@produceState
                }
                val cached = withContext(Dispatchers.IO) { WidgetStructuredPersistence.loadWeather(context, customCity)?.first }
                if (cached != null) value = cached
                val fresh = runCatching {
                    val repo = WeatherRepository()
                    try {
                        val place = repo.search(customCity).firstOrNull() ?: return@runCatching null
                        val r = repo.conditions(WeatherLocation(place.latitude, place.longitude, place.name, false))
                        WidgetStructuredPersistence.saveWeather(context, customCity, r)
                        r
                    } finally {
                        repo.close()
                    }
                }.getOrNull()
                if (fresh != null) value = fresh
            }
            val effectiveWeather = if (customCity.isNotBlank()) tileWeather ?: weather else weather
            val meta = resolveGenericWidgetMeta(id, eco, effectiveWeather, german)
            val haWeather = haEntities.firstOrNull { it.domain == "weather" && !it.state.equals("unavailable", true) }
            val tempText = effectiveWeather?.let { "${it.temperature}°" }
                ?: haWeather?.currentTemp?.takeIf(String::isNotBlank)?.let { if (it.endsWith("°")) it else "$it°" }
            val condText = effectiveWeather?.condition?.label?.takeIf(String::isNotBlank)
                ?: haWeather?.state?.replace('_', ' ')?.replaceFirstChar(Char::uppercase)
            val hiLo = effectiveWeather?.takeIf { it.highTemp != null && it.lowTemp != null }
                ?.let { "${it.highTemp}° / ${it.lowTemp}°" }
            val title = tile.titleOverride.ifBlank {
                customCity.ifBlank { snapshot?.title?.ifBlank { meta.title } ?: meta.title }
            }
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (visual.showHeader) {
                    FaserfUnifiedWidgetHeader(
                        title = title,
                        icon = meta.icon,
                        accent = accentOverride ?: meta.accent,
                        layout = layout,
                        badge = hiLo,
                        freshness = freshness,
                        updatedAtEpochMs = snapshot?.updatedAtEpochMs ?: 0L,
                        showFreshness = visual.showFreshnessBadge,
                        onRefresh = if (!isResizing) onRefresh else null,
                    )
                }
                if (!tempText.isNullOrBlank()) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(tempText, color = cs.onSurface, fontSize = if (layout.isCompactWidth) 20.sp else 24.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        if (!condText.isNullOrBlank()) {
                            Text(condText, color = cs.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(bottom = 3.dp))
                        }
                    }
                    if (tile.spanY >= 2 && tile.spanX >= 3 && effectiveWeather?.hourlySlots?.isNotEmpty() == true) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            effectiveWeather.hourlySlots.take(4).forEach { slot ->
                                Column(
                                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(cs.surfaceContainerHighest.copy(alpha = 0.50f)).padding(vertical = 3.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(slot.hourLabel, color = cs.onSurfaceVariant, fontSize = 9.sp, maxLines = 1)
                                    Text("${slot.temperature}°", color = cs.onSurface, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                } else {
                    androidx.compose.foundation.layout.Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.CenterStart) {
                        FaserfWidgetStatusBody(
                            title = if (german) "Kein Wetter" else "No weather yet",
                            subtitle = if (german) "Tippen zum Laden" else "Tap to load",
                            accent = accentOverride ?: meta.accent,
                            actionLabel = if (!isResizing && !layout.isCompactWidth) (if (german) "Laden" else "Retry") else null,
                            onAction = if (!isResizing && !layout.isCompactWidth) onRefresh else null,
                            compact = layout.isCompactWidth,
                        )
                    }
                }
            }
        }
        "DBF_DEPARTURES" -> {
            val customStation = dataBinding.transitStation.trim()
            val walkMin = dataBinding.transitWalkMinutes ?: dbfState?.walkMinutes ?: eco.dbfWalkTimeMinutes
            val tileDbf by produceState<DbfWidgetState?>(initialValue = null, customStation, walkMin, eco.dbfBaseUrl, german) {
                if (customStation.isBlank() || customStation.equals(dbfState?.board?.station, ignoreCase = true)) {
                    value = null
                    return@produceState
                }
                val cached = withContext(Dispatchers.IO) { WidgetStructuredPersistence.loadTransit(context, customStation) }
                if (cached != null) {
                    val (deps, cachedAtMs) = cached
                    val upcoming = TransitDepartureTimeHelper.resolveUpcoming(deps, cachedAtMs, german = german).map { it.departure }
                    if (upcoming.isNotEmpty()) {
                        value = DbfWidgetState(
                            board = de.faserf.integration.transit.TransitStationBoard(customStation, upcoming, fetchedAtMs = cachedAtMs),
                            displayDepartures = upcoming,
                            walkMinutes = walkMin,
                        )
                    }
                }
                val baseUrl = eco.dbfBaseUrl.trim().trimEnd('/')
                val fresh = if (baseUrl.isNotBlank()) {
                    loadDbfWidgetBoard(baseUrl, customStation, walkMin, german, eco.dbfDataSource)
                } else null
                if (fresh != null) {
                    withContext(Dispatchers.IO) {
                        WidgetStructuredPersistence.saveTransit(context, customStation, fresh.board.departures.ifEmpty { fresh.displayDepartures })
                    }
                    value = fresh
                }
            }
            val effectiveDbf = if (customStation.isNotBlank() && !customStation.equals(dbfState?.board?.station, ignoreCase = true)) tileDbf else dbfState
            val meta = resolveGenericWidgetMeta(id, eco, weather, german)
            val resolvedUpcoming = remember(effectiveDbf, german) {
                TransitDepartureTimeHelper.resolveUpcoming(
                    departures = effectiveDbf?.board?.departures?.ifEmpty { effectiveDbf.displayDepartures }
                        ?: effectiveDbf?.displayDepartures.orEmpty(),
                    fetchedAtMs = effectiveDbf?.board?.fetchedAtMs ?: 0L,
                    german = german,
                )
            }
            val deps = resolvedUpcoming.map { it.departure }
            val accent = deps.firstOrNull()?.let { transitSeverityColor(it.severity) } ?: accentOverride ?: meta.accent
            val stationTitle = tile.titleOverride.ifBlank {
                customStation.ifBlank { snapshot?.title?.ifBlank { meta.title } ?: meta.title }
            }
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (visual.showHeader) {
                    FaserfUnifiedWidgetHeader(
                        title = stationTitle,
                        icon = meta.icon,
                        accent = accent,
                        layout = layout,
                        badge = if (deps.isNotEmpty() && freshness == WidgetFreshnessState.LIVE) "LIVE" else null,
                        freshness = freshness,
                        updatedAtEpochMs = snapshot?.updatedAtEpochMs ?: 0L,
                        showFreshness = visual.showFreshnessBadge,
                        onRefresh = if (!isResizing) onRefresh else null,
                    )
                }
                if (resolvedUpcoming.isNotEmpty()) {
                    resolvedUpcoming.take(if (layout.isSingleRow) 2 else 3).forEach { res ->
                        val dep = res.departure
                        val summary = TransitDepartureFormatter.formatDeparture(dep, TransitDensity.WIDGET_ROW, german)
                        val rowAccent = transitSeverityColor(summary.severity)
                        val walk = TransitLocationResolver.computeWalkAdvice(dep, walkMin, german)
                        val badgeText = res.delayBadge.ifBlank { res.effectiveClockTime }
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(cs.surfaceContainerHighest.copy(alpha = 0.45f)).padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(summary.headline, color = cs.onSurface, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            if (walk.label.isNotBlank() && !layout.isCompactWidth) {
                                Text(walk.label, color = walkAdviceColor(walk.reachability), fontSize = 9.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"))
                            }
                            Text(res.effectiveClockTime, color = cs.onSurface, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"))
                            if (res.delayBadge.isNotBlank() && badgeText != res.effectiveClockTime) {
                                Text(res.delayBadge, color = rowAccent, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"))
                            }
                        }
                    }
                } else {
                    FaserfWidgetStatusBody(
                        title = if (german) "Keine Abfahrten" else "No departures",
                        subtitle = if (german) "Verbindung offline" else "Feed offline",
                        accent = accent,
                        actionLabel = if (!isResizing && !layout.isCompactWidth) (if (german) "Laden" else "Retry") else null,
                        onAction = if (!isResizing && !layout.isCompactWidth) onRefresh else null,
                        compact = layout.isCompactWidth,
                    )
                }
            }
        }
        "CALENDAR" -> {
            val meta = resolveGenericWidgetMeta(id, eco, weather, german)
            val eventLines = snapshot?.extraLines?.filter(String::isNotBlank).orEmpty()
            val todayPill = OsDateTimeFormat.formatShortDate(context, Date()).substringBefore(",")
            if (eventLines.isEmpty() && visual.smartQuietEnabled) {
                androidx.compose.foundation.layout.Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    FaserfQuietAmbientStrip(
                        icon = meta.icon,
                        label = tile.titleOverride.ifBlank { if (german) "Heute" else "Today" },
                        detail = if (german) "Keine Termine" else "Clear schedule",
                        accent = accentOverride ?: meta.accent,
                        trailingPill = todayPill,
                    )
                }
            } else {
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (visual.showHeader) {
                        FaserfUnifiedWidgetHeader(
                            title = tile.titleOverride.ifBlank { if (german) "Heute" else "Today" },
                            icon = meta.icon,
                            accent = accentOverride ?: meta.accent,
                            layout = layout,
                            badge = if (eventLines.isNotEmpty()) "${eventLines.size}" else todayPill,
                        )
                    }
                    eventLines.take(if (layout.isSingleRow) 1 else 3).forEach { ev ->
                        Text("• $ev", color = cs.onSurface, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        "AT_A_GLANCE" -> {
            val meta = resolveGenericWidgetMeta(id, eco, weather, german)
            val dateStr = OsDateTimeFormat.formatShortDate(context, Date())
            val tempStr = weather?.let { "${it.temperature}° ${it.condition.label}" }.orEmpty()
            val detail = snapshot?.headline?.takeIf(String::isNotBlank) ?: snapshot?.subtitle.orEmpty()
            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(dateStr, color = cs.onSurface, fontSize = if (layout.isCompactWidth) 14.sp else 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.weight(1f))
                    if (tempStr.isNotBlank()) {
                        Text(tempStr, color = accentOverride ?: cs.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
                val metrics = snapshot?.metrics.orEmpty()
                if (metrics.isNotEmpty() && !layout.isCompactWidth) {
                    FaserfWidgetMetricRow(metrics = metrics, accent = accentOverride ?: meta.accent, maxItems = 3)
                } else if (detail.isNotBlank()) {
                    Text(detail, color = cs.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        "LIVE_UPDATES" -> {
            val meta = resolveGenericWidgetMeta(id, eco, weather, german)
            val accent = accentOverride ?: snapshot?.let { widgetHealthAccent(it.health) } ?: meta.accent
            val count = snapshot?.heroValue?.trim()?.toIntOrNull() ?: 0
            val extras = snapshot?.extraLines?.filter(String::isNotBlank).orEmpty()
            if (count == 0 && extras.isEmpty() && visual.smartQuietEnabled) {
                androidx.compose.foundation.layout.Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    FaserfQuietAmbientStrip(
                        icon = meta.icon,
                        label = tile.titleOverride.ifBlank { meta.title },
                        detail = if (german) "Keine Hinweise" else "All clear",
                        accent = accent,
                        trailingPill = if (german) "Ruhig" else "Quiet",
                    )
                }
            } else {
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (visual.showHeader) {
                        FaserfUnifiedWidgetHeader(
                            title = tile.titleOverride.ifBlank { meta.title },
                            icon = meta.icon,
                            accent = accent,
                            layout = layout,
                            badge = if (count > 0) "$count" else snapshot?.badge?.takeIf(String::isNotBlank),
                        )
                    }
                    extras.take(if (layout.isSingleRow) 1 else 3).forEach { line ->
                        Text("• $line", color = cs.onSurface, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        else -> {
            val meta = resolveGenericWidgetMeta(id, eco, weather, german)
            val accent = accentOverride ?: snapshot?.let { widgetHealthAccent(it.health) } ?: meta.accent
            val title = tile.titleOverride.ifBlank { snapshot?.title?.ifBlank { meta.title } ?: meta.title }
            val subtitle = snapshot?.subtitle?.takeIf(String::isNotBlank)
                ?: smartId?.let { widgetFallbackSubtitle(it, german) } ?: meta.subtitle
            val heroVal = snapshot?.heroValue?.trim().orEmpty()
            val isIdleFleet = id == "FLEET_STATUS" && (heroVal.isBlank() || heroVal == "-" || heroVal == "—") && snapshot?.extraLines.isNullOrEmpty()
            if (isIdleFleet && visual.smartQuietEnabled) {
                androidx.compose.foundation.layout.Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    FaserfQuietAmbientStrip(
                        icon = smartId?.let { widgetIconFor(it) } ?: meta.icon,
                        label = title,
                        detail = if (german) "Alle Nodes ruhig" else "All idle",
                        accent = accent,
                        trailingPill = snapshot?.badge?.takeIf(String::isNotBlank) ?: if (german) "RUHIG" else "IDLE",
                    )
                }
            } else {
                val hasActions = visual.showQuickActions &&
                    !layout.isSingleRow &&
                    snapshot?.health != WidgetHealth.UNCONFIGURED &&
                    smartId != null &&
                    snapshot?.actions?.isNotEmpty() == true
                val displayActions = remember(snapshot?.actions, id, layout.isCompactWidth) {
                    snapshot?.actions.orEmpty().map { act ->
                        if (id == "SHIELD_DNS" && layout.isCompactWidth) {
                            act.copy(label = act.label.removePrefix("Pause ").removePrefix("Pausieren ").trim())
                        } else act
                    }
                }
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(if (layout.isSingleRow) 3.dp else 4.dp)) {
                    if (visual.showHeader) {
                        FaserfUnifiedWidgetHeader(
                            title = title,
                            icon = smartId?.let { widgetIconFor(it) } ?: meta.icon,
                            accent = accent,
                            layout = layout,
                            badge = snapshot?.badge?.takeIf(String::isNotBlank)
                                ?: if (snapshot?.health == WidgetHealth.UNCONFIGURED) (if (german) "EINRICHTEN" else "SETUP") else null,
                            freshness = freshness,
                            updatedAtEpochMs = snapshot?.updatedAtEpochMs ?: 0L,
                            showFreshness = visual.showFreshnessBadge,
                        )
                    }
                    if (heroVal.isNotBlank() && heroVal != "-" && heroVal != "—") {
                        Text(
                            text = heroVal,
                            color = cs.onSurface,
                            fontSize = if (layout.isCompactWidth) 15.sp else 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Text(
                            text = subtitle,
                            color = cs.onSurfaceVariant,
                            fontSize = if (layout.isCompactWidth) 11.sp else 11.5.sp,
                            maxLines = if (hasActions && layout.isSingleRow) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (hasActions && smartId != null) {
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
        }
    }
}
