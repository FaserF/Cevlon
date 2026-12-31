// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Train
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.EcosystemOverlay
import app.flick.tv.home.DbfWidgetState
import app.flick.tv.home.SmartWidgetId
import app.flick.tv.home.widgetHealthAccent
import app.flick.tv.weather.WeatherReading
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.OsDateTimeFormat
import de.faserf.common.widgets.ResolvedWidgetVisualConfig
import de.faserf.common.widgets.WidgetHealth
import de.faserf.common.widgets.WidgetSnapshot
import de.faserf.integration.transit.TransitDensity
import de.faserf.integration.transit.TransitDepartureFormatter
import de.faserf.widgetui.FaserfUnifiedWidgetHeader
import de.faserf.widgetui.WidgetLayoutInfo
import java.util.Date

internal data class ConsolidatedWidgetMeta(
    val id: String,
    val titleEn: String,
    val titleDe: String,
    val subtitleEn: String,
    val subtitleDe: String,
    val defaultSpanX: Int,
    val defaultSpanY: Int,
    val icon: ImageVector,
    val accent: Color,
)

internal val CONSOLIDATED_WIDGET_CATALOG = listOf(
    ConsolidatedWidgetMeta(
        id = "WEATHER_TRANSIT",
        titleEn = "Weather & Transit",
        titleDe = "Wetter & ÖPNV",
        subtitleEn = "Conditions & next departures",
        subtitleDe = "Wetter & nächste Abfahrten",
        defaultSpanX = 4,
        defaultSpanY = 1,
        icon = Icons.Rounded.Train,
        accent = Color(0xFF38BDF8),
    ),
    ConsolidatedWidgetMeta(
        id = "INFRA_STATUS",
        titleEn = "Home & Infra",
        titleDe = "Netz & Infrastruktur",
        subtitleEn = "ShieldDNS, OpenWrt & Fleet",
        subtitleDe = "ShieldDNS, OpenWrt & Flotte",
        defaultSpanX = 4,
        defaultSpanY = 1,
        icon = Icons.Rounded.Hub,
        accent = Color(0xFF22D3EE),
    ),
    ConsolidatedWidgetMeta(
        id = "DOCS_FINANCE",
        titleEn = "Schedule & Docs",
        titleDe = "Termine & Docs",
        subtitleEn = "Calendar, Paperless & Finance",
        subtitleDe = "Kalender, Paperless & Finanzen",
        defaultSpanX = 4,
        defaultSpanY = 1,
        icon = Icons.Rounded.CalendarMonth,
        accent = Color(0xFFA78BFA),
    ),
)

