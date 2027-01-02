// SPDX-License-Identifier: MIT
package app.flick.tv.notifications

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import app.flick.tv.phone.LauncherShapeTokens
import app.flick.tv.phone.ai.AiProvenanceBadge
import de.faserf.hamqtt.digest.AppShadeMode
import de.faserf.hamqtt.digest.CapturedNotificationItem
import de.faserf.hamqtt.digest.DigestClusterSummary
import de.faserf.hamqtt.digest.NotificationDigestCategory
import de.faserf.hamqtt.digest.NotificationDigestConfig
import de.faserf.pixelai.AiExecutionTier

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DigestSummaryHeroCard(
    summaryText: String,
    aiTier: AiExecutionTier,
    totalCount: Int,
    onMarkRead: () -> Unit,
    onClearAll: () -> Unit,
    onOpenBlocker: (() -> Unit)?,
) {
    val scheme = MaterialTheme.colorScheme
    Card(
        shape = LauncherShapeTokens.CardLarge,
        colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.28f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.ai_notif_summary_hero_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                AiProvenanceBadge(aiTier)
            }
            if (summaryText.isNotBlank()) {
                Text(text = summaryText, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (totalCount > 0) {
                    OutlinedButton(shape = LauncherShapeTokens.Pill, onClick = onMarkRead) {
                        Icon(Icons.Rounded.DoneAll, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" ${stringResource(R.string.ai_notif_mark_read)}")
                    }
                    OutlinedButton(shape = LauncherShapeTokens.Pill, onClick = onClearAll) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" ${stringResource(R.string.ai_notif_clear_all)}")
                    }
                }
                if (onOpenBlocker != null) {
                    OutlinedButton(shape = LauncherShapeTokens.Pill, onClick = onOpenBlocker) {
                        Icon(Icons.Rounded.NotificationsOff, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" ${stringResource(R.string.notif_blocker_title)}")
                    }
                }
            }
        }
    }
}

@Composable
internal fun ConditionalSnapchatCard(
    directCount: Int,
    noiseCount: Int,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Card(
        shape = LauncherShapeTokens.CardLarge,
        colors = CardDefaults.cardColors(containerColor = scheme.tertiaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.ai_notif_snapchat_title),
                    color = scheme.onTertiaryContainer,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = enabled, onCheckedChange = onToggle)
            }
            Text(
                text = stringResource(R.string.ai_notif_snapchat_stats, directCount, noiseCount),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onTertiaryContainer,
            )
        }
    }
}

