// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Train
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.home.TransitDepartureTimeHelper.ResolvedDeparture
import app.flick.tv.weather.WeatherReading
import app.flick.tv.weather.icon
import de.faserf.designsystem.glass.AtAGlanceBentoSectionCard
import de.faserf.integration.transit.TransitLocationResolver
import de.faserf.integration.transit.TransitReachability
import de.faserf.widgetui.FaserfWidgetSurface

internal val TransitOnTimeColor = Color(0xFF34D399)
internal val TransitDelayColor = Color(0xFFFBBF24)
internal val TransitAlertColor = Color(0xFFF87171)

internal fun departureStatusColor(res: ResolvedDeparture?): Color = when {
    res == null -> TransitOnTimeColor
    res.departure.isCancelled || res.delayMinutes >= 10 -> TransitAlertColor
    res.delayMinutes > 0 -> TransitDelayColor
    else -> TransitOnTimeColor
}

/**
 * Rich split Weather & Transit Bento card for Cevlon Hub's `For You` tab.
 * Weather half and each departure row are independently clickable with clear tap affordances.
 */
@Composable
internal fun DiscoverWeatherTransitCard(
    weather: WeatherReading?,
    haWeatherFallback: String,
    stationName: String,
    upcomingDepartures: List<ResolvedDeparture>,
    walkMinutes: Int,
    german: Boolean,
    onOpenWeather: () -> Unit,
    onOpenTransit: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val hasDepartures = upcomingDepartures.isNotEmpty()
    AtAGlanceBentoSectionCard(
        icon = if (hasDepartures) Icons.Rounded.Train else Icons.Rounded.Cloud,
        title = if (german) "Wetter & ÖPNV" else "Weather & Transit",
        badgeText = stationName.takeIf { it.isNotBlank() && hasDepartures },
        accentColor = Color(0xFF38BDF8),
        actionLabel = if (hasDepartures || stationName.isNotBlank()) {
            if (german) "ÖPNV" else "Transit"
        } else {
            if (german) "Wetter" else "Weather"
        },
        onActionClick = {
            if (hasDepartures || stationName.isNotBlank()) {
                onOpenTransit(stationName.ifBlank { null })
            } else {
                onOpenWeather()
            }
        },
        modifier = modifier,
    ) {
        // Clickable Weather half
        Surface(
            onClick = onOpenWeather,
            shape = RoundedCornerShape(14.dp),
            color = cs.surfaceContainerHigh.copy(alpha = 0.72f),
            border = BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.16f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = weather?.icon ?: Icons.Rounded.Cloud,
                    contentDescription = null,
                    tint = Color(0xFF38BDF8),
                    modifier = Modifier.size(22.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    when {
                        weather != null -> {
                            Text(
                                text = "${weather.temperature}° · ${weather.condition.label}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val meta = buildList {
                                if (weather.highTemp != null && weather.lowTemp != null) {
                                    add("H ${weather.highTemp}° · ${weather.lowTemp}°")
                                }
                                weather.apparentTemp?.let {
                                    add(if (german) "Gefühlt $it°" else "Feels $it°")
                                }
                            }.joinToString(" · ")
                            if (meta.isNotBlank()) {
                                Text(meta, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
                            }
                        }
                        haWeatherFallback.isNotBlank() -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = haWeatherFallback,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = Color(0xFF38BDF8).copy(alpha = 0.16f),
                                ) {
                                    Text(
                                        text = "HA",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFF38BDF8),
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                    )
                                }
                            }
                        }
                        else -> {
                            Text(
                                text = if (german) "Wetter einrichten" else "Set up weather",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface,
                                maxLines = 1,
                            )
                            Text(
                                text = if (german) "Tippen für Standort / Suche" else "Tap to configure or search",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
                weather?.precipProbNextHour?.takeIf { it > 0 }?.let { prob ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Icon(Icons.Rounded.WaterDrop, null, tint = Color(0xFF38BDF8), modifier = Modifier.size(13.dp))
                        Text("$prob%", style = MaterialTheme.typography.labelSmall, color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold)
                    }
                }
                Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        }

        // Clickable Transit departures list
        if (hasDepartures) {
            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.22f))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                upcomingDepartures.take(3).forEach { res ->
                    TransitDepartureRow(
                        resolved = res,
                        walkMinutes = walkMinutes,
                        german = german,
                        onClick = { onOpenTransit(stationName.ifBlank { null }) },
                    )
                }
            }
        } else if (stationName.isNotBlank()) {
            Surface(
                onClick = { onOpenTransit(stationName) },
                shape = RoundedCornerShape(14.dp),
                color = cs.surfaceContainerHigh.copy(alpha = 0.62f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Train, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    Text(
                        text = if (german) "Keine anstehenden Abfahrten · Live-Tafel öffnen" else "No upcoming departures · Open Live Board",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/**
 * Reusable live transit card for the `Tools` tab displaying next 4 upcoming departures.
 */
@Composable
internal fun DiscoverTransitToolsCard(
    stationName: String,
    upcomingDepartures: List<ResolvedDeparture>,
    walkMinutes: Int,
    german: Boolean,
    onOpenTransit: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    FaserfWidgetSurface(
        modifier = modifier.fillMaxWidth(),
        healthAccent = TransitOnTimeColor,
        onClick = { onOpenTransit(stationName.ifBlank { null }) },
    ) { _, _ ->
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Train, null, tint = TransitOnTimeColor, modifier = Modifier.size(16.dp))
                    Text(
                        text = stationName.ifBlank { if (german) "ÖPNV & Abfahrten" else "Transit & Departures" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (german) "Live-Tafel" else "Live Board", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
            }
            if (upcomingDepartures.isNotEmpty()) {
                upcomingDepartures.take(4).forEach { res ->
                    TransitDepartureRow(
                        resolved = res,
                        walkMinutes = walkMinutes,
                        german = german,
                        onClick = { onOpenTransit(stationName.ifBlank { null }) },
                    )
                }
            } else {
                Text(
                    text = if (german) "Keine anstehenden Abfahrten · Tippen für Live-Tafel" else "No upcoming departures · Tap for Live Board",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun TransitDepartureRow(
    resolved: ResolvedDeparture,
    walkMinutes: Int,
    german: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val dep = resolved.departure
    val statusColor = departureStatusColor(resolved)
    val walk = TransitLocationResolver.computeWalkAdvice(dep, walkMinutes, german)
    val platformWord = if (german) "Gl." else "Pl."
    val platformLabel = when {
        dep.platform.isBlank() -> ""
        dep.platformChanged -> if (german) "$platformWord ${dep.platform} (statt ${dep.scheduledPlatform})" else "$platformWord ${dep.platform} (was ${dep.scheduledPlatform})"
        else -> "$platformWord ${dep.platform}"
    }
    val subLine = buildList {
        if (platformLabel.isNotBlank()) add(platformLabel)
        if (walk.label.isNotBlank()) add(walk.label)
    }.joinToString(" · ")
    val walkColor = when (walk.reachability) {
        TransitReachability.LEAVE_NOW -> TransitDelayColor
        TransitReachability.UNREACHABLE -> TransitAlertColor
        else -> cs.onSurfaceVariant
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = cs.surfaceContainerHigh.copy(alpha = 0.68f),
        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.18f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = statusColor.copy(alpha = 0.18f),
            ) {
                Text(
                    text = dep.train.ifBlank { "—" },
                    color = statusColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = dep.destination.ifBlank { stationFallbackLabel(german) },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subLine.isNotBlank()) {
                    Text(
                        text = subLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (dep.platformChanged) TransitDelayColor else walkColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = resolved.effectiveClockTime,
                    style = TextStyle(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (dep.isCancelled) TransitAlertColor else cs.onSurface,
                        fontFeatureSettings = "tnum",
                    ),
                    maxLines = 1,
                )
                if (resolved.delayBadge.isNotBlank()) {
                    Text(
                        text = resolved.delayBadge,
                        style = TextStyle(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = statusColor,
                            fontFeatureSettings = "tnum",
                        ),
                        maxLines = 1,
                    )
                }
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
        }
    }
}

private fun stationFallbackLabel(german: Boolean): String = if (german) "Abfahrt" else "Departure"