@Composable
internal fun WeatherTransitConsolidatedCard(
    tile: PhoneGridItem.SmartWidgetTile,
    weather: WeatherReading?,
    dbfState: DbfWidgetState?,
    visual: ResolvedWidgetVisualConfig,
    layout: WidgetLayoutInfo,
    german: Boolean,
    onOpenDiscover: () -> Unit,
    onOpenTransit: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val upcoming = androidx.compose.runtime.remember(dbfState, german) {
        val raw = dbfState?.board?.departures?.ifEmpty { dbfState.displayDepartures }
            ?: dbfState?.displayDepartures.orEmpty()
        app.flick.tv.home.TransitDepartureTimeHelper.resolveUpcoming(
            departures = raw,
            fetchedAtMs = dbfState?.board?.fetchedAtMs ?: 0L,
            german = german,
        )
    }
    val primary = app.flick.tv.home.TransitDepartureTimeHelper.pickPrimaryNext(upcoming)
    val station = dbfState?.board?.station.orEmpty()
    val statusColor = when {
        primary == null -> Color(0xFF34D399)
        primary.departure.isCancelled || primary.delayMinutes >= 10 -> Color(0xFFF87171)
        primary.delayMinutes > 0 -> Color(0xFFFBBF24)
        else -> Color(0xFF34D399)
    }
    Row(
        modifier = Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Weather half — tinted mini sky chip
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(PhoneBespokeWidgetChrome.weatherSkyBrush(weather, cs.surface.luminance() < 0.45f))
                .clickable(onClick = onOpenDiscover)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Rounded.Cloud, null, tint = Color.White, modifier = Modifier.size(20.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = weather?.let { "${it.temperature}°" } ?: "—",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Text(
                    text = weather?.condition?.label?.takeIf(String::isNotBlank)
                        ?: if (german) "Kein Wetter" else "No weather",
                    color = Color.White.copy(alpha = 0.80f),
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // Subtle vertical divider
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .size(width = 1.dp, height = 34.dp)
                .background(cs.outlineVariant.copy(alpha = 0.28f)),
        )
        // Transit half — dark departure-board accent chip
        Row(
            modifier = Modifier
                .weight(1.25f)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF0B111C).copy(alpha = 0.86f))
                .clickable(onClick = onOpenTransit)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Rounded.Train, null, tint = statusColor, modifier = Modifier.size(19.dp))
            Column(modifier = Modifier.weight(1f)) {
                if (visual.showHeader && station.isNotBlank()) {
                    Text(
                        text = station,
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = primary?.let {
                        listOf(it.compactLabel, it.departure.destination.trim()).filter(String::isNotBlank).joinToString(" → ")
                    } ?: if (german) "Keine Abfahrten" else "No departures",
                    color = Color.White,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                )
                if (primary != null) {
                    val subLabel = primary.delayBadge.ifBlank { if (german) "Pünktlich" else "On time" }
                    Text(
                        text = subLabel,
                        color = statusColor,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InfraStatusConsolidatedCard(
    tile: PhoneGridItem.SmartWidgetTile,
    eco: FaserfRuntimeConfig,
    snapshots: Map<SmartWidgetId, WidgetSnapshot>,
    visual: ResolvedWidgetVisualConfig,
    layout: WidgetLayoutInfo,
    german: Boolean,
    onOpenOverlay: (EcosystemOverlay) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val shield = snapshots[SmartWidgetId.SHIELD_DNS] ?: snapshots[SmartWidgetId.PRIVATE_DNS]
    val wrt = snapshots[SmartWidgetId.OPENWRT]
    val fleet = snapshots[SmartWidgetId.FLEET_STATUS]
    val rows = listOf(
        Triple(
            Icons.Rounded.Security,
            "ShieldDNS",
            shield?.heroValue?.takeIf { it.isNotBlank() && it != "—" }
                ?: eco.shieldDnsDotHost.takeIf { it.isNotBlank() }
                ?: if (german) "Setup" else "Setup",
        ) to (shield?.health ?: WidgetHealth.UNCONFIGURED),
        Triple(
            Icons.Rounded.Router,
            "OpenWrt",
            wrt?.heroValue?.takeIf { it.isNotBlank() && it != "—" }
                ?: wrt?.badge?.takeIf { it.isNotBlank() }
                ?: if (german) "Setup" else "Setup",
        ) to (wrt?.health ?: WidgetHealth.UNCONFIGURED),
        Triple(
            Icons.Rounded.Hub,
            if (german) "Flotte" else "Fleet",
            fleet?.badge?.takeIf { it.isNotBlank() }
                ?: if (german) "Ruhig" else "Idle",
        ) to (fleet?.health ?: WidgetHealth.OK),
    )

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (visual.showHeader && !layout.isSingleRow) {
            FaserfUnifiedWidgetHeader(
                title = tile.titleOverride.ifBlank { if (german) "Netz & Infrastruktur" else "Home & Infra" },
                icon = Icons.Rounded.Hub,
                accent = Color(0xFF22D3EE),
                layout = layout,
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            rows.forEachIndexed { idx, (triple, health) ->
                val (icon, label, value) = triple
                val dotColor = widgetHealthAccent(health)
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(cs.surfaceContainerHighest.copy(alpha = 0.56f))
                        .clickable {
                            if (idx == 2) onOpenOverlay(EcosystemOverlay.Agents())
                            else onOpenOverlay(EcosystemOverlay.IntegrationsHub)
                        }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(icon, null, tint = dotColor, modifier = Modifier.size(13.dp))
                    Text(
                        text = "$label · $value",
                        color = cs.onSurface,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun DocsFinanceConsolidatedCard(
    tile: PhoneGridItem.SmartWidgetTile,
    snapshots: Map<SmartWidgetId, WidgetSnapshot>,
    visual: ResolvedWidgetVisualConfig,
    layout: WidgetLayoutInfo,
    german: Boolean,
    onOpenDiscover: () -> Unit,
    onOpenIntegrations: () -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val cal = snapshots[SmartWidgetId.CALENDAR]
    val docs = snapshots[SmartWidgetId.PAPERLESS_NGX]
    val fin = snapshots[SmartWidgetId.FINANCE_HUB]
    val todayLabel = OsDateTimeFormat.formatShortDate(context, Date()).substringBefore(",")
    val calLine = cal?.extraLines?.firstOrNull()?.takeIf(String::isNotBlank)
        ?: if (german) "Keine Termine" else "Clear schedule"

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onOpenDiscover)
                .padding(horizontal = 2.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Rounded.CalendarMonth, null, tint = Color(0xFFA78BFA), modifier = Modifier.size(15.dp))
            Text(
                text = if (german) "Heute ($todayLabel) · $calLine" else "Today ($todayLabel) · $calLine",
                color = cs.onSurface,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.20f))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MiniStatusChip(
                icon = Icons.Rounded.Description,
                label = "Paperless",
                value = docs?.heroValue?.takeIf { it.isNotBlank() && it != "—" } ?: if (german) "Setup" else "Setup",
                accent = Color(0xFF2DD4BF),
                onClick = onOpenIntegrations,
                modifier = Modifier.weight(1f),
            )
            MiniStatusChip(
                icon = Icons.Rounded.Savings,
                label = if (german) "Finanzen" else "Finance",
                value = fin?.heroValue?.takeIf { it.isNotBlank() && it != "—" } ?: if (german) "Setup" else "Setup",
                accent = Color(0xFF4ADE80),
                onClick = onOpenIntegrations,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MiniStatusChip(
    icon: ImageVector,
    label: String,
    value: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(cs.surfaceContainerHighest.copy(alpha = 0.50f))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, null, tint = accent, modifier = Modifier.size(13.dp))
        Text(
            text = "$label · $value",
            color = cs.onSurface,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
