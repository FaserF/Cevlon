// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.digest

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import de.faserf.common.FaserfLogger

/**
 * Posts and silently updates grouped digest notifications (`IMPORTANCE_LOW`, `setOnlyAlertOnce`,
 * `setSilent`) so replaced apps like Snapchat never re-ring or vibrate on burst updates.
 */
object SilentDigestNotifier {
    const val CHANNEL_ID = "launcher_ai_digest"
    const val SCHEDULED_SUMMARY_CHANNEL_ID = "launcher_scheduled_summary"
    const val SCHEDULED_SUMMARY_NOTIFICATION_ID = 42_999
    const val GROUP_KEY = "launcher_ai_digest_group"
    const val ACTION_CLEAR_CLUSTER = "de.faserf.hamqtt.ACTION_CLEAR_DIGEST_CLUSTER"
    const val EXTRA_CLUSTER_KEY = "cluster_key"
    const val DEEP_LINK_URI = "faserf-app://ai-notifications"
    private const val TAG = "SilentDigestNotifier"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val isDe = de.faserf.hamqtt.NotificationUxHelpers.isGermanLocale()
        val channel = NotificationChannel(
            CHANNEL_ID,
            if (isDe) "Stumme Zusammenfassung" else "Silent Digest",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = if (isDe) {
                "Stumm gebündelte und zusammengefasste Benachrichtigungen (z. B. Snapchat)"
            } else {
                "Silently grouped and summarized notifications (e.g. Snapchat)"
            }
            setShowBadge(true)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        runCatching { nm.createNotificationChannel(channel) }
            .onFailure { err -> FaserfLogger.w(TAG, "Failed to create digest channel: ${err.message}", err) }
    }

    fun notificationIdFor(clusterKey: String): Int = 42_000 + (clusterKey.hashCode() and 0x7FFF)

    fun postOrUpdateCluster(context: Context, cluster: DigestClusterSummary) {
        ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val openIntent = Intent(Intent.ACTION_VIEW, Uri.parse("$DEEP_LINK_URI?cluster=${Uri.encode(cluster.clusterKey)}")).apply {
            `package` = context.packageName
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val contentPending = PendingIntent.getActivity(
            context,
            notificationIdFor(cluster.clusterKey),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val clearIntent = Intent(context, DigestActionReceiver::class.java).apply {
            action = ACTION_CLEAR_CLUSTER
            putExtra(EXTRA_CLUSTER_KEY, cluster.clusterKey)
        }
        val clearPending = PendingIntent.getBroadcast(
            context,
            notificationIdFor(cluster.clusterKey) + 100_000,
            clearIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val isDe = de.faserf.hamqtt.NotificationUxHelpers.isGermanLocale()
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(de.faserf.hamqtt.NotificationUxHelpers.resolveSmallIcon(context))
            .setContentTitle(cluster.headline)
            .setContentText(cluster.summaryText)
            .setSubText(
                if (cluster.usedAiEngine == DigestClusterSummary.ENGINE_GEMINI_NANO) {
                    "Gemini Nano"
                } else {
                    if (isDe) "Stumm gebündelt" else "Silent Digest"
                },
            )
            .setNumber(cluster.itemCount.coerceAtLeast(1))
            .setGroup(GROUP_KEY)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setCategory(
                when (cluster.category) {
                    NotificationDigestCategory.MESSAGING -> NotificationCompat.CATEGORY_MESSAGE
                    NotificationDigestCategory.SOCIAL_NOISE -> NotificationCompat.CATEGORY_SOCIAL
                    else -> NotificationCompat.CATEGORY_STATUS
                },
            )
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setAutoCancel(true)
            .setWhen(cluster.latestTimestampMs)
            .setShowWhen(true)
            .setContentIntent(contentPending)
            .addAction(0, if (isDe) "Leeren" else "Clear", clearPending)

        if (cluster.previewLines.size >= 2) {
            val inbox = NotificationCompat.InboxStyle()
                .setBigContentTitle(cluster.headline)
                .setSummaryText(cluster.summaryText)
            cluster.previewLines.take(6).forEach(inbox::addLine)
            builder.setStyle(inbox)
        } else {
            builder.setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(cluster.headline)
                    .bigText(cluster.summaryText),
            )
        }

        runCatching { nm.notify(notificationIdFor(cluster.clusterKey), builder.build()) }
            .onFailure { err -> FaserfLogger.d(TAG, "Digest notify failed: ${err.message}") }
    }

    fun cancelCluster(context: Context, clusterKey: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(notificationIdFor(clusterKey)) }
    }

    fun cancelAll(context: Context, clusterKeys: Collection<String>) {
        clusterKeys.forEach { cancelCluster(context, it) }
    }

    /**
     * Posts a single Apple-style Scheduled Summary notification (e.g. 20:00 daily or Focus end)
     * grouping top highlights on a dedicated channel with InboxStyle.
     */
    fun postScheduledSummary(
        context: Context,
        clusters: List<DigestClusterSummary>,
        slotLabel: String = "20:00",
    ) {
        if (clusters.isEmpty()) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val isDe = de.faserf.hamqtt.NotificationUxHelpers.isGermanLocale()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(SCHEDULED_SUMMARY_CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                SCHEDULED_SUMMARY_CHANNEL_ID,
                if (isDe) "Geplante Zusammenfassung" else "Scheduled Summary",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = if (isDe) "Intelligente tägliche Zusammenfassung (z. B. 20:00)" else "Smart daily notification summary (e.g. 20:00)"
                setShowBadge(true)
            }
            runCatching { nm.createNotificationChannel(ch) }
        }
        val total = clusters.sumOf { it.itemCount.coerceAtLeast(1) }
        val title = if (isDe) "Zusammenfassung ($slotLabel) · $total Meldungen" else "Scheduled Summary ($slotLabel) · $total items"
        val topLine = clusters.sortedBy { it.category.sortOrder }.take(5)
        val openIntent = Intent(Intent.ACTION_VIEW, Uri.parse(DEEP_LINK_URI)).apply {
            `package` = context.packageName
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pending = PendingIntent.getActivity(
            context,
            SCHEDULED_SUMMARY_NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val inbox = NotificationCompat.InboxStyle()
            .setBigContentTitle(title)
            .setSummaryText(if (isDe) "${clusters.size} Gruppen" else "${clusters.size} groups")
        topLine.forEach { c -> inbox.addLine("${c.headline}: ${c.summaryText}") }
        val builder = NotificationCompat.Builder(context, SCHEDULED_SUMMARY_CHANNEL_ID)
            .setSmallIcon(de.faserf.hamqtt.NotificationUxHelpers.resolveSmallIcon(context))
            .setContentTitle(title)
            .setContentText(topLine.joinToString(" · ") { it.headline })
            .setNumber(total)
            .setStyle(inbox)
            .setAutoCancel(true)
            .setContentIntent(pending)
        runCatching { nm.notify(SCHEDULED_SUMMARY_NOTIFICATION_ID, builder.build()) }
            .onFailure { err -> FaserfLogger.d(TAG, "Scheduled summary notify failed: ${err.message}") }
    }
}

/** Handles quick-action broadcasts from silent digest notifications (e.g. "Leeren"). */
class DigestActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != SilentDigestNotifier.ACTION_CLEAR_CLUSTER) return
        val clusterKey = intent.getStringExtra(SilentDigestNotifier.EXTRA_CLUSTER_KEY)?.trim().orEmpty()
        if (clusterKey.isEmpty()) return
        NotificationDigestCoordinator.get(context).clearCluster(context, clusterKey)
    }
}
