// SPDX-License-Identifier: MIT
package app.flick.tv.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import de.faserf.hamqtt.AutomationConfirmationBroker
import de.faserf.hamqtt.AutomationRuntimeBridge
import de.faserf.notify.android.RichNotificationDispatcher
import de.faserf.notify.android.RichNotificationRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Handles action button taps, automation confirmation prompts, and `RemoteInput` inline replies
 * from Home Assistant & Automation notifications, routing them into [AutomationRuntimeBridge].
 */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == AutomationConfirmationBroker.ACTION_CONFIRM_RECEIVER) {
            val token = intent.getStringExtra(AutomationConfirmationBroker.EXTRA_TOKEN).orEmpty()
            val approved = intent.getBooleanExtra(AutomationConfirmationBroker.EXTRA_APPROVED, false)
            if (token.isNotBlank()) {
                val pending = goAsync()
                AutomationConfirmationBroker.resolveConfirmation(context, token, approved, receiverScope) {
                    runCatching { pending.finish() }
                }
            }
            return
        }
        val actionId = intent.getStringExtra(RichNotificationRequest.EXTRA_ACTION_ID).orEmpty()
        val payload = intent.getStringExtra(RichNotificationRequest.EXTRA_ACTION_PAYLOAD).orEmpty()
        val hasNotifId = intent.hasExtra(RichNotificationRequest.EXTRA_NOTIFICATION_ID)
        val notifId = if (hasNotifId) intent.getIntExtra(RichNotificationRequest.EXTRA_NOTIFICATION_ID, 0) else 0
        val tag = intent.getStringExtra(RichNotificationRequest.EXTRA_NOTIFICATION_TAG)
        val replyText = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(RichNotificationRequest.EXTRA_REPLY_KEY)
            ?.toString()
            .orEmpty()

        val eventKey = if (replyText.isNotBlank()) "reply:$actionId:$replyText" else "action:$actionId:$payload"
        val eyeCare = (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.eyeCare
        val handledWellbeing = actionId.startsWith("wb:") && (eyeCare?.handleWellbeingAction(actionId) == true)
        if (handledWellbeing) {
            if (hasNotifId) RichNotificationDispatcher.cancel(context, notifId, tag)
            eyeCare.cancelAllWellbeingNotifications()
            return
        }
        if (actionId == app.flick.tv.home.TransitLiveUpdateNotifier.ACTION_STOP_TRANSIT_LIVE) {
            app.flick.tv.home.TransitLiveUpdateStore.unpinAndDismiss(context)
            return
        }
        if (actionId == "auto:open_routines") {
            val open = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("faserf-app://routines")).apply {
                setPackage(context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            runCatching { context.startActivity(open) }
            if (hasNotifId) RichNotificationDispatcher.cancel(context, notifId, tag)
            return
        }
        if (actionId.startsWith("auto:disable:")) {
            val ruleId = actionId.removePrefix("auto:disable:").trim()
            if (ruleId.isNotBlank() && AutomationRuntimeBridge.setRuleEnabled(ruleId, false)) {
                val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
                val msg = if (isDe) "Routine deaktiviert" else "Routine disabled"
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(context.applicationContext, msg, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            if (hasNotifId) RichNotificationDispatcher.cancel(context, notifId, tag)
            return
        }
        if (actionId.equals("dismiss", ignoreCase = true) || actionId.equals("dismiss_ok", ignoreCase = true)) {
            if (hasNotifId) RichNotificationDispatcher.cancel(context, notifId, tag)
            eyeCare?.handleMindfulDismiss()
            return
        }
        if (actionId.isNotBlank()) {
            AutomationRuntimeBridge.dispatchNotificationActionButton(actionId)
            AutomationRuntimeBridge.dispatchCustomBroadcast("faserf.notify.$actionId")
            if (payload.startsWith("faserf://", true) ||
                payload.startsWith("faserf-app://", true) ||
                payload.startsWith("cevlon://", true) ||
                payload.startsWith("http://", true) ||
                payload.startsWith("https://", true)
            ) {
                val isHttp = payload.startsWith("http://", true) || payload.startsWith("https://", true)
                val open = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(payload)).apply {
                    if (!isHttp) setPackage(context.packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                runCatching { context.startActivity(open) }
            }
            if (replyText.isBlank() && hasNotifId) {
                RichNotificationDispatcher.cancel(context, notifId, tag)
            }
        }
        if (replyText.isNotBlank()) {
            AutomationRuntimeBridge.dispatchNotification(context.packageName, eventKey)
        }
    }

    companion object {
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
