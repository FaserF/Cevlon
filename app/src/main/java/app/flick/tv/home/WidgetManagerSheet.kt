// SPDX-License-Identifier: MIT
package app.flick.tv.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Per-widget visibility, pin, and size override manager dialog shared across TV & Phone.
 * Replaces nuclear "Reset all" as the only way to restore hidden widgets.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun WidgetManagerDialog(
    prefs: SmartWidgetPrefs,
    configuredIds: Set<SmartWidgetId>,
    german: Boolean,
    isPhone: Boolean,
    onUpdatePrefs: (SmartWidgetPrefs) -> Unit,
    onResetAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val sheetBody: @Composable () -> Unit = {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = cs.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (german) "Widgets verwalten" else "Manage Widgets",
                            color = cs.onSurface,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = if (german) "Einzeln ein-/ausblenden, anheften & Größe wählen" else "Toggle visibility, pin, or resize individually",
                            color = cs.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = if (german) "Schließen" else "Close",
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .focusable()
                            .clickable(onClick = onDismiss)
                            .padding(6.dp),
                    )
                }

                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(SmartWidgetId.entries, key = { it.name }) { id ->
                        val isVisible = id !in prefs.hiddenIds
                        val isPinned = id in prefs.pinnedIds
                        val isLive = id.isAlwaysAvailable() || id in configuredIds
                        val sizeMode = prefs.sizeOverrides[id] ?: SmartWidgetSizeOverride.AUTO

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(cs.surfaceContainer.copy(alpha = if (isVisible) 0.9f else 0.45f))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = widgetIconFor(id),
                                contentDescription = null,
                                tint = if (isVisible && isLive) cs.primary else cs.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = widgetFallbackTitle(id, german),
                                    color = cs.onSurface,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = when {
                                        !isVisible -> if (german) "Ausgeblendet" else "Hidden"
                                        isLive -> if (german) "Bereit" else "Ready"
                                        else -> if (german) "Verbinden in Einstellungen" else "Connect in Settings"
                                    },
                                    color = if (isLive && isVisible) FaserfDarkColors.Ok else cs.onSurfaceVariant,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                )
                            }
                            if (!isPhone && id != SmartWidgetId.AT_A_GLANCE) {
                                Text(
                                    text = when (sizeMode) {
                                        SmartWidgetSizeOverride.AUTO -> "Auto"
                                        SmartWidgetSizeOverride.COMPACT -> "1×"
                                        SmartWidgetSizeOverride.WIDE -> "2×"
                                    },
                                    color = cs.onSurface,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color.White.copy(alpha = 0.08f))
                                        .clickable {
                                            val next = when (sizeMode) {
                                                SmartWidgetSizeOverride.AUTO -> SmartWidgetSizeOverride.WIDE
                                                SmartWidgetSizeOverride.WIDE -> SmartWidgetSizeOverride.COMPACT
                                                SmartWidgetSizeOverride.COMPACT -> SmartWidgetSizeOverride.AUTO
                                            }
                                            val nextMap = prefs.sizeOverrides.toMutableMap()
                                            if (next == SmartWidgetSizeOverride.AUTO) nextMap.remove(id) else nextMap[id] = next
                                            onUpdatePrefs(prefs.copy(sizeOverrides = nextMap))
                                        }
                                        .padding(horizontal = 9.dp, vertical = 5.dp),
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.PushPin,
                                contentDescription = if (isPinned) "Unpin" else "Pin",
                                tint = if (isPinned) FaserfDarkColors.Warn else cs.onSurfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        val nextPins = if (isPinned) prefs.pinnedIds - id else prefs.pinnedIds + id
                                        onUpdatePrefs(prefs.copy(pinnedIds = nextPins))
                                    }
                                    .padding(6.dp),
                            )
                            Icon(
                                imageVector = if (isVisible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                                contentDescription = if (isVisible) "Hide" else "Show",
                                tint = if (isVisible) cs.primary else M3ExpressiveTokens.AccentDanger,
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .clickable {
                                        val nextHidden = if (isVisible) prefs.hiddenIds + id else prefs.hiddenIds - id
                                        onUpdatePrefs(prefs.copy(hiddenIds = nextHidden))
                                    }
                                    .padding(6.dp),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WidgetActionChip(
                        label = if (german) "Standard" else "Reset",
                        accent = M3ExpressiveTokens.OnSurfaceSubtle,
                        icon = Icons.Rounded.Refresh,
                        isPhone = isPhone,
                        onClick = onResetAll,
                    )
                    WidgetActionChip(
                        label = if (german) "Fertig" else "Done",
                        accent = FaserfDarkColors.Ok,
                        isPhone = isPhone,
                        onClick = onDismiss,
                    )
                }
            }
        }
    }
    if (isPhone) {
        androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = onDismiss,
            containerColor = cs.surfaceContainerLow,
        ) {
            sheetBody()
        }
    } else {
        Dialog(onDismissRequest = onDismiss) {
            sheetBody()
        }
    }
}
