// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.faserf.designsystem.components.faserfBlockUnderlyingTouches
import de.faserf.cast.handoff.LiveActivityFreshnessPolicy
import de.faserf.cast.handoff.LiveActivityRecord
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.hamqtt.LauncherNotificationListenerService
import kotlinx.coroutines.launch

private val GENERIC_SELF_DEVICE_NAMES = setOf("device", "android", "local", "phone", "mobile")

/**
 * Pure filter dropping stale, blank, and self-echoed local playback activities
 * so the Continuity Dock never duplicates the device's own currently playing track.
 */
internal fun filterRemoteContinuityActivities(
    activities: List<LiveActivityRecord>,
    localDeviceId: String,
    localDeviceName: String,
    localActiveMediaTitle: String = "",
    nowMs: Long = System.currentTimeMillis(),
): List<LiveActivityRecord> {
    val normLocalTitle = localActiveMediaTitle.trim().lowercase()
    return activities.filter { act ->
        val title = act.title.trim()
        if (title.isBlank() || title == "-") return@filter false
        val devName = act.deviceName.trim()
        val isSelfId = localDeviceId.isNotBlank() && act.deviceId == localDeviceId
        val isSelfName = localDeviceName.isNotBlank() && devName.equals(localDeviceName, ignoreCase = true)
        val isGenericSelfEcho = normLocalTitle.isNotBlank() &&
            devName.lowercase() in GENERIC_SELF_DEVICE_NAMES &&
            title.lowercase() == normLocalTitle
        if (isSelfId || isSelfName || isGenericSelfEcho) return@filter false
        LiveActivityFreshnessPolicy.isFreshRemoteSession(act.isPlaying, null, act.updatedAtMs, nowMs)
    }
}

/**
 * Compact Live Continuity Dock & Live Activities strip across Phone & Android TV.
 * - Filters stale/self-echoed entries.
 * - Dismissible on BOTH Phone & TV until a new remote item appears.
 * - NFC Tag Writer lives inside [UniversalHandoffSheetHost] (no permanent bottom pill clutter).
 */