@Composable
internal fun DigestClusterCard(
    cluster: DigestClusterSummary,
    clusterItems: List<CapturedNotificationItem> = emptyList(),
    replyableKeys: Set<String> = emptySet(),
    mode: AppShadeMode,
    isVip: Boolean,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onCycleMode: (AppShadeMode) -> Unit,
    onToggleVip: () -> Unit,
    onToggleMute: () -> Unit,
    onOpenApp: () -> Unit,
    onClear: () -> Unit,
    onDismissItem: (CapturedNotificationItem) -> Unit = {},
    onSendInlineReply: (key: String, text: String) -> Boolean = { _, _ -> false },
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val accentColor = when (cluster.category) {
        NotificationDigestCategory.PRIORITY_VIP -> Color(0xFFF97316)
        NotificationDigestCategory.MESSAGING -> scheme.primary
        NotificationDigestCategory.SOCIAL_NOISE -> scheme.tertiary
        NotificationDigestCategory.PROMO_SHOPPING_NEWS -> scheme.secondary
        NotificationDigestCategory.SYSTEM_OTHER -> scheme.outline
    }
    val bodyText = cluster.previewBody.ifBlank { cluster.summaryText }.trim()
    val isMutedToHub = mode == AppShadeMode.SILENT_HUB_ONLY
    Card(
        shape = LauncherShapeTokens.CardLarge,
        colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth().focusable().clickable(onClick = onToggleExpand),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = cluster.appLabel,
                    color = scheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val liveInShadeCount = clusterItems.count { it.activeInShade }
                if (liveInShadeCount > 0) {
                    Text(
                        text = stringResource(R.string.ai_notif_badge_live) + if (liveInShadeCount > 1) " $liveInShadeCount" else "",
                        color = Color(0xFF10B981),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(LauncherShapeTokens.Pill)
                            .background(Color(0xFF10B981).copy(alpha = 0.14f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (cluster.itemCount > 1) {
                    Text(
                        text = "×${cluster.itemCount}",
                        color = accentColor,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(LauncherShapeTokens.Pill)
                            .background(accentColor.copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant,
                )
            }
            if (bodyText.isNotBlank() && !bodyText.equals(cluster.appLabel, ignoreCase = true)) {
                Text(
                    text = bodyText,
                    color = scheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = if (expanded) 6 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (expanded) {
                if (clusterItems.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        clusterItems.sortedByDescending { it.timestampMs }.forEach { subItem ->
                            SubNotificationItemRow(
                                item = subItem,
                                canReply = subItem.key in replyableKeys,
                                onSendReply = { text -> onSendInlineReply(subItem.key, text) },
                                onDismiss = { onDismissItem(subItem) },
                            )
                        }
                    }
                } else if (cluster.previewLines.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        cluster.previewLines.forEach { line ->
                            Text(
                                text = "• $line",
                                color = scheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AssistChip(
                    onClick = {
                        val next = when (mode) {
                            AppShadeMode.PASSIVE_MIRROR -> AppShadeMode.REPLACE_WITH_DIGEST
                            AppShadeMode.REPLACE_WITH_DIGEST -> AppShadeMode.SILENT_HUB_ONLY
                            AppShadeMode.SILENT_HUB_ONLY -> AppShadeMode.PASSIVE_MIRROR
                        }
                        onCycleMode(next)
                    },
                    label = { Text(modeLabel(context, mode), maxLines = 1) },
                )
                IconButton(onClick = onToggleVip, modifier = Modifier.focusable()) {
                    Icon(
                        imageVector = if (isVip) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                        contentDescription = stringResource(if (isVip) R.string.ai_notif_remove_vip else R.string.ai_notif_mark_vip),
                        tint = if (isVip) Color(0xFFF59E0B) else scheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onToggleMute, modifier = Modifier.focusable()) {
                    Icon(
                        imageVector = if (isMutedToHub) Icons.Rounded.NotificationsOff else Icons.Rounded.NotificationsActive,
                        contentDescription = stringResource(if (isMutedToHub) R.string.ai_notif_unmute_app else R.string.ai_notif_mute_app),
                        tint = if (isMutedToHub) scheme.error else scheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onOpenApp, modifier = Modifier.focusable()) {
                    Icon(Icons.Rounded.OpenInNew, contentDescription = stringResource(R.string.ai_notif_open_app), tint = scheme.primary)
                }
                TextButton(onClick = onClear, modifier = Modifier.focusable()) {
                    Text(stringResource(R.string.notif_blocker_clear_history), color = scheme.error)
                }
            }
        }
    }
}

@Composable
internal fun AiDigestSettingsDialog(
    config: NotificationDigestConfig,
    onUpdate: ((NotificationDigestConfig) -> NotificationDigestConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ai_notif_settings)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingsToggleRow(
                    label = stringResource(R.string.ai_notif_master_toggle),
                    checked = config.masterEnabled,
                    onCheckedChange = { checked -> onUpdate { it.copy(masterEnabled = checked) } },
                )
                SettingsToggleRow(
                    label = stringResource(R.string.ai_notif_snapchat_title),
                    checked = config.snapchatSmartModeEnabled,
                    onCheckedChange = { checked -> onUpdate { it.copy(snapchatSmartModeEnabled = checked) } },
                )
                SettingsToggleRow(
                    label = stringResource(R.string.ai_notif_on_device_ai_toggle),
                    checked = config.aiEnabled,
                    onCheckedChange = { checked -> onUpdate { it.copy(aiEnabled = checked) } },
                )
                SettingsToggleRow(
                    label = stringResource(R.string.ai_notif_keep_shade_focus),
                    checked = !config.cancelShadeDuringFocus,
                    onCheckedChange = { keep -> onUpdate { it.copy(cancelShadeDuringFocus = !keep) } },
                )
                Text(
                    text = stringResource(R.string.ai_notif_privacy_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.ai_notif_ok)) }
        },
    )
}

@Composable
private fun SettingsToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

internal fun modeLabel(context: Context, mode: AppShadeMode): String = when (mode) {
    AppShadeMode.PASSIVE_MIRROR -> context.getString(R.string.ai_notif_mode_mirror)
    AppShadeMode.REPLACE_WITH_DIGEST -> context.getString(R.string.ai_notif_mode_replace)
    AppShadeMode.SILENT_HUB_ONLY -> context.getString(R.string.ai_notif_mode_hub_only)
}

internal fun openPackage(context: Context, packageName: String) {
    val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
