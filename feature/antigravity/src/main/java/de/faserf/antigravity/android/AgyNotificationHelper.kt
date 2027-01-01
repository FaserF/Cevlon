// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.android

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import de.faserf.agy.model.AgyChatSession
import de.faserf.common.FaserfLogger

/**
 * Android Phone notification helper with `RemoteInput` inline reply, quick-answer option buttons,
 * API 33 `POST_NOTIFICATIONS` guard, and cross-device cancellation on `session_resolved`.
 */
object AgyNotificationHelper {
    const val CHANNEL_ID = de.faserf.notify.android.FaserfNotificationChannelRegistry.CH_COMMS_URGENT
    const val KEY_TEXT_REPLY = "agy_key_text_reply"
    const val ACTION_REPLY = "de.faserf.antigravity.ACTION_REPLY"
    const val ACTION_OPTION = "de.faserf.antigravity.ACTION_OPTION"
    const val ACTION_APPROVE = "de.faserf.antigravity.ACTION_APPROVE"
    const val EXTRA_SESSION_ID = "session_id"
    const val EXTRA_ENTRY_ID = "entry_id"
    const val EXTRA_OPTION_INDEX = "option_index"
    const val EXTRA_OPTION_LABEL = "option_label"
    const val EXTRA_APPROVE = "approve"

    @Volatile
    var onActionCallback: ((sessionId: String, entryId: String, text: String?, optionIndex: Int?, approve: Boolean?) -> Unit)? = null

    fun bindCallback(callback: (sessionId: String, entryId: String, text: String?, optionIndex: Int?, approve: Boolean?) -> Unit) {
        onActionCallback = callback
    }

    fun ensureChannel(context: Context) {
        val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
        de.faserf.notify.android.FaserfNotificationChannelRegistry.ensureChannel(context, CHANNEL_ID, isGerman = isDe)
    }

    fun showSessionAttention(context: Context, session: AgyChatSession) {
        if (session.muted || !session.triageState.needsAttention) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannel(context)
        val body = session.pendingQuestion?.prompt?.ifBlank { session.summary1l } ?: session.summary1l
        val title = listOf(session.nodeName, session.title).filter { it.isNotBlank() }.joinToString(" · ")
            .ifBlank { "Antigravity Agent" }

        val replyRemote = RemoteInput.Builder(KEY_TEXT_REPLY)
            .setLabel("Reply")
            .setChoices(arrayOf("Proceed", "Stop", "Explain"))
            .build()
        val replyIntent = Intent(context, AgyNotificationActionReceiver::class.java).apply {
            action = ACTION_REPLY
            putExtra(EXTRA_SESSION_ID, session.id)
            putExtra(EXTRA_ENTRY_ID, session.nodeEntryId)
        }
        val replyPi = PendingIntent.getBroadcast(
            context,
            session.id.hashCode(),
            replyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            "Reply",
            replyPi,
        ).addRemoteInput(replyRemote).build()

        val openIntent = Intent(
            Intent.ACTION_VIEW,
            android.net.Uri.parse("faserf-app://agents?entry_id=${android.net.Uri.encode(session.nodeEntryId)}&session_id=${android.net.Uri.encode(session.id)}"),
        ).apply {
            setPackage(context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openPi = PendingIntent.getActivity(
            context,
            session.id.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(
                context.resources.getIdentifier("ic_stat_agent", "drawable", context.packageName)
                    .takeIf { it != 0 } ?: android.R.drawable.stat_notify_chat,
            )
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openPi)
            .setAutoCancel(true)
            .addAction(replyAction)

        val q = session.pendingQuestion
        if (q?.kind == "plan_approval" || q?.kind == "permission") {
            for ((idx, label, ok) in listOf(Triple(1, "Approve", true), Triple(2, "Reject", false))) {
                val intent = Intent(context, AgyNotificationActionReceiver::class.java).apply {
                    action = ACTION_APPROVE
                    putExtra(EXTRA_SESSION_ID, session.id)
                    putExtra(EXTRA_ENTRY_ID, session.nodeEntryId)
                    putExtra(EXTRA_APPROVE, ok)
                }
                val pi = PendingIntent.getBroadcast(
                    context,
                    session.id.hashCode() + idx,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                builder.addAction(0, label, pi)
            }
        } else {
            q?.options?.take(2)?.forEachIndexed { i, opt ->
                val intent = Intent(context, AgyNotificationActionReceiver::class.java).apply {
                    action = ACTION_OPTION
                    putExtra(EXTRA_SESSION_ID, session.id)
                    putExtra(EXTRA_ENTRY_ID, session.nodeEntryId)
                    putExtra(EXTRA_OPTION_INDEX, opt.index)
                    putExtra(EXTRA_OPTION_LABEL, opt.label)
                }
                val pi = PendingIntent.getBroadcast(
                    context,
                    session.id.hashCode() + 10 + i,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                builder.addAction(0, opt.label.take(24), pi)
            }
        }

        try {
            NotificationManagerCompat.from(context).notify(session.id.hashCode(), builder.build())
        } catch (err: SecurityException) {
            FaserfLogger.w("AgyNotification", "Notification permission denied", err)
        }
    }

    fun cancelSessionNotification(context: Context, sessionId: String) {
        NotificationManagerCompat.from(context).cancel(sessionId.hashCode())
    }
}

class AgyNotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val sid = intent.getStringExtra(AgyNotificationHelper.EXTRA_SESSION_ID).orEmpty()
        if (sid.isBlank()) return
        val entryId = intent.getStringExtra(AgyNotificationHelper.EXTRA_ENTRY_ID).orEmpty()
        val cb = AgyNotificationHelper.onActionCallback ?: run {
            FaserfLogger.w("AgyNotification", "Action callback unavailable for session=$sid; cancelling stale notification")
            AgyNotificationHelper.cancelSessionNotification(context, sid)
            return
        }
        when (intent.action) {
            AgyNotificationHelper.ACTION_REPLY -> {
                val text = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(AgyNotificationHelper.KEY_TEXT_REPLY)?.toString()?.trim()
                if (!text.isNullOrEmpty()) cb(sid, entryId, text, null, null)
            }
            AgyNotificationHelper.ACTION_OPTION -> {
                val idx = intent.getIntExtra(AgyNotificationHelper.EXTRA_OPTION_INDEX, -1)
                val label = intent.getStringExtra(AgyNotificationHelper.EXTRA_OPTION_LABEL)
                if (idx >= 0) cb(sid, entryId, label, idx, null)
            }
            AgyNotificationHelper.ACTION_APPROVE -> {
                val ok = intent.getBooleanExtra(AgyNotificationHelper.EXTRA_APPROVE, true)
                cb(sid, entryId, null, null, ok)
            }
        }
        AgyNotificationHelper.cancelSessionNotification(context, sid)
    }
}
