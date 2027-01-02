// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dock
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import de.faserf.hamqtt.PhoneNotificationBadge

@Composable
internal fun PopupHeaderPill(
    title: String,
    pwaBadge: String?,
    isWorkProfile: Boolean,
    workProfileMode: PhoneWorkProfileMode,
    onClose: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    ExpressivePopupCard {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (isWorkProfile) {
                Text(
                    text = stringResource(
                        if (workProfileMode == PhoneWorkProfileMode.DUPLICATE) R.string.phone_popup_duplicate_badge
                        else R.string.phone_popup_work_badge,
                    ),
                    color = scheme.onTertiaryContainer,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(scheme.tertiaryContainer)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            pwaBadge?.let {
                Text(
                    text = it,
                    color = scheme.onSecondaryContainer,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(scheme.secondaryContainer)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClose),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(28.dp).clip(CircleShape).background(scheme.surfaceContainerHighest),
                ) {
                    Icon(Icons.Rounded.Close, "Close menu", tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
internal fun PopupNotificationCard(
    appName: String,
    badge: PhoneNotificationBadge,
    dragX: Float,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    ExpressivePopupCard(
        modifier = Modifier
            .graphicsLayer { translationX = dragX }
            .pointerInput(badge.key) { detectHorizontalDragGestures(onDragEnd = onDragEnd, onHorizontalDrag = { _, dx -> onDrag(dx) }) }
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(30.dp).clip(CircleShape).background(scheme.primaryContainer)) {
                Icon(Icons.Rounded.Notifications, null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(16.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(badge.title.ifBlank { appName }, color = scheme.onSurface, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (badge.text.isNotBlank()) Text(badge.text, color = scheme.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (badge.count > 1) {
                Text(
                    badge.count.toString(),
                    color = scheme.onPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.clip(CircleShape).background(scheme.primary).padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

internal fun suggestionIcon(item: PopupSmartSuggestion): ImageVector = when (item.kind) {
    PopupSuggestionActionKind.COMPANION_ACTION -> PhoneCompanionBridge.iconForKey(item.iconKey)
    PopupSuggestionActionKind.CHECK_PWA_UPDATE -> Icons.Rounded.Update
    PopupSuggestionActionKind.MANAGE_PWA -> Icons.Rounded.Tune
    PopupSuggestionActionKind.CLEAR_PWA_CACHE -> Icons.Rounded.CleaningServices
    PopupSuggestionActionKind.OPEN_MUSIC_HUB -> Icons.Rounded.MusicNote
    PopupSuggestionActionKind.OPEN_SMART_HOME -> Icons.Rounded.Home
    PopupSuggestionActionKind.OPEN_NOTIF_BLOCKER -> Icons.Rounded.Notifications
    PopupSuggestionActionKind.MUTE_APP_NOTIFS -> Icons.Rounded.NotificationsOff
    PopupSuggestionActionKind.PIN_DOCK -> Icons.Rounded.Dock
    PopupSuggestionActionKind.PIN_HOME -> Icons.Rounded.PushPin
}