@Composable
fun ContinuityDockStrip(
    coordinator: UniversalHandoffCoordinator,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isTv = remember(context) {
        val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }
    val liveActivities by coordinator.liveActivities.collectAsState()
    val continuity by coordinator.continuityEntries.collectAsState()
    val together by coordinator.togetherRoom.collectAsState()
    val clipboardHistory by coordinator.clipboardHistory.collectAsState()
    val syncEnabled by coordinator.clipboardService.syncEnabled.collectAsState()
    val systemMedia by LauncherNotificationListenerService.media.collectAsState()
    var showClipboard by remember { mutableStateOf(false) }
    var dismissedSignature by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val localId = coordinator.localDeviceId
    val localName = coordinator.localDeviceName
    val localTitle = systemMedia.title
    val validLive = remember(liveActivities, localId, localName, localTitle) {
        filterRemoteContinuityActivities(liveActivities, localId, localName, localTitle)
    }
    val validContinuity = remember(continuity, localId, localName) {
        continuity.filter { entry ->
            val t = entry.title.trim()
            val isSelf = (localId.isNotBlank() && entry.deviceId == localId) ||
                (localName.isNotBlank() && entry.deviceName.equals(localName, ignoreCase = true))
            !isSelf && t.isNotBlank() && t != "-"
        }
    }
    val signature = remember(together?.roomId, validLive, validContinuity, clipboardHistory.size, isTv) {
        buildString {
            append(together?.roomId.orEmpty()).append('|')
            validLive.take(3).forEach { append(it.deviceId).append(':').append(it.title).append(',') }
            if (!isTv) {
                append('|')
                validContinuity.take(3).forEach { append(it.deviceId).append(':').append(it.title).append(',') }
                append('|').append(clipboardHistory.size)
            }
        }
    }
    val hasContent = if (isTv) {
        together != null || validLive.isNotEmpty()
    } else {
        together != null || validLive.isNotEmpty() || validContinuity.isNotEmpty() || clipboardHistory.isNotEmpty()
    }
    val visible = hasContent && dismissedSignature != signature

    AnimatedVisibility(visible = visible, modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            together?.let { room ->
                DockChip(
                    icon = Icons.Rounded.Groups,
                    label = "Together · ${room.title.ifBlank { room.roomId }}",
                    accent = Color(0xFFA78BFA),
                    onClick = { coordinator.requestPull(room.hostDeviceId) },
                )
            }
            validLive.take(3).forEach { act ->
                DockChip(
                    icon = Icons.Rounded.PlayArrow,
                    label = "${act.deviceName}: ${act.title}",
                    accent = FaserfDarkColors.Ok,
                    onClick = { if (act.canPull) coordinator.requestPull(act.deviceId) },
                )
            }
            if (!isTv) {
                validContinuity.take(3).forEach { entry ->
                    DockChip(
                        icon = Icons.Rounded.Devices,
                        label = "${entry.deviceName} · ${entry.title}",
                        accent = M3ExpressiveTokens.AccentPrimary,
                        onClick = { coordinator.requestPull(entry.deviceId) },
                    )
                }
                if (clipboardHistory.isNotEmpty()) {
                    DockChip(
                        icon = Icons.Rounded.ContentPaste,
                        label = "Clipboard (${clipboardHistory.size})",
                        accent = FaserfDarkColors.Warn,
                        onClick = { showClipboard = true },
                    )
                }
            }
            // Universal dismiss chip on BOTH Phone and TV.
            DockChip(
                icon = Icons.Rounded.Close,
                label = "Dismiss",
                accent = Color(0xFF94A3B8),
                onClick = { dismissedSignature = signature },
            )
        }
    }

    if (showClipboard) {
        Dialog(
            onDismissRequest = { showClipboard = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xB3020617))
                    .faserfBlockUnderlyingTouches()
                    .clickable { showClipboard = false },
                contentAlignment = Alignment.Center,
            ) {
                Box(modifier = Modifier.faserfBlockUnderlyingTouches()) {
                    ClipboardHistoryDrawer(
                        entries = clipboardHistory,
                        syncEnabled = syncEnabled,
                        onToggleSync = coordinator.clipboardService::setEnabled,
                        onCopy = {
                            coordinator.clipboardService.copyToLocal(it)
                            showClipboard = false
                        },
                        onDelete = { id -> scope.launch { coordinator.clipboardService.deleteEntry(id) } },
                        onDismiss = { showClipboard = false },
                    )
                }
            }
        }
    }
}

/** Single-line shell attachment bundling Remote Bar, Continuity Dock, and Universal Handoff Sheet. */
@Composable
fun HandoffOverlayCluster(
    coordinator: UniversalHandoffCoordinator,
    onOpenVirtualApp: (VirtualAppSyncBanner) -> Unit = {},
    onResultMessage: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    bottomClearance: Dp = 0.dp,
    hideDockStrip: Boolean = false,
) {
    Box(modifier = modifier.fillMaxSize()) {
        if (!hideDockStrip) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = bottomClearance + 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ContinuityDockStrip(coordinator = coordinator)
                ActiveHandoffRemoteBar(coordinator = coordinator, onOpenVirtualApp = onOpenVirtualApp)
            }
        }
        UniversalHandoffSheetHost(coordinator = coordinator, onResultMessage = onResultMessage)
    }
}

@Composable
private fun DockChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = Modifier.onFocusChanged { focused = it.isFocused },
        shape = RoundedCornerShape(999.dp),
        color = if (focused) accent.copy(alpha = 0.28f) else Color(0xD90F172A),
        border = BorderStroke(if (focused) 2.dp else 1.dp, if (focused) Color.White else accent.copy(alpha = 0.4f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
            Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
