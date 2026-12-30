// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DoorFront
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SolarPower
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.home.HaEntityFilter
import app.flick.tv.home.HaTabFilter
import app.flick.tv.home.deriveHaRoomGroupFilters
import de.faserf.common.intelligence.HaEntitySnapshot
import de.faserf.common.intelligence.SmartHomeAlertAnalyzer
import de.faserf.common.intelligence.SmartHomeAlertSeverity
import de.faserf.designsystem.launcher.ExpressiveBentoEntityTile
import de.faserf.ecosystem.ha.HaLiveEntity
import java.util.Calendar
import kotlin.math.roundToInt

private sealed interface ShFilterChip {
    val key: String

    data object All : ShFilterChip { override val key: String = "all" }
    data object Active : ShFilterChip { override val key: String = "active" }
    data object Lights : ShFilterChip { override val key: String = "lights" }
    data object Switches : ShFilterChip { override val key: String = "switches" }
    data object Climate : ShFilterChip { override val key: String = "climate" }
    data object Covers : ShFilterChip { override val key: String = "covers" }
    data object Media : ShFilterChip { override val key: String = "media" }
    data object Scenes : ShFilterChip { override val key: String = "scenes" }
    data class Room(val group: HaTabFilter.RoomGroup) : ShFilterChip {
        override val key: String = "room:${group.token.lowercase()}"
    }
}

private fun matchesShFilter(entity: HaLiveEntity, filter: ShFilterChip): Boolean = when (filter) {
    ShFilterChip.All -> true
    ShFilterChip.Active -> entity.state.equals("on", true) || entity.state.equals("playing", true) || entity.state.equals("open", true)
    ShFilterChip.Lights -> entity.domain == "light"
    ShFilterChip.Switches -> entity.domain == "switch" || entity.domain == "fan"
    ShFilterChip.Climate -> entity.domain == "climate"
    ShFilterChip.Covers -> entity.domain == "cover"
    ShFilterChip.Media -> entity.domain == "media_player"
    ShFilterChip.Scenes -> entity.domain == "scene" || entity.domain == "script"
    is ShFilterChip.Room -> entity.areaName.equals(filter.group.token, true) ||
        entity.name.contains(filter.group.token, true) ||
        entity.entityId.contains(filter.group.token, true)
}

/**
 * Smart Home Live panel inside Discover+ with full parity to the main Smart Home tab:
 * - Global curation via [HaEntityFilter.curate] (preserving HA light-group member hiding)
 * - Combined Discover + global pinned entities
 * - Active/Lights/Switches/Climate/Covers/Media/Scenes + dynamic Room filter chips
 * - Expandable tile grid ("Show all / Show less") so no lights are cut off
 * - Live brightness scrubbing wired directly to Home Assistant
 */
