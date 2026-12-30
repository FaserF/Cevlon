// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import de.faserf.automation.ActionStepResult
import de.faserf.hamqtt.dnd.CevlonDndCoordinator
import java.util.Locale

/**
 * Applies Android ringer modes while preventing Android's implicit coupling between
 * `RINGER_MODE_SILENT` and OS Do Not Disturb (`INTERRUPTION_FILTER_PRIORITY`) from leaving
 * daytime Home mode stuck in DND or echoing a bogus manual override into [CevlonDndCoordinator].
 */
internal object SilentRingerHelper {

    fun shouldClearImplicitDnd(
        targetMode: Int,
        wasOsDndActive: Boolean,
        dndScheduledActive: Boolean,
    ): Boolean = targetMode == AudioManager.RINGER_MODE_SILENT && !wasOsDndActive && !dndScheduledActive

    fun parseRingerMode(raw: String): Int = when (raw.trim().lowercase(Locale.ROOT)) {
        "silent" -> AudioManager.RINGER_MODE_SILENT
        "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
        else -> AudioManager.RINGER_MODE_NORMAL
    }

    fun isOsDndActive(filter: Int): Boolean =
        filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
            filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN

    fun applyRingerMode(
        ctx: Context,
        modeRaw: String,
        dndScheduledActive: Boolean = CevlonDndCoordinator.status.value.scheduleActive,
        suppressOsDndEcho: () -> Unit = { CevlonDndCoordinator.suppressOsEcho() },
    ): ActionStepResult = runCatching {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val target = parseRingerMode(modeRaw)
        if (target == AudioManager.RINGER_MODE_SILENT && !nm.isNotificationPolicyAccessGranted) {
            return ActionStepResult("ring_mode", false, "DND policy access required")
        }
        val wasOsDndActive = isOsDndActive(nm.currentInterruptionFilter)
        suppressOsDndEcho()
        am.ringerMode = target

        if (shouldClearImplicitDnd(target, wasOsDndActive, dndScheduledActive) &&
            nm.isNotificationPolicyAccessGranted
        ) {
            suppressOsDndEcho()
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            if (am.ringerMode != AudioManager.RINGER_MODE_SILENT) {
                runCatching { am.setStreamVolume(AudioManager.STREAM_RING, 0, 0) }
                runCatching { am.setStreamVolume(AudioManager.STREAM_NOTIFICATION, 0, 0) }
            }
        }
        ActionStepResult("ring_mode", true, modeRaw.trim().lowercase(Locale.ROOT))
    }.getOrElse { err ->
        ActionStepResult("ring_mode", false, err.message.orEmpty())
    }
}
