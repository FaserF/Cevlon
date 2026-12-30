// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DoorFront
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Train
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import app.flick.tv.home.HaEntityFilter
import app.flick.tv.home.TransitDepartureTimeHelper
import app.flick.tv.home.TransitDepartureTimeHelper.ResolvedDeparture
import app.flick.tv.phone.smartspace.DeviceSystemSignals
import app.flick.tv.weather.WeatherReading
import de.faserf.cinema.state.UnifiedContinueEntry
import de.faserf.common.CalendarEventItem
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.JellyfinRecItem
import de.faserf.common.news.NewsArticle
import de.faserf.designsystem.glass.AtAGlanceBentoSectionCard
import de.faserf.designsystem.glass.AtAGlanceMetricPill
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.hamqtt.LiveUpdateNotification
import de.faserf.hermesjarvis.HermesInsight
import de.faserf.videohub.VideoHubItem
import java.text.DateFormat
import java.util.Date

internal enum class GlanceCardKind {
    LIVE_UPDATES,
    SMART_HOME,
    WEATHER_TRANSIT,
    CALENDAR,
    MEDIA,
    NEWS,
    AI_TOOLS,
}

internal fun rankAtAGlanceCards(
    hasLiveUpdates: Boolean,
    activeLightsCount: Int,
    hasWeatherOrTransit: Boolean,
    hasCalendarOrAlarm: Boolean,
    hasMedia: Boolean,
    hasNews: Boolean,
    hasAiOrDevice: Boolean,
): List<GlanceCardKind> {
    val scored = buildList {
        if (hasLiveUpdates) add(GlanceCardKind.LIVE_UPDATES to 100)
        if (hasCalendarOrAlarm) add(GlanceCardKind.CALENDAR to 88)
        if (hasWeatherOrTransit) add(GlanceCardKind.WEATHER_TRANSIT to 84)
        add(GlanceCardKind.SMART_HOME to if (activeLightsCount > 0) 92 else 74)
        if (hasMedia) add(GlanceCardKind.MEDIA to 78)
        if (hasNews) add(GlanceCardKind.NEWS to 70)
        if (hasAiOrDevice) add(GlanceCardKind.AI_TOOLS to 58)
    }
    return scored.sortedByDescending { it.second }.map { it.first }
}

/**
 * Dynamic, priority-ranked At-a-Glance hub for Discover+'s `FOR_YOU` tab.
 * Every pill, card header, and item row is directly interactive.
 */
