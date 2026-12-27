// SPDX-License-Identifier: MIT
package app.flick.tv.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Train
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import de.faserf.common.JellyfinRecItem
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.widgets.WidgetHealth
import de.faserf.common.widgets.WidgetSnapshot
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.integration.transit.TransitDensity
import de.faserf.integration.transit.TransitDepartureFormatter
import de.faserf.integration.transit.TransitLocationResolver
import de.faserf.integration.transit.TransitSeverity

internal fun transitSeverityColor(severity: TransitSeverity): Color = when (severity) {
    TransitSeverity.ON_TIME -> Color(0xFF34D399)
    TransitSeverity.MINOR_DELAY -> Color(0xFFFBBF24)
    TransitSeverity.MAJOR_DELAY, TransitSeverity.CANCELLED -> Color(0xFFFA233B)
}

@Composable
internal fun JellyfinPicksBentoWidget(
    snapshot: WidgetSnapshot?,
    picks: List<JellyfinRecItem>,
    german: Boolean,
    isPhone: Boolean,
    onOpenMedia: () -> Unit,
    customizeBar: (@Composable () -> Unit)? = null,
) {
    val accent = M3ExpressiveTokens.AccentTertiary
    WidgetCardShell(accent = accent, isPhone = isPhone, onClick = onOpenMedia, customizeBar = customizeBar) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WidgetBadgePill("JELLYFIN PICKS", Icons.Rounded.Movie, accent, isPhone)
            WidgetStatusChip(
                text = snapshot?.badge?.ifBlank { "MEDIA" } ?: if (picks.isNotEmpty()) "${picks.size} NEW" else "SETUP",
                accent = accent,
                showDot = picks.isNotEmpty(),
                isPhone = isPhone,
            )
        }
        if (picks.isEmpty()) {
            Text(
                text = snapshot?.subtitle?.ifBlank { widgetFallbackSubtitle(SmartWidgetId.JELLYFIN_PICKS, german) }
                    ?: widgetFallbackSubtitle(SmartWidgetId.JELLYFIN_PICKS, german),
                color = M3ExpressiveTokens.OnSurfaceMuted,
                fontSize = if (isPhone) 12.5.sp else 13.5.sp,
                maxLines = 2,
            )
            WidgetActionChip(
                label = if (german) "Medien-Hub öffnen" else "Open Media Hub",
                accent = accent,
                isPhone = isPhone,
                onClick = onOpenMedia,
            )
        } else {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                picks.take(if (isPhone) 2 else 3).forEach { item ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(if (isPhone) 86.dp else 104.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .clickable(onClick = onOpenMedia),
                    ) {
                        if (item.backdropUrl.isNotBlank()) {
                            AsyncImage(
                                model = item.backdropUrl,
                                contentDescription = item.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))),
                        )
                        Text(
                            text = item.title,
                            color = Color.White,
                            fontSize = if (isPhone) 11.sp else 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HermesAiBentoWidget(
    snapshot: WidgetSnapshot?,
    german: Boolean,
    isPhone: Boolean,
    onOpenHermes: () -> Unit,
    onOpenFleet: () -> Unit,
    onOpenHa: () -> Unit,
    customizeBar: (@Composable () -> Unit)? = null,
) {
    val accent = snapshot?.let { widgetHealthAccent(it.health) } ?: M3ExpressiveTokens.AccentSecondary
    WidgetCardShell(accent = accent, isPhone = isPhone, onClick = onOpenHermes, customizeBar = customizeBar) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WidgetBadgePill("HERMES AI", Icons.Rounded.AutoAwesome, accent, isPhone)
            WidgetStatusChip(
                text = snapshot?.badge?.ifBlank { "AI" } ?: "READY",
                accent = accent,
                showDot = true,
                isPhone = isPhone,
            )
        }
        Text(
            text = snapshot?.headline?.ifBlank { widgetFallbackSubtitle(SmartWidgetId.HERMES_AI, german) }
                ?: widgetFallbackSubtitle(SmartWidgetId.HERMES_AI, german),
            color = Color.White,
            fontSize = if (isPhone) 14.5.sp else 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val metrics = snapshot?.metrics.orEmpty()
        if (metrics.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                metrics.take(3).forEach { m ->
                    Text(
                        text = m.displayText(),
                        color = if (m.isAlert) FaserfDarkColors.Err else Color.White.copy(alpha = 0.9f),
                        fontSize = if (isPhone) 11.sp else 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White.copy(alpha = 0.09f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WidgetActionChip(
                label = if (german) "Jarvis fragen…" else "Ask Jarvis…",
                accent = accent,
                icon = Icons.Rounded.AutoAwesome,
                isPhone = isPhone,
                onClick = onOpenHermes,
            )
            WidgetActionChip(
                label = if (german) "Routinen" else "Routines",
                accent = M3ExpressiveTokens.OnSurfaceSubtle,
                isPhone = isPhone,
                onClick = onOpenHa,
            )
            WidgetActionChip(
                label = "Fleet",
                accent = M3ExpressiveTokens.AccentPrimary,
                isPhone = isPhone,
                onClick = onOpenFleet,
            )
        }
    }
}

@Composable
internal fun FleetStatusBentoWidget(
    snapshot: WidgetSnapshot?,
    german: Boolean,
    isPhone: Boolean,
    onOpenFleet: () -> Unit,
    customizeBar: (@Composable () -> Unit)? = null,
) {
    val accent = snapshot?.let { widgetHealthAccent(it.health) } ?: M3ExpressiveTokens.AccentPrimary
    WidgetCardShell(accent = accent, isPhone = isPhone, onClick = onOpenFleet, customizeBar = customizeBar) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WidgetBadgePill("FLEET STATUS", Icons.Rounded.Hub, accent, isPhone)
            WidgetStatusChip(
                text = snapshot?.badge?.ifBlank { "FLEET" } ?: "IDLE",
                accent = accent,
                showDot = snapshot?.health != WidgetHealth.UNCONFIGURED,
                isPhone = isPhone,
            )
        }
        Text(
            text = snapshot?.heroValue?.ifBlank { "—" } ?: "—",
            color = Color.White,
            fontSize = if (isPhone) 22.sp else 26.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = snapshot?.headline?.ifBlank { widgetFallbackSubtitle(SmartWidgetId.FLEET_STATUS, german) }
                ?: widgetFallbackSubtitle(SmartWidgetId.FLEET_STATUS, german),
            color = M3ExpressiveTokens.OnSurfaceMuted,
            fontSize = if (isPhone) 12.sp else 13.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        snapshot?.extraLines?.take(2)?.forEach { line ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val isOnline = line.contains("online", ignoreCase = true)
                Box(
                    Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (isOnline) FaserfDarkColors.Ok else Color(0xFF94A3B8)),
                )
                Text(line, color = Color.White.copy(alpha = 0.88f), fontSize = if (isPhone) 11.5.sp else 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun LiveUpdatesBentoWidget(
    snapshot: WidgetSnapshot?,
    german: Boolean,
    isPhone: Boolean,
    onOpenUpdates: () -> Unit,
    customizeBar: (@Composable () -> Unit)? = null,
) {
    val hasItems = !snapshot?.extraLines.isNullOrEmpty()
    val accent = if (hasItems) M3ExpressiveTokens.AccentWarning else FaserfDarkColors.Ok
    WidgetCardShell(accent = accent, isPhone = isPhone, onClick = onOpenUpdates, customizeBar = customizeBar) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WidgetBadgePill("LIVE UPDATES", Icons.Rounded.NotificationsActive, accent, isPhone)
            WidgetStatusChip(
                text = snapshot?.badge?.ifBlank { if (german) "RUHIG" else "CALM" } ?: if (german) "RUHIG" else "CALM",
                accent = accent,
                showDot = hasItems,
                isPhone = isPhone,
            )
        }
        val lines = snapshot?.extraLines.orEmpty()
        val inboxCount = snapshot?.metrics?.find { it.label.contains("updates", ignoreCase = true) || it.label.contains("Hinweise", ignoreCase = true) }?.value?.toIntOrNull() ?: 0

        if (lines.isNotEmpty() && inboxCount > 0) {
            // Show top 2 items with badges when active updates exist
            lines.take(2).forEach { line ->
                Text(
                    text = line,
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = if (isPhone) 12.sp else 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.07f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        } else {
            // When 0 active alerts, show helpful 1-line summary
            val summary = buildString {
                append(if (german) "Alles klar" else "All clear")
                snapshot?.subtitle?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
            }
            Text(
                text = summary,
                color = M3ExpressiveTokens.OnSurfaceMuted,
                fontSize = if (isPhone) 12.5.sp else 13.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun DbfDeparturesBentoWidget(
    station: String,
    walkMinutes: Int,
    state: DbfWidgetState?,
    german: Boolean,
    isPhone: Boolean,
    onRefresh: () -> Unit,
    onClick: () -> Unit,
    customizeBar: (@Composable () -> Unit)? = null,
) {
    val deps = state?.displayDepartures.orEmpty()
    val headerAccent = deps.firstOrNull()?.let { transitSeverityColor(it.severity) } ?: FaserfDarkColors.Warn
    val headerBadge = if (deps.isNotEmpty()) {
        TransitDepartureFormatter.formatDeparture(deps.first(), TransitDensity.WIDGET_ROW, german).badge
    } else "LIVE"

    WidgetCardShell(accent = headerAccent, isPhone = isPhone, onClick = onClick, customizeBar = customizeBar) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            WidgetBadgePill(
                label = station.ifBlank { if (german) "ABFAHRTEN" else "DEPARTURES" }.uppercase(),
                icon = Icons.Rounded.Train,
                accent = headerAccent,
                isPhone = isPhone,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                WidgetActionChip(
                    label = if (german) "Aktualisieren" else "Refresh",
                    accent = M3ExpressiveTokens.OnSurfaceSubtle,
                    icon = Icons.Rounded.Refresh,
                    isPhone = isPhone,
                    onClick = onRefresh,
                )
                WidgetStatusChip(text = headerBadge, accent = headerAccent, showDot = deps.isNotEmpty(), isPhone = isPhone)
            }
        }
        if (deps.isEmpty()) {
            val fallback = when {
                station.isBlank() && german -> "Lieblingsbahnhof in den Einstellungen setzen"
                station.isBlank() -> "Set a favorite station in Settings"
                german -> "$station · Keine Live-Daten verfügbar"
                else -> "$station · Live departures unavailable"
            }
            Text(fallback, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = if (isPhone) 12.5.sp else 13.5.sp, maxLines = 2)
        } else {
            deps.take(3).forEach { dep ->
                val summary = TransitDepartureFormatter.formatDeparture(dep, TransitDensity.WIDGET_ROW, german)
                val rowAccent = transitSeverityColor(summary.severity)
                val walkAdvice = TransitLocationResolver.computeWalkAdvice(dep, state?.walkMinutes ?: walkMinutes, german)
                val walkAccent = walkAdviceColor(walkAdvice.reachability)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = summary.headline,
                            color = Color.White,
                            fontSize = if (isPhone) 12.5.sp else 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (walkAdvice.label.isNotBlank()) {
                            WidgetStatusChip(text = walkAdvice.label, accent = walkAccent, isPhone = isPhone)
                        }
                        WidgetStatusChip(text = summary.badge, accent = rowAccent, isPhone = isPhone)
                    }
                    if (summary.subtitle.isNotBlank()) {
                        Text(
                            text = summary.subtitle,
                            color = if (summary.disruptionNote != null) rowAccent.copy(alpha = 0.92f) else M3ExpressiveTokens.OnSurfaceMuted,
                            fontSize = if (isPhone) 11.sp else 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
