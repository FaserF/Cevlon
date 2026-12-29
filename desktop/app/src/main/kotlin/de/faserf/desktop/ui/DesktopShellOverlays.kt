// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopUiState
import de.faserf.desktop.state.dismissNotification
import de.faserf.desktop.state.resolveNotificationReflex
import de.faserf.desktop.state.resolveWellbeingKind
import de.faserf.desktop.state.restoreNotification
import de.faserf.desktop.state.resumeSnoozedTopic
import de.faserf.desktop.state.sendNotificationDraft
import de.faserf.desktop.state.toggleNotificationCenter

/** Hosts the slide-over Notification Center drawer and critical Wellbeing Escalation overlay. */
@Composable
internal fun DesktopNotificationOverlays(
    controller: DesktopAppController,
    state: DesktopUiState,
    modifier: Modifier = Modifier,
) {
    val activeEscalation by controller.wellbeing.activePrompt.collectAsState()
    val eyeCareState by controller.wellbeing.eyeCareTargetState.collectAsState()

    if (eyeCareState.active && eyeCareState.overlayArgb != 0) {
        // Non-interactive Compose circadian warmth/dim tint layer.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind { drawRect(Color(eyeCareState.overlayArgb)) },
        )
    }

    if (state.showNotificationCenter) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.35f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { controller.toggleNotificationCenter(false) },
                ),
            contentAlignment = Alignment.CenterEnd,
        ) {
            DesktopNotificationCenterDrawer(
                envelopes = state.notifications,
                snoozedTopics = state.snoozedTopics,
                onClose = { controller.toggleNotificationCenter(false) },
                onDismiss = controller::dismissNotification,
                onRestore = controller::restoreNotification,
                onResumeSnooze = controller::resumeSnoozedTopic,
                onApproveReflex = { id -> controller.resolveNotificationReflex(id, approved = true) },
                onDenyReflex = { id -> controller.resolveNotificationReflex(id, approved = false) },
                onSendDraft = controller::sendNotificationDraft,
                modifier = Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
            )
        }
    }

    activeEscalation?.let { env ->
        val kind = resolveWellbeingKind(env)
        DesktopEscalationOverlay(
            envelope = env,
            onAcknowledge = {
                if (kind != null) controller.wellbeing.acknowledge(kind)
                else controller.dismissNotification(env.effectiveId)
            },
            onSnooze = {
                if (kind != null) controller.wellbeing.snooze(kind)
                else controller.dismissNotification(env.effectiveId)
            },
        )
    }
}
