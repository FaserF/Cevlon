// SPDX-License-Identifier: MIT
package app.flick.tv.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.flick.tv.EcosystemOverlay
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.widgets.WidgetActionSpec

internal fun LazyGridScope.universalWidgetUnconfiguredSection(
    unconfigured: List<SmartWidgetId>,
    cols: Int,
    german: Boolean,
    isPhone: Boolean,
    showUnconfigured: Boolean,
    onToggleShow: () -> Unit,
    openOverlayOr: (EcosystemOverlay, () -> Unit) -> Unit,
    onOpenHa: () -> Unit,
    onOpenMedia: () -> Unit,
    onOpenRemote: () -> Unit,
    onOpenHermes: () -> Unit,
) {
    if (unconfigured.isEmpty()) return
    item(key = "unconfigured_toggle", span = { GridItemSpan(cols) }) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (german) "Verfügbar zum Verbinden (${unconfigured.size})"
                else "Available to Connect (${unconfigured.size})",
                color = M3ExpressiveTokens.OnSurfaceMuted,
                fontSize = if (isPhone) 13.sp else 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            WidgetActionChip(
                label = if (showUnconfigured) (if (german) "Ausblenden" else "Collapse") else (if (german) "Anzeigen" else "Show"),
                accent = M3ExpressiveTokens.OnSurfaceSubtle,
                icon = if (showUnconfigured) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                isPhone = isPhone,
                onClick = onToggleShow,
            )
        }
    }
    if (showUnconfigured) {
        itemsIndexed(
            items = unconfigured,
            key = { _, id -> "avail_${id.name}" },
        ) { _, id ->
            val openSetupTarget: () -> Unit = {
                when (id) {
                    SmartWidgetId.TAILSCALE -> openOverlayOr(EcosystemOverlay.Tailscale, onOpenHa)
                    SmartWidgetId.DBF_DEPARTURES -> openOverlayOr(EcosystemOverlay.DbfDepartures, onOpenHa)
                    SmartWidgetId.FLEET_STATUS -> openOverlayOr(EcosystemOverlay.Agents(), onOpenRemote)
                    SmartWidgetId.HERMES_AI -> onOpenHermes()
                    SmartWidgetId.JELLYFIN_PICKS -> onOpenMedia()
                    else -> openOverlayOr(EcosystemOverlay.IntegrationsHub, onOpenHa)
                }
            }
            IntegrationBentoWidgetCard(
                title = widgetFallbackTitle(id, german),
                subtitle = widgetFallbackSubtitle(id, german),
                badge = if (german) "VERBINDEN" else "CONNECT",
                accent = M3Theme.colorScheme.outline,
                icon = widgetIconFor(id),
                isPhone = isPhone,
                onClick = openSetupTarget,
                actions = listOf(
                    WidgetActionSpec(
                        id = "setup",
                        label = if (german) "Einrichten" else "Set up",
                        isPrimary = false,
                    ),
                ),
                onAction = { openSetupTarget() },
                german = german,
            )
        }
    }
}
