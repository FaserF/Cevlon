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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.home.CustomMetricResult
import app.flick.tv.home.CustomMetricWidgetLoader
import de.faserf.common.widgets.ResolvedWidgetVisualConfig
import de.faserf.common.widgets.WidgetDataBinding
import de.faserf.common.widgets.WidgetFreshnessState
import de.faserf.common.widgets.WidgetPresentationPolicy
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.widgetui.FaserfUnifiedWidgetHeader
import de.faserf.widgetui.FaserfWidgetStatusBody
import de.faserf.widgetui.WidgetLayoutInfo

/**
 * Renders a user-configurable `CUSTOM_METRIC` widget supporting either pinned Home Assistant
 * entities (with live values + inline toggles) or any REST/JSON API endpoint via JSONPath.
 */
@Composable
internal fun CustomMetricWidgetContent(
    tileId: String,
    titleOverride: String,
    binding: WidgetDataBinding,
    haEntities: List<HaLiveEntity>,
    visual: ResolvedWidgetVisualConfig,
    layout: WidgetLayoutInfo,
    german: Boolean,
    isResizing: Boolean,
    onToggleHaEntity: (HaLiveEntity) -> Unit,
    onOpenStudio: () -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val pinnedEntities = remember(binding.haEntityIds, haEntities) {
        if (binding.haEntityIds.isEmpty()) emptyList()
        else binding.haEntityIds.mapNotNull { id -> haEntities.firstOrNull { it.entityId == id } }
    }
    var metricResult by remember(tileId, binding.customApiUrl, binding.customApiJsonPath) {
        mutableStateOf<CustomMetricResult?>(null)
    }
    var refreshNonce by remember { mutableStateOf(0) }

    LaunchedEffect(tileId, binding.customApiUrl, binding.customApiJsonPath, refreshNonce) {
        if (binding.customApiUrl.startsWith("http")) {
            metricResult = CustomMetricWidgetLoader.load(context, tileId, binding)
        }
    }

    val headerTitle = titleOverride.ifBlank {
        binding.customApiLabel.ifBlank { if (german) "Eigenes Widget" else "Custom Metric" }
    }
    val freshness = metricResult?.let {
        WidgetPresentationPolicy.freshnessState(it.updatedAtEpochMs, cachedFallback = it.fromCache)
    } ?: WidgetFreshnessState.LIVE

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (visual.showHeader) {
            FaserfUnifiedWidgetHeader(
                title = headerTitle,
                icon = Icons.Rounded.Tune,
                accent = cs.primary,
                layout = layout,
                freshness = freshness,
                updatedAtEpochMs = metricResult?.updatedAtEpochMs ?: 0L,
                showFreshness = visual.showFreshnessBadge,
                onRefresh = if (!isResizing && binding.customApiUrl.startsWith("http")) {
                    { refreshNonce++ }
                } else null,
            )
        }

        val currentMetricResult = metricResult
        when {
            pinnedEntities.isNotEmpty() -> {
                val maxShow = if (layout.isSingleRow) 2 else 4
                pinnedEntities.take(maxShow).forEach { ent ->
                    val active = PhoneSmartWidgetHelpers.isEntityActive(ent)
                    val icon = when (ent.domain) {
                        "light" -> Icons.Rounded.Lightbulb
                        "climate" -> Icons.Rounded.Thermostat
                        else -> Icons.Rounded.PowerSettingsNew
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (active) cs.primaryContainer else cs.surfaceContainerHighest.copy(alpha = 0.55f))
                            .clickable(enabled = !isResizing) { onToggleHaEntity(ent) }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(icon, null, tint = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant, modifier = Modifier.size(14.dp))
                        Text(ent.name, color = if (active) cs.onPrimaryContainer else cs.onSurface, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(
                            if (ent.domain == "climate" && ent.currentTemp.isNotBlank()) "${ent.currentTemp}°" else ent.state,
                            color = (if (active) cs.onPrimaryContainer else cs.onSurfaceVariant),
                            fontSize = 10.sp,
                            maxLines = 1,
                        )
                    }
                }
            }
            currentMetricResult != null -> {
                val r = currentMetricResult
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(r.value, color = cs.onSurface, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    if (r.unit.isNotBlank()) {
                        Text(r.unit, color = cs.onSurfaceVariant, fontSize = 12.sp, modifier = Modifier.padding(bottom = 3.dp))
                    }
                }
                if (r.error.isNotBlank()) {
                    Text(
                        text = if (r.fromCache) (if (german) "Cache aktiv" else "Cached fallback") else r.error,
                        color = cs.onSurfaceVariant,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            else -> FaserfWidgetStatusBody(
                title = if (german) "Einrichten" else "Configure",
                subtitle = if (german) "HA-Entitäten oder JSON-API wählen" else "Pick HA entities or JSON API",
                accent = cs.primary,
                actionLabel = if (!isResizing) (if (german) "Studio" else "Setup") else null,
                onAction = if (!isResizing) onOpenStudio else null,
                compact = layout.isCompactWidth,
            )
        }
    }
}
