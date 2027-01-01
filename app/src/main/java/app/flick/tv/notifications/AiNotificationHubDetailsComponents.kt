// SPDX-License-Identifier: MIT
package app.flick.tv.notifications

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import app.flick.tv.phone.LauncherShapeTokens
import de.faserf.hamqtt.digest.CapturedNotificationItem
import de.faserf.notify.NotificationEnvelope
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun formatHubClockTime(timestampMs: Long, locale: Locale = Locale.ENGLISH): String {
    if (timestampMs <= 0L) return ""
    return runCatching {
        SimpleDateFormat("HH:mm", locale).format(Date(timestampMs))
    }.getOrDefault("")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UnifiedHubInboxCard(
    envelope: NotificationEnvelope,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onSnooze: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val accent = when {
        envelope.isUrgentOrCritical -> scheme.error
        envelope.topic.equals("updates", ignoreCase = true) -> scheme.tertiary
        envelope.topic.equals("smarthome", ignoreCase = true) -> scheme.primary
        else -> scheme.secondary
    }
    val icon = when {
        envelope.isUrgentOrCritical -> Icons.Rounded.WarningAmber
        envelope.topic.equals("updates", ignoreCase = true) -> Icons.Rounded.SystemUpdate
        envelope.topic.equals("smarthome", ignoreCase = true) -> Icons.Rounded.Home
        else -> Icons.Rounded.NotificationsActive
    }
    val config = LocalConfiguration.current
    val locale = config.locales.get(0) ?: Locale.ENGLISH
    val timeLabel = remember(envelope.timestampMs, locale) { formatHubClockTime(envelope.timestampMs, locale) }
    val badge = envelope.badge.ifBlank { envelope.topic.uppercase(Locale.ROOT) }
    val fullDetails = envelope.expandableDetails.trim().takeIf {
        it.isNotBlank() && !it.equals(envelope.message.trim(), ignoreCase = true)
    }

    Card(
        shape = LauncherShapeTokens.CardLarge,
        colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainer),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.42f)),
        modifier = Modifier.fillMaxWidth().focusable().clickable(onClick = onToggleExpand),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = accent,
                        )
                        if (envelope.occurrenceCount > 1) {
                            Text(
                                text = "×${envelope.occurrenceCount}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = accent,
                                modifier = Modifier
                                    .clip(LauncherShapeTokens.Pill)
                                    .background(accent.copy(alpha = 0.14f))
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                        if (timeLabel.isNotBlank()) {
                            Text(
                                text = timeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                    Text(
                        text = envelope.title.ifBlank { badge },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                        maxLines = if (expanded) 3 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant,
                )
            }
            if (envelope.message.isNotBlank()) {
                Text(
                    text = envelope.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = if (expanded) TextOverflow.Clip else TextOverflow.Ellipsis,
                )
            }
            if (expanded && fullDetails != null) {
                Text(
                    text = fullDetails,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(LauncherShapeTokens.Group)
                        .background(scheme.surfaceContainerLow)
                        .padding(10.dp),
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (envelope.url.isNotBlank()) {
                    OutlinedButton(shape = LauncherShapeTokens.Pill, onClick = { onOpenUrl(envelope.url) }) {
                        Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" ${stringResource(R.string.ai_notif_open_action)}")
                    }
                }
                if (envelope.allowSnooze) {
                    TextButton(onClick = onSnooze) {
                        Icon(Icons.Rounded.Schedule, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" ${stringResource(R.string.ai_notif_snooze_2h)}")
                    }
                }
                TextButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(" ${stringResource(R.string.ai_notif_dismiss_action)}", color = scheme.error)
                }
            }
        }
    }
}

@Composable
internal fun SubNotificationItemRow(
    item: CapturedNotificationItem,
    canReply: Boolean,
    onSendReply: (String) -> Boolean,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var replyOpen by remember(item.id) { mutableStateOf(false) }
    var replyText by remember(item.id) { mutableStateOf("") }
    val config = LocalConfiguration.current
    val locale = config.locales.get(0) ?: Locale.ENGLISH
    val timeLabel = remember(item.timestampMs, locale) { formatHubClockTime(item.timestampMs, locale) }
    val header = item.conversationTitle.ifBlank { item.title.ifBlank { item.sender.ifBlank { item.appLabel } } }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(LauncherShapeTokens.Group)
            .background(scheme.surfaceContainerHigh)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = header,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (item.activeInShade) {
                SmallStatusPill(text = stringResource(R.string.ai_notif_badge_live), color = Color(0xFF10B981))
            }
            if (item.heldByFocus) {
                SmallStatusPill(text = stringResource(R.string.ai_notif_badge_focus), color = Color(0xFFF59E0B))
            }
            if (timeLabel.isNotBlank()) {
                Text(timeLabel, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.ai_notif_dismiss_action), tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            }
        }
        if (item.subText.isNotBlank()) {
            Text(item.subText, style = MaterialTheme.typography.labelSmall, color = scheme.primary)
        }
        if (item.detailLines.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                item.detailLines.forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurface,
                    )
                }
            }
        } else if (item.text.isNotBlank() && !item.text.equals(header, ignoreCase = true)) {
            Text(
                text = item.text,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurface,
            )
        }
        if (canReply) {
            if (!replyOpen) {
                TextButton(onClick = { replyOpen = true }) {
                    Icon(Icons.AutoMirrored.Rounded.Reply, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(" ${stringResource(R.string.ai_notif_inline_reply)}")
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedTextField(
                        value = replyText,
                        onValueChange = { replyText = it },
                        placeholder = { Text(stringResource(R.string.ai_notif_reply_hint)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        enabled = replyText.isNotBlank(),
                        onClick = {
                            if (onSendReply(replyText.trim())) {
                                replyText = ""
                                replyOpen = false
                            }
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = stringResource(R.string.ai_notif_send_reply), tint = scheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallStatusPill(text: String, color: Color) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = color,
        modifier = Modifier
            .clip(LauncherShapeTokens.Pill)
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}
