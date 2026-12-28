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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.home.widgetHealthAccent
import de.faserf.common.widgets.ResolvedWidgetVisualConfig
import de.faserf.common.widgets.WidgetSnapshot
import de.faserf.widgetui.FaserfUnifiedWidgetHeader
import de.faserf.widgetui.WidgetLayoutInfo

@Composable
internal fun HermesAiWidgetContent(
    tile: PhoneGridItem.SmartWidgetTile,
    snapshot: WidgetSnapshot?,
    visual: ResolvedWidgetVisualConfig,
    layout: WidgetLayoutInfo,
    german: Boolean,
    isResizing: Boolean,
    onAsk: () -> Unit,
    onOpenSmartHome: () -> Unit,
    onOpenFleet: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val accent = snapshot?.let { widgetHealthAccent(it.health) } ?: cs.tertiary
    val isNarrow = layout.isCompactWidth
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (visual.showHeader) {
            FaserfUnifiedWidgetHeader(
                title = tile.titleOverride.ifBlank { if (isNarrow) "Hermes" else "Hermes AI" },
                icon = Icons.Rounded.AutoAwesome,
                accent = accent,
                layout = layout,
                badge = snapshot?.badge?.takeIf(String::isNotBlank),
                badgeColor = accent,
            )
        }
        snapshot?.headline?.takeIf { it.isNotBlank() && tile.spanY >= 2 }?.let { snippet ->
            Text(snippet, color = cs.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
                .background(cs.tertiaryContainer.copy(alpha = 0.88f))
                .clickable(enabled = !isResizing) { onAsk() }
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = cs.onTertiaryContainer, modifier = Modifier.size(14.dp))
            Text(
                text = when {
                    isNarrow && german -> "Fragen"
                    isNarrow -> "Ask"
                    german -> "Hermes fragen…"
                    else -> "Ask Hermes…"
                },
                color = cs.onTertiaryContainer,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
        if (tile.spanX >= 3 || tile.spanY >= 2) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (german) "Routinen" else "Routines", color = cs.onSurfaceVariant, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(cs.surfaceContainerHighest).clickable(enabled = !isResizing) { onOpenSmartHome() }.padding(horizontal = 9.dp, vertical = 3.dp))
                Text(if (german) "Flotte" else "Fleet", color = cs.onSurfaceVariant, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(cs.surfaceContainerHighest).clickable(enabled = !isResizing) { onOpenFleet() }.padding(horizontal = 9.dp, vertical = 3.dp))
            }
        }
    }
}
