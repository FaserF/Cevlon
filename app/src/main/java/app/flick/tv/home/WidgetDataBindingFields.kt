// SPDX-License-Identifier: MIT
package app.flick.tv.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.common.widgets.WidgetDataBinding
import de.faserf.ecosystem.ha.HaLiveEntity
import androidx.compose.ui.res.stringResource
import app.flick.tv.R

/**
 * Shared data-binding editor used by both [PixelPhoneWidgetStudioHost] and
 * `GlanceWidgetConfigActivity` (weather city, transit station/walk time, custom metric API & HA picker).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WidgetDataBindingFields(
    widgetId: String,
    data: WidgetDataBinding,
    german: Boolean,
    haEntities: List<HaLiveEntity> = emptyList(),
    onDataChange: (WidgetDataBinding) -> Unit,
) {
    val upper = widgetId.uppercase()
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            upper.contains("WEATHER") -> OutlinedTextField(
                value = data.weatherLocationName,
                onValueChange = { onDataChange(data.copy(weatherLocationName = it)) },
                label = { Text(if (german) "Ort / Stadt" else "City / Location") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            upper.contains("DBF") || upper.contains("TRANSIT") -> {
                OutlinedTextField(
                    value = data.transitStation,
                    onValueChange = { onDataChange(data.copy(transitStation = it)) },
                    label = { Text(if (german) "Bahnhof / Haltestelle" else "Station") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = data.transitWalkMinutes?.toString().orEmpty(),
                    onValueChange = { onDataChange(data.copy(transitWalkMinutes = it.toIntOrNull()?.coerceIn(1, 60))) },
                    label = { Text(if (german) "Fußweg (Min.)" else "Walk time (min)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            upper == "CUSTOM_METRIC" -> {
                if (haEntities.isNotEmpty()) {
                    var filter by remember { mutableStateOf("") }
                    Text(
                        text = if (german) "Home Assistant Entitäten (${data.haEntityIds.size})" else "Home Assistant entities (${data.haEntityIds.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = filter,
                        onValueChange = { filter = it },
                        label = { Text(if (german) "Entität filtern…" else "Filter entities…") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val matches = remember(haEntities, filter, data.haEntityIds) {
                        val q = filter.trim()
                        val pool = if (q.isEmpty()) haEntities else haEntities.filter {
                            it.name.contains(q, true) || it.entityId.contains(q, true)
                        }
                        pool.sortedByDescending { it.entityId in data.haEntityIds }.take(12)
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        matches.forEach { entity ->
                            val selected = entity.entityId in data.haEntityIds
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    val next = if (selected) data.haEntityIds - entity.entityId
                                    else (data.haEntityIds + entity.entityId).distinct()
                                    onDataChange(data.copy(haEntityIds = next))
                                },
                                label = { Text(entity.name.ifBlank { entity.entityId }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = data.customApiLabel,
                    onValueChange = { onDataChange(data.copy(customApiLabel = it)) },
                    label = { Text(if (german) "Label" else "Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = data.customApiUrl,
                    onValueChange = { onDataChange(data.copy(customApiUrl = it)) },
                    label = { Text(stringResource(R.string.widget_json_api_url)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = data.customApiJsonPath,
                    onValueChange = { onDataChange(data.copy(customApiJsonPath = it)) },
                    label = { Text(stringResource(R.string.widget_jsonpath_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = data.customApiUnit,
                    onValueChange = { onDataChange(data.copy(customApiUnit = it)) },
                    label = { Text(if (german) "Einheit (z.B. W, °C)" else "Unit (e.g. W, °C)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