@Composable
internal fun DiscoverAtAGlanceHub(
    weather: WeatherReading?,
    haWeatherFallback: String = "",
    haEntities: List<HaLiveEntity>,
    pinnedHaEntityIds: List<String>,
    haGlobalPinnedCsv: String = "",
    haGlobalHiddenCsv: String = "",
    haGlobalExcludedPatternsCsv: String = "",
    haShowHidden: Boolean = false,
    transitStation: String = "",
    upcomingDepartures: List<ResolvedDeparture> = emptyList(),
    transitWalkMinutes: Int = 5,
    calendarEvents: List<CalendarEventItem>,
    liveUpdates: List<LiveUpdateNotification>,
    signals: DeviceSystemSignals,
    topArticles: List<NewsArticle>,
    deckTitle: String,
    unifiedContinue: List<UnifiedContinueEntry>,
    videoItems: List<VideoHubItem>,
    jellyfinRecs: List<JellyfinRecItem>,
    briefings: List<HermesInsight>,
    german: Boolean,
    ecoConfig: FaserfRuntimeConfig? = null,
    calmMode: Boolean,
    onSelectTab: (DiscoverHubTab) -> Unit,
    onToggleHaEntity: (HaLiveEntity) -> Unit,
    onOpenFullSmartHome: () -> Unit,
    onOpenTransit: (String?) -> Unit,
    onOpenWeather: () -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenAlarm: () -> Unit,
    onOpenLiveUpdate: (LiveUpdateNotification) -> Unit,
    onOpenArticle: (NewsArticle) -> Unit,
    onOpenMusic: () -> Unit,
    onOpenContinueEntry: (UnifiedContinueEntry) -> Unit,
    onOpenVideoItem: (VideoHubItem) -> Unit,
    onOpenJellyfinItem: (JellyfinRecItem) -> Unit,
    onOpenHermes: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val curatedHa = remember(haEntities, haGlobalPinnedCsv, haGlobalHiddenCsv, haGlobalExcludedPatternsCsv, haShowHidden) {
        HaEntityFilter.curateLive(
            items = haEntities,
            pinnedCsv = haGlobalPinnedCsv,
            hiddenCsv = haGlobalHiddenCsv,
            excludedPatternsCsv = haGlobalExcludedPatternsCsv,
            showHidden = haShowHidden,
            ignoreSyncedAllowlist = true,
        )
    }
    val lightsOn = remember(curatedHa) { curatedHa.count { it.domain == "light" && it.state.equals("on", true) } }
    val activeControllable = remember(curatedHa) {
        curatedHa.count { it.domain in setOf("light", "switch", "fan", "cover") && it.state.equals("on", true) }
    }
    val quickEntities = remember(curatedHa, pinnedHaEntityIds) {
        val byId = curatedHa.associateBy { it.entityId.lowercase() }
        val pinned = pinnedHaEntityIds.mapNotNull { id -> byId[id.lowercase()] }
            .filter { it.domain in setOf("light", "switch", "climate", "cover", "scene", "script") }
        val activeLights = curatedHa.filter { it.domain == "light" && it.state.equals("on", true) }
        val fallback = curatedHa.filter { it.domain in setOf("light", "switch", "climate") }
        (pinned + activeLights + fallback).distinctBy { it.entityId }.take(4)
    }
    val primaryDep = remember(upcomingDepartures) { TransitDepartureTimeHelper.pickPrimaryNext(upcomingDepartures) }
    val hasMedia = deckTitle.isNotBlank() || unifiedContinue.isNotEmpty() || videoItems.isNotEmpty() || jellyfinRecs.isNotEmpty()
    val hasWeatherOrTransit = weather != null || haWeatherFallback.isNotBlank() || primaryDep != null || transitStation.isNotBlank()
    val orderedCards = remember(
        liveUpdates.size, lightsOn, hasWeatherOrTransit, calendarEvents.size,
        signals.nextAlarmLabel, hasMedia, topArticles.size, briefings.size, signals.batteryPct,
    ) {
        rankAtAGlanceCards(
            hasLiveUpdates = liveUpdates.isNotEmpty(),
            activeLightsCount = lightsOn,
            hasWeatherOrTransit = hasWeatherOrTransit,
            hasCalendarOrAlarm = calendarEvents.isNotEmpty() || signals.nextAlarmLabel.isNotBlank(),
            hasMedia = hasMedia,
            hasNews = topArticles.isNotEmpty(),
            hasAiOrDevice = briefings.isNotEmpty() || signals.batteryPct > 0,
        )
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CevlonSmartBriefingCard(
            weather = weather,
            haWeatherFallback = haWeatherFallback,
            haEntities = curatedHa,
            topStory = topArticles.firstOrNull(),
            nextEventTitle = calendarEvents.firstOrNull()?.title.orEmpty(),
            nextDeparture = primaryDep,
            german = german,
            calmMode = calmMode,
            onOpenStory = onOpenArticle,
            onOpenSmartHome = onOpenFullSmartHome,
            onOpenWeather = onOpenWeather,
            onOpenTransit = { onOpenTransit(transitStation.ifBlank { null }) },
            onOpenCalendar = onOpenCalendar,
            ecoConfig = ecoConfig,
        )

        // Horizontal executive status pill strip (every pill clickable)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (weather != null || haWeatherFallback.isNotBlank()) {
                AtAGlanceMetricPill(
                    icon = Icons.Rounded.Cloud,
                    label = if (german) "Wetter" else "Weather",
                    value = weather?.let { "${it.temperature}°" } ?: haWeatherFallback,
                    accentColor = Color(0xFF38BDF8),
                    onClick = onOpenWeather,
                )
            }
            if (primaryDep != null) {
                AtAGlanceMetricPill(
                    icon = Icons.Rounded.Train,
                    label = transitStation.ifBlank { if (german) "Nächste Abfahrt" else "Next transit" },
                    value = listOf(primaryDep.compactLabel, primaryDep.delayBadge).filter(String::isNotBlank).joinToString(" "),
                    accentColor = departureStatusColor(primaryDep),
                    onClick = { onOpenTransit(transitStation.ifBlank { null }) },
                )
            }
            AtAGlanceMetricPill(
                icon = Icons.Rounded.Lightbulb,
                label = if (lightsOn > 0 || activeControllable == 0) {
                    if (german) "Lichter an" else "Lights on"
                } else {
                    if (german) "Aktiv" else "On"
                },
                value = when {
                    lightsOn > 0 -> "$lightsOn"
                    activeControllable > 0 -> "$activeControllable"
                    else -> if (german) "Aus" else "Off"
                },
                accentColor = if (lightsOn > 0 || activeControllable > 0) Color(0xFFF59E0B) else cs.outline,
                onClick = { onSelectTab(DiscoverHubTab.HOME_AI) },
            )
            if (calendarEvents.isNotEmpty() || signals.nextAlarmLabel.isNotBlank()) {
                AtAGlanceMetricPill(
                    icon = Icons.Rounded.CalendarMonth,
                    label = if (german) "Nächstes" else "Up next",
                    value = calendarEvents.firstOrNull()?.title ?: signals.nextAlarmLabel,
                    accentColor = Color(0xFFA78BFA),
                    onClick = { if (calendarEvents.isNotEmpty()) onOpenCalendar() else onOpenAlarm() },
                )
            }
            if (signals.batteryPct > 0) {
                AtAGlanceMetricPill(
                    icon = Icons.Rounded.BatteryStd,
                    label = if (german) "Akku" else "Battery",
                    value = "${signals.batteryPct}%",
                    accentColor = if (signals.batteryPct <= 20) cs.error else Color(0xFF60A5FA),
                    onClick = { onSelectTab(DiscoverHubTab.TOOLS) },
                )
            }
        }

        orderedCards.forEach { card ->
            when (card) {
                GlanceCardKind.LIVE_UPDATES -> AtAGlanceBentoSectionCard(
                    icon = Icons.Rounded.NotificationsActive,
                    title = "Live Updates",
                    badgeText = "${liveUpdates.size}",
                    accentColor = cs.primary,
                    actionLabel = if (german) "Öffnen" else "Open",
                    onActionClick = { liveUpdates.firstOrNull()?.let(onOpenLiveUpdate) },
                ) {
                    liveUpdates.take(3).forEach { upd ->
                        GlanceDetailRow(
                            text = listOf(upd.title, upd.text).filter { it.isNotBlank() }.joinToString(" · "),
                            onClick = { onOpenLiveUpdate(upd) },
                        )
                    }
                }
                GlanceCardKind.SMART_HOME -> AtAGlanceBentoSectionCard(
                    icon = Icons.Rounded.Home,
                    title = "Smart Home",
                    badgeText = if (lightsOn > 0) (if (german) "$lightsOn an" else "$lightsOn on") else null,
                    accentColor = Color(0xFFF59E0B),
                    actionLabel = if (german) "Öffnen" else "Open",
                    onActionClick = { onSelectTab(DiscoverHubTab.HOME_AI) },
                ) {
                    if (quickEntities.isEmpty()) {
                        GlanceDetailRow(
                            text = if (german) "Tippen, um Smart Home zu öffnen." else "Tap to open Smart Home.",
                            textColor = cs.onSurfaceVariant,
                            onClick = onOpenFullSmartHome,
                        )
                    } else {
                        quickEntities.chunked(2).forEach { pair ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEach { entity ->
                                    val isOn = entity.state.equals("on", true)
                                    val entityIcon = when (entity.domain) {
                                        "light" -> Icons.Rounded.Lightbulb
                                        "climate" -> Icons.Rounded.Thermostat
                                        "scene", "script" -> Icons.Rounded.AutoAwesome
                                        "cover" -> Icons.Rounded.DoorFront
                                        else -> Icons.Rounded.PowerSettingsNew
                                    }
                                    Surface(
                                        onClick = { onToggleHaEntity(entity) },
                                        shape = RoundedCornerShape(14.dp),
                                        color = if (isOn) Color(0xFFF59E0B).copy(alpha = 0.22f) else cs.surfaceContainerHigh,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(entityIcon, null, tint = if (isOn) Color(0xFFF59E0B) else cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
                                            Text(entity.name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, color = cs.onSurface)
                                        }
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                GlanceCardKind.WEATHER_TRANSIT -> DiscoverWeatherTransitCard(
                    weather = weather,
                    haWeatherFallback = haWeatherFallback,
                    stationName = transitStation,
                    upcomingDepartures = upcomingDepartures,
                    walkMinutes = transitWalkMinutes,
                    german = german,
                    onOpenWeather = onOpenWeather,
                    onOpenTransit = onOpenTransit,
                )
                GlanceCardKind.CALENDAR -> AtAGlanceBentoSectionCard(
                    icon = Icons.Rounded.CalendarMonth,
                    title = if (german) "Termine & Wecker" else "Calendar & Alarm",
                    badgeText = calendarEvents.size.takeIf { it > 0 }?.toString(),
                    accentColor = Color(0xFFA78BFA),
                    actionLabel = if (german) "Kalender" else "Calendar",
                    onActionClick = onOpenCalendar,
                ) {
                    val timeFmt = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
                    calendarEvents.take(2).forEach { ev ->
                        val whenStr = if (ev.isAllDay) (if (german) "Ganztägig" else "All day") else timeFmt.format(Date(ev.startEpochMs))
                        GlanceDetailRow(
                            text = listOf(whenStr, ev.title).filter { it.isNotBlank() }.joinToString(" · "),
                            onClick = onOpenCalendar,
                        )
                    }
                    if (signals.nextAlarmLabel.isNotBlank()) {
                        GlanceDetailRow(
                            text = if (german) "Wecker: ${signals.nextAlarmLabel}" else "Alarm: ${signals.nextAlarmLabel}",
                            textColor = cs.onSurfaceVariant,
                            onClick = onOpenAlarm,
                        )
                    }
                }
                GlanceCardKind.MEDIA -> AtAGlanceBentoSectionCard(
                    icon = Icons.Rounded.PlayArrow,
                    title = if (german) "Medien & Weiterschauen" else "Media & Continue",
                    accentColor = Color(0xFFEC4899),
                    actionLabel = if (german) "Mehr" else "More",
                    onActionClick = { onSelectTab(DiscoverHubTab.HOME_AI) },
                ) {
                    if (deckTitle.isNotBlank()) {
                        GlanceDetailRow(text = "♫ $deckTitle", onClick = onOpenMusic)
                    }
                    val cwItem = unifiedContinue.firstOrNull()
                    val vid = videoItems.firstOrNull()
                    val jf = jellyfinRecs.firstOrNull()
                    when {
                        cwItem != null -> GlanceDetailRow(
                            text = "${cwItem.title} · ${cwItem.subtitle}".trimEnd(' ', '·'),
                            textColor = cs.onSurfaceVariant,
                            leadingIcon = Icons.Rounded.PlayArrow,
                            iconTint = Color(0xFFEC4899),
                            onClick = { onOpenContinueEntry(cwItem) },
                        )
                        vid != null -> GlanceDetailRow(
                            text = vid.title,
                            textColor = cs.onSurfaceVariant,
                            leadingIcon = Icons.Rounded.PlayArrow,
                            iconTint = Color(0xFFEC4899),
                            onClick = { onOpenVideoItem(vid) },
                        )
                        jf != null -> GlanceDetailRow(
                            text = jf.title,
                            textColor = cs.onSurfaceVariant,
                            leadingIcon = Icons.Rounded.PlayArrow,
                            iconTint = Color(0xFFEC4899),
                            onClick = { onOpenJellyfinItem(jf) },
                        )
                    }
                }
                GlanceCardKind.NEWS -> AtAGlanceBentoSectionCard(
                    icon = Icons.Rounded.Newspaper,
                    title = if (german) "Top-Schlagzeilen" else "Top Headlines",
                    badgeText = "${topArticles.size}",
                    accentColor = Color(0xFF60A5FA),
                    actionLabel = if (german) "Alle News" else "All News",
                    onActionClick = { onSelectTab(DiscoverHubTab.NEWS) },
                ) {
                    topArticles.take(3).forEachIndexed { idx, art ->
                        if (idx > 0) HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.22f))
                        Column(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onOpenArticle(art) }.padding(vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(art.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = cs.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (art.sourceName.isNotBlank()) {
                                Text(art.sourceName, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
                            }
                        }
                    }
                }
                GlanceCardKind.AI_TOOLS -> AtAGlanceBentoSectionCard(
                    icon = if (briefings.isNotEmpty()) Icons.Rounded.AutoAwesome else Icons.Rounded.Widgets,
                    title = if (german) "KI & System" else "AI & System",
                    accentColor = cs.secondary,
                    actionLabel = "Tools",
                    onActionClick = { onSelectTab(DiscoverHubTab.TOOLS) },
                ) {
                    val b = briefings.firstOrNull()
                    if (b != null) {
                        GlanceDetailRow(text = b.body.ifBlank { b.title }, maxLines = 2, onClick = onOpenHermes)
                    } else if (signals.batteryPct > 0) {
                        GlanceDetailRow(
                            text = if (german) "Akku ${signals.batteryPct}% · Alles bereit" else "Battery ${signals.batteryPct}% · All ready",
                            textColor = cs.onSurfaceVariant,
                            onClick = { onSelectTab(DiscoverHubTab.TOOLS) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GlanceDetailRow(
    text: String,
    onClick: () -> Unit,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    maxLines: Int = 1,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (leadingIcon != null) {
            Icon(leadingIcon, null, tint = iconTint, modifier = Modifier.size(16.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = textColor,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
    }
}