@Composable
internal fun DiscoverSmartHomeProSection(
    entities: List<HaLiveEntity>,
    pinnedEntityIds: List<String>,
    pinnedSceneIds: List<String>,
    cols: Int,
    german: Boolean,
    onToggleEntity: (HaLiveEntity) -> Unit,
    onOpenFullSmartHome: () -> Unit,
    modifier: Modifier = Modifier,
    globalPinnedCsv: String = "",
    globalHiddenCsv: String = "",
    globalExcludedPatternsCsv: String = "",
    showHidden: Boolean = false,
    onSetLightBrightness: ((entityId: String, percent: Int) -> Unit)? = null,
    onRefresh: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    var selectedFilterKey by rememberSaveable { mutableStateOf(ShFilterChip.All.key) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(refreshing) {
        if (refreshing) {
            delay(600L)
            refreshing = false
        }
    }

    val curatedEntities = remember(entities, globalPinnedCsv, globalHiddenCsv, globalExcludedPatternsCsv, showHidden) {
        HaEntityFilter.curateLive(
            items = entities,
            pinnedCsv = globalPinnedCsv,
            hiddenCsv = globalHiddenCsv,
            showHidden = showHidden,
            ignoreSyncedAllowlist = true,
            excludedPatternsCsv = globalExcludedPatternsCsv,
        )
    }

    val roomFilters = remember(curatedEntities) { deriveHaRoomGroupFilters(curatedEntities) }
    val allFilters = remember(curatedEntities, roomFilters, selectedFilterKey) {
        val candidates = buildList<ShFilterChip> {
            add(ShFilterChip.All)
            add(ShFilterChip.Active)
            add(ShFilterChip.Lights)
            add(ShFilterChip.Switches)
            add(ShFilterChip.Climate)
            add(ShFilterChip.Covers)
            add(ShFilterChip.Media)
            add(ShFilterChip.Scenes)
            roomFilters.forEach { add(ShFilterChip.Room(it)) }
        }
        candidates.filter { chip ->
            chip == ShFilterChip.All ||
                chip.key == selectedFilterKey ||
                curatedEntities.any { matchesShFilter(it, chip) }
        }
    }
    val selectedFilter = remember(allFilters, selectedFilterKey) {
        allFilters.firstOrNull { it.key == selectedFilterKey } ?: ShFilterChip.All
    }

    val defaultLimit = if (cols >= 3) 9 else 8
    val analysis = remember(curatedEntities, german, defaultLimit) {
        val snaps = curatedEntities.map {
            val detailText = buildString {
                if (it.detail.isNotBlank()) append(it.detail)
                if (it.areaName.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append(it.areaName)
                }
            }
            HaEntitySnapshot(
                entityId = it.entityId,
                domain = it.domain,
                name = it.name,
                state = it.state,
                detail = detailText,
                currentTemp = it.currentTemp,
                brightness = it.brightness,
                hiddenBy = it.hiddenBy,
                disabledBy = it.disabledBy,
                restored = it.restored,
            )
        }
        SmartHomeAlertAnalyzer.analyze(
            snaps,
            Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
            german = german,
            maxFavorites = defaultLimit,
        )
    }

    val scenes = remember(curatedEntities, pinnedSceneIds) {
        val allScenes = curatedEntities.filter { it.domain == "scene" || it.domain == "script" }
        val pinned = pinnedSceneIds.mapNotNull { id -> allScenes.firstOrNull { it.entityId == id } }
        (pinned + allScenes.filterNot { it.entityId in pinnedSceneIds }).take(10)
    }

    val globalPinnedIds = remember(globalPinnedCsv) {
        globalPinnedCsv.split(',', ';', '\n').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    }

    val matchingEntities = remember(curatedEntities, pinnedEntityIds, globalPinnedIds, analysis, selectedFilter) {
        val byId = curatedEntities.associateBy { it.entityId.lowercase() }
        if (selectedFilter == ShFilterChip.All) {
            val combinedPins = (pinnedEntityIds.map { it.lowercase() } + globalPinnedIds).distinct()
            val pinned = combinedPins.mapNotNull { byId[it] }
            when {
                pinned.isNotEmpty() -> pinned
                analysis.recommendedEntityIds.isNotEmpty() -> analysis.recommendedEntityIds.mapNotNull { byId[it.lowercase()] }
                else -> curatedEntities.filter { it.domain in setOf("light", "switch", "climate", "cover", "media_player") }
            }
        } else {
            curatedEntities.filter { matchesShFilter(it, selectedFilter) }
        }
    }
    val shownEntities = if (expanded) matchingEntities else matchingEntities.take(defaultLimit)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onOpenFullSmartHome)
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Rounded.Home, null, tint = cs.primary, modifier = Modifier.size(18.dp))
                Text(
                    text = if (german) "Smart Home Live" else "Smart Home Live",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
                if (curatedEntities.isNotEmpty()) {
                    Text(
                        text = "${curatedEntities.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (onRefresh != null) {
                    IconButton(
                        onClick = {
                            if (!refreshing) {
                                refreshing = true
                                onRefresh()
                            }
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        if (refreshing) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = cs.primary,
                                modifier = Modifier.size(16.dp),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = if (german) "Aktualisieren" else "Refresh",
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenFullSmartHome)
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(if (german) "Alle" else "See all", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
            }
        }

        if (curatedEntities.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = cs.surfaceContainerHigh.copy(alpha = 0.78f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (german) "Home Assistant wird synchronisiert oder keine sichtbaren Entitäten." else "Syncing Home Assistant or no visible entities.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (onRefresh != null) {
                        OutlinedButton(onClick = onRefresh) { Text(if (german) "Neu laden" else "Retry") }
                    }
                }
            }
            return@Column
        }

        if (analysis.alerts.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                analysis.alerts.take(4).forEach { alert ->
                    val isCrit = alert.severity == SmartHomeAlertSeverity.CRITICAL
                    Surface(
                        onClick = onOpenFullSmartHome,
                        shape = RoundedCornerShape(14.dp),
                        color = if (isCrit) cs.errorContainer.copy(alpha = 0.72f) else cs.tertiaryContainer.copy(alpha = 0.65f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(if (isCrit) Icons.Rounded.Warning else Icons.Rounded.DoorFront, null, tint = if (isCrit) cs.error else cs.tertiary, modifier = Modifier.size(15.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(alert.title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = if (isCrit) cs.onErrorContainer else cs.onTertiaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (alert.detail.isNotBlank()) {
                                    Text(alert.detail, style = MaterialTheme.typography.bodySmall, color = (if (isCrit) cs.onErrorContainer else cs.onTertiaryContainer).copy(alpha = 0.82f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (analysis.pvWatts != null || analysis.powerWatts != null || analysis.avgClimateTemp != null || analysis.lightsOnCount > 0) {
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                analysis.pvWatts?.let { TelemetryChip(Icons.Rounded.SolarPower, "PV ${it}W", Color(0xFF34D399)) }
                analysis.powerWatts?.let { TelemetryChip(Icons.Rounded.Bolt, "${it}W", cs.primary) }
                analysis.batterySocPct?.let { TelemetryChip(Icons.Rounded.Bolt, "SoC $it%", Color(0xFF60A5FA)) }
                analysis.avgClimateTemp?.let { TelemetryChip(Icons.Rounded.Thermostat, "${"%.1f".format(it)}°C", Color(0xFFFB923C)) }
                if (analysis.lightsOnCount > 0) {
                    TelemetryChip(Icons.Rounded.Lightbulb, if (german) "${analysis.lightsOnCount} an" else "${analysis.lightsOnCount} on", Color(0xFFF59E0B))
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            allFilters.forEach { f ->
                val label = when (f) {
                    ShFilterChip.All -> if (german) "Favoriten" else "Favorites"
                    ShFilterChip.Active -> if (german) "Aktiv" else "Active"
                    ShFilterChip.Lights -> if (german) "Licht" else "Lights"
                    ShFilterChip.Switches -> if (german) "Schalter" else "Switches"
                    ShFilterChip.Climate -> if (german) "Klima" else "Climate"
                    ShFilterChip.Covers -> if (german) "Rolladen" else "Covers"
                    ShFilterChip.Media -> if (german) "Medien" else "Media"
                    ShFilterChip.Scenes -> if (german) "Szenen" else "Scenes"
                    is ShFilterChip.Room -> f.group.label
                }
                FilterChip(
                    selected = selectedFilter == f,
                    onClick = { selectedFilterKey = f.key; expanded = false },
                    label = { Text(label) },
                )
            }
        }

        if (scenes.isNotEmpty() && selectedFilter == ShFilterChip.All) {
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                scenes.forEach { sc ->
                    Surface(
                        onClick = { onToggleEntity(sc) },
                        shape = RoundedCornerShape(999.dp),
                        color = cs.secondaryContainer.copy(alpha = 0.72f),
                        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.25f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null, tint = cs.onSecondaryContainer, modifier = Modifier.size(15.dp))
                            Text(sc.name, style = MaterialTheme.typography.labelMedium, color = cs.onSecondaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        if (shownEntities.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = cs.surfaceContainerHigh.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = if (german) "Keine Entitäten in diesem Filter." else "No entities match this filter.",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(14.dp),
                )
            }
        } else {
            val rowCount = if (cols >= 3) 3 else 2
            shownEntities.chunked(rowCount).forEach { rowItems ->
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    rowItems.forEach { entity ->
                        val isOn = entity.state.equals("on", true) || entity.state.equals("playing", true) || entity.state.equals("open", true)
                        val icon = when (entity.domain) {
                            "light" -> Icons.Rounded.Lightbulb
                            "climate" -> Icons.Rounded.Thermostat
                            else -> Icons.Rounded.PowerSettingsNew
                        }
                        val supportsDim = entity.domain == "light" && isOn && !entity.isOnOffOnly
                        var scrub by remember(entity.entityId, entity.brightness) {
                            mutableFloatStateOf(if (entity.brightness in 0..255) entity.brightness / 255f else 0.7f)
                        }
                        ExpressiveBentoEntityTile(
                            title = entity.name,
                            subtitle = listOfNotNull(entity.areaName.takeIf { it.isNotBlank() }, entity.detail.ifBlank { entity.state.uppercase() }).joinToString(" · "),
                            isActive = isOn,
                            accentColor = if (entity.domain == "light") Color(0xFFF59E0B) else cs.primary,
                            onToggle = { onToggleEntity(entity) },
                            scrubValue = if (supportsDim) scrub else null,
                            onScrubChange = if (supportsDim) {
                                { next ->
                                    scrub = next
                                    onSetLightBrightness?.invoke(entity.entityId, (next * 100f).roundToInt().coerceIn(1, 100))
                                }
                            } else null,
                            icon = { Icon(icon, null, tint = if (isOn) Color.White else cs.onSurfaceVariant, modifier = Modifier.size(19.dp)) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (rowItems.size < rowCount) {
                        repeat(rowCount - rowItems.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            if (matchingEntities.size > defaultLimit) {
                OutlinedButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (expanded) {
                            if (german) "Weniger anzeigen" else "Show less"
                        } else {
                            if (german) "Alle ${matchingEntities.size} anzeigen" else "Show all (${matchingEntities.size})"
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun TelemetryChip(icon: ImageVector, text: String, tint: Color) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(999.dp), color = cs.surfaceContainerHigh.copy(alpha = 0.85f)) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
            Text(text, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
        }
    }
}
