// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.eyecare

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotificationSurfacePlatform
import de.faserf.notify.NotificationSurfacePolicy
import de.faserf.notify.android.Android18StyleBuilder
import de.faserf.notify.android.GoogleTv16OverlayViews
import de.faserf.notify.android.OverlayCallbacks
import de.faserf.notify.android.RichNotificationDispatcher
import de.faserf.notify.android.UnifiedOverlayRenderer
import de.faserf.notify.snooze.SnoozePreset
import de.faserf.notify.wellbeing.WellbeingKind
import de.faserf.notify.wellbeing.WellbeingReminderEngine

/**
 * Presents Google TV 16 / Android 16 Pixel break notifications without tearing down
 * an already-visible overlay (preventing video stream flashes) and routes `Done` /
 * `5 min` / Hold-to-Dismiss callbacks back to the coordinator.
 */
internal class EyeCareBreakOverlayPresenter(
    private val appContext: Context,
    private val windowManager: WindowManager,
    private val isTvProvider: () -> Boolean,
    private val onAcknowledge: (NotificationEnvelope, WellbeingKind?, Boolean, Int) -> Unit,
    private val onSnoozeTopic: (NotificationEnvelope, SnoozePreset) -> Unit,
    private val onQuickDismissInsight: (NotificationEnvelope) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeView: View? = null
    private var activeEnvelopeId: String? = null
    private var activeEnvelope: NotificationEnvelope? = null
    private var autoDismiss: Runnable? = null

    val hasActiveOverlay: Boolean get() = activeView != null

    fun show(envelope: NotificationEnvelope) {
        val isTv = isTvProvider()
        val envId = envelope.effectiveId
        if (!shouldUseCustomOverlay(isTv)) {
            runCatching {
                val isWellbeing = isWellbeingEnvelope(envelope)
                val notifId = if (isWellbeing) WellbeingReminderEngine.UNIFIED_NOTIFICATION_ID else (envelope.effectiveId.hashCode() and 0x7FFF_FFFF)
                val replaceTag = if (isWellbeing) WellbeingReminderEngine.UNIFIED_REPLACE_TAG else envelope.replaceTag
                val baseReq = RichNotificationDispatcher.toRequest(
                    envelope.copy(replaceTag = replaceTag),
                    notificationId = notifId,
                    actionReceiverPackage = appContext.packageName,
                )
                val isGerman = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
                val cleaned = if (isWellbeing) {
                    val safeGroup = baseReq.groupKey?.takeIf(String::isNotBlank) ?: "wellbeing"
                    val safeSummaryTitle = baseReq.groupSummaryTitle.ifBlank {
                        if (isGerman) "Wohlbefinden" else "Wellbeing"
                    }
                    val normalized = baseReq.copy(
                        groupKey = safeGroup,
                        groupSummaryTitle = safeSummaryTitle,
                    )
                    if (!normalized.ongoing) {
                        normalized.copy(promotedShortText = "", progress = null, progressIndeterminate = false)
                    } else {
                        normalized
                    }
                } else {
                    baseReq
                }
                RichNotificationDispatcher.publish(appContext, cleaned)
            }
            return
        }
        if (!Settings.canDrawOverlays(appContext)) return
        mainHandler.post {
            if (activeView != null && activeEnvelopeId == envId) return@post
            dismiss(immediate = true, cancelNotification = false)
            val kindFor: (NotificationEnvelope) -> WellbeingKind? = { env ->
                if (env.id.startsWith("wellbeing_")) {
                    WellbeingKind.fromWire(env.id.removePrefix("wellbeing_"))
                } else {
                    null
                }
            }
            val holdCooldownFor: (NotificationEnvelope) -> Int = { env ->
                if ((env.escalation?.holdToDismissMs ?: 0L) > 0L) HOLD_DISMISS_MIN_COOLDOWN_MIN else 0
            }
            val callbacks = OverlayCallbacks(
                onAction = { env, action ->
                    val parsed = WellbeingReminderEngine.parseAction(action.id)
                    cancelSystemNotification(env)
                    if (parsed != null) {
                        val isSnooze = parsed.first == "snooze"
                        dismiss(cancelNotification = false)
                        onAcknowledge(env, parsed.second, isSnooze, if (isSnooze) 0 else holdCooldownFor(env))
                    } else {
                        val isSnooze = action.semanticAction.equals("snooze", ignoreCase = true)
                        dismiss(cancelNotification = false)
                        onAcknowledge(env, kindFor(env), isSnooze, if (isSnooze) 0 else holdCooldownFor(env))
                    }
                    onQuickDismissInsight(env)
                },
                onDismiss = { env ->
                    cancelSystemNotification(env)
                    dismiss(cancelNotification = false)
                    onAcknowledge(env, kindFor(env), false, holdCooldownFor(env))
                },
                onSnooze = { env, preset ->
                    cancelSystemNotification(env)
                    dismiss(cancelNotification = false)
                    onAcknowledge(env, kindFor(env), true, 0)
                    onSnoozeTopic(env, preset)
                },
            )
            val suppressFocus = de.faserf.hamqtt.LauncherAccessibilityService.isInputFocused
            val model = UnifiedOverlayRenderer.buildModel(envelope).copy(suppressFocusSteal = suppressFocus)
            val view = UnifiedOverlayRenderer.buildView(appContext, envelope, callbacks)
            val params = UnifiedOverlayRenderer.createWindowLayoutParams(appContext, model)
            runCatching {
                windowManager.addView(view, params)
                activeView = view
                activeEnvelopeId = envId
                activeEnvelope = envelope
                GoogleTv16OverlayViews.animateEnter(view, isPhone = !isTv)
                val auto = Runnable { dismiss(cancelNotification = false) }
                autoDismiss = auto
                mainHandler.postDelayed(auto, model.durationMs)
            }
        }
    }

    fun dismiss(immediate: Boolean = false, cancelNotification: Boolean = false) {
        autoDismiss?.let { mainHandler.removeCallbacks(it) }
        autoDismiss = null
        val env = activeEnvelope
        if (cancelNotification && env != null) cancelSystemNotification(env)
        val v = activeView ?: return
        activeView = null
        activeEnvelopeId = null
        activeEnvelope = null
        if (immediate) {
            runCatching { windowManager.removeViewImmediate(v) }
        } else {
            GoogleTv16OverlayViews.animateExit(v, isPhone = !isTvProvider()) {
                runCatching { windowManager.removeViewImmediate(v) }
            }
        }
    }

    fun cancelAllWellbeingNotifications() {
        runCatching {
            RichNotificationDispatcher.cancel(
                appContext,
                WellbeingReminderEngine.UNIFIED_NOTIFICATION_ID,
                WellbeingReminderEngine.UNIFIED_REPLACE_TAG,
            )
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
            if (nm != null) {
                for (sbn in nm.activeNotifications) {
                    val t = sbn.tag.orEmpty()
                    if (t == WellbeingReminderEngine.UNIFIED_REPLACE_TAG ||
                        t == "eye_care_break" ||
                        t.startsWith("wellbeing_")
                    ) {
                        RichNotificationDispatcher.cancel(appContext, sbn.id, sbn.tag)
                    }
                }
            }
            de.faserf.notify.android.Android18StyleBuilder.cancelGroupSummaryIfOrphaned(appContext, "wellbeing")
        }
    }

    private fun cancelSystemNotification(envelope: NotificationEnvelope) {
        if (isWellbeingEnvelope(envelope)) {
            cancelAllWellbeingNotifications()
            return
        }
        runCatching {
            RichNotificationDispatcher.cancel(
                appContext,
                envelope.effectiveId.hashCode() and 0x7FFF_FFFF,
                envelope.replaceTag.ifBlank { null },
            )
        }
    }

    private fun isWellbeingEnvelope(envelope: NotificationEnvelope): Boolean =
        envelope.id.startsWith("wellbeing_") ||
            envelope.id.startsWith("eye_care") ||
            envelope.replaceTag == WellbeingReminderEngine.UNIFIED_REPLACE_TAG ||
            envelope.replaceTag == "eye_care_break"

    companion object {
        const val HOLD_DISMISS_MIN_COOLDOWN_MIN = 30

        /** Both Phone and TV use the unified native notification style for wellbeing breaks. */
        fun shouldUseCustomOverlay(isTv: Boolean): Boolean = false
    }
}
