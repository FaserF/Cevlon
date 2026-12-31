// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.digest

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import androidx.core.app.NotificationCompat
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.R

/**
 * Posts and silently updates grouped digest notifications (`IMPORTANCE_LOW`, `setOnlyAlertOnce`,
 * `setSilent`) so replaced apps like Snapchat never re-ring or vibrate on burst updates.
 */
object SilentDigestNotifier {
    const val CHANNEL_ID = de.faserf.notify.android.FaserfNotificationChannelRegistry.CH_DIGEST_SILENT
    const val SCHEDULED_SUMMARY_CHANNEL_ID = de.faserf.notify.android.FaserfNotificationChannelRegistry.CH_DIGEST_SCHEDULED
    const val SCHEDULED_SUMMARY_NOTIFICATION_ID = 42_999
    const val GROUP_KEY = "launcher_ai_digest_group"
    const val ACTION_CLEAR_CLUSTER = "de.faserf.hamqtt.ACTION_CLEAR_DIGEST_CLUSTER"
    const val ACTION_MARK_SUMMARY_READ = "de.faserf.hamqtt.ACTION_MARK_SUMMARY_READ"
    const val EXTRA_CLUSTER_KEY = "cluster_key"
    const val DEEP_LINK_URI = "faserf-app://ai-notifications"
    private const val MAX_SUMMARY_LINES = 4
    private val SLOT_TIME_RE = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")
    private const val TAG = "SilentDigestNotifier"

    fun ensureChannel(context: Context) {
        val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
        de.faserf.notify.android.FaserfNotificationChannelRegistry.ensureChannel(context, CHANNEL_ID, isGerman = isDe)
    }

    fun notificationIdFor(clusterKey: String): Int = 42_000 + (clusterKey.hashCode() and 0x7FFF)

    fun postOrUpdateCluster(context: Context, cluster: DigestClusterSummary) {
        if (Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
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

        val displayBody = cluster.previewBody.ifBlank { cluster.summaryText }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(de.faserf.hamqtt.NotificationUxHelpers.resolveCategoryIcon(context, "digest"))
            .setContentTitle(if (cluster.itemCount > 1) "${cluster.appLabel} (${cluster.itemCount})" else cluster.appLabel)
            .setContentText(displayBody)
            .setSubText(
                if (cluster.usedAiEngine == DigestClusterSummary.ENGINE_GEMINI_NANO) {
                    "Gemini Nano"
                } else {
                    context.getString(R.string.digest_subtext_silent)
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
            .addAction(0, context.getString(R.string.digest_action_clear), clearPending)

        val clusterTitle = if (cluster.itemCount > 1) "${cluster.appLabel} (${cluster.itemCount})" else cluster.appLabel
        if (cluster.previewLines.size >= 2) {
            val inbox = NotificationCompat.InboxStyle()
                .setBigContentTitle(clusterTitle)
                .setSummaryText(displayBody)
            cluster.previewLines.take(6).forEach(inbox::addLine)
            builder.setStyle(inbox)
        } else {
            builder.setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(clusterTitle)
                    .bigText(displayBody),
            )
        }

        runCatching {
            nm.notify(notificationIdFor(cluster.clusterKey), builder.build())
            val activeChildren = nm.activeNotifications.count { sbn ->
                sbn.notification.group == GROUP_KEY &&
                    (sbn.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY) == 0
            }
            if (activeChildren >= 2) {
                de.faserf.notify.android.Android18StyleBuilder.postGroupSummary(
                    context, CHANNEL_ID, GROUP_KEY, context.getString(R.string.digest_channel_name),
                )
            }
        }.onFailure { err -> FaserfLogger.d(TAG, "Digest notify failed: ${err.message}") }
    }

    fun cancelCluster(context: Context, clusterKey: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching {
            nm.cancel(notificationIdFor(clusterKey))
            de.faserf.notify.android.Android18StyleBuilder.cancelGroupSummaryIfOrphaned(context, GROUP_KEY)
        }
    }

    fun cancelAll(context: Context, clusterKeys: Collection<String>) {
        clusterKeys.forEach { cancelCluster(context, it) }
        de.faserf.notify.android.Android18StyleBuilder.cancelGroupSummaryIfOrphaned(context, GROUP_KEY)
    }

    fun cancelScheduledSummary(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(SCHEDULED_SUMMARY_NOTIFICATION_ID) }
    }

    /** Resolves raw trigger keys (e.g. `focus_end`, `20:00`) into clean localized human titles. */
    fun resolveSummaryTitle(context: Context, slotLabel: String): String = when {
        slotLabel.equals("focus_end", ignoreCase = true) -> context.getString(R.string.digest_summary_title_focus)
        SLOT_TIME_RE.matches(slotLabel.trim()) -> context.getString(R.string.digest_summary_title_slot, slotLabel.trim())
        else -> context.getString(R.string.digest_summary_title_manual)
    }

    /**
     * Posts a single Scheduled Summary notification: prioritizes an AI narrative recap when
     * available, followed by crisp priority-ranked bold sender lines and direct trampoline-free actions.
     */
    fun postScheduledSummary(
        context: Context,
        clusters: List<DigestClusterSummary>,
        slotLabel: String = "20:00",
        narrative: DigestNarrativeSummary? = null,
    ) {
        if (clusters.isEmpty()) return
        if (Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
        de.faserf.notify.android.FaserfNotificationChannelRegistry.ensureChannel(context, SCHEDULED_SUMMARY_CHANNEL_ID, isGerman = isDe)
        val ranked = clusters.sortedWith(
            compareBy<DigestClusterSummary> { it.category.sortOrder }
                .thenByDescending { it.itemCount }
                .thenByDescending { it.latestTimestampMs },
        )
        val total = ranked.sumOf { it.itemCount.coerceAtLeast(1) }
        val appCount = ranked.size
        val title = resolveSummaryTitle(context, slotLabel)
        val countLabel = if (total == 1) {
            context.getString(R.string.digest_summary_count_singular, total)
        } else {
            context.getString(R.string.digest_summary_count_plural, total)
        }
        val appsLabel = if (appCount == 1) {
            context.getString(R.string.digest_summary_apps_singular, appCount)
        } else {
            context.getString(R.string.digest_summary_apps_plural, appCount)
        }
        val topLines = ranked.take(MAX_SUMMARY_LINES)
        val remainingApps = (ranked.size - topLines.size).coerceAtLeast(0)
        val footerText = when {
            remainingApps == 1 -> context.getString(R.string.digest_summary_more_app_singular)
            remainingApps > 1 -> context.getString(R.string.digest_summary_more_apps, remainingApps)
            else -> "$appsLabel · $countLabel"
        }
        val collapsedApps = topLines.joinToString(", ") { c ->
            if (c.itemCount > 1) "${c.appLabel} (${c.itemCount})" else c.appLabel
        } + if (remainingApps > 0) " +$remainingApps" else ""

        val openIntent = Intent(Intent.ACTION_VIEW, Uri.parse(DEEP_LINK_URI)).apply {
            `package` = context.packageName
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openPending = PendingIntent.getActivity(
            context,
            SCHEDULED_SUMMARY_NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val markReadIntent = Intent(context, DigestActionReceiver::class.java).apply {
            action = ACTION_MARK_SUMMARY_READ
        }
        val markReadPending = PendingIntent.getBroadcast(
            context,
            SCHEDULED_SUMMARY_NOTIFICATION_ID + 1,
            markReadIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val mutePending = PendingIntent.getActivity(
            context,
            SCHEDULED_SUMMARY_NOTIFICATION_ID + 2,
            Intent(Intent.ACTION_VIEW, Uri.parse("faserf-app://notification-blocker")).apply {
                `package` = context.packageName
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val resolvedNarrative = narrative ?: DigestNarrativeSummary.fallbackFrom(ranked, isDe)
        val hasAiNarrative = resolvedNarrative.engineId == DigestClusterSummary.ENGINE_GEMINI_NANO &&
            resolvedNarrative.narrativeText.isNotBlank()
        val subText = if (hasAiNarrative) {
            if (isDe) "Gemini Nano · $total" else "Gemini Nano · $total"
        } else {
            countLabel
        }

        val inbox = NotificationCompat.InboxStyle()
            .setBigContentTitle(title)
            .setSummaryText(footerText)
        if (resolvedNarrative.narrativeText.isNotBlank()) {
            inbox.addLine(resolvedNarrative.narrativeText.take(180))
        }
        topLines.take(if (hasAiNarrative) 3 else MAX_SUMMARY_LINES).forEach { c ->
            val header = if (c.itemCount > 1) "${c.appLabel} (${c.itemCount})" else c.appLabel
            val body = c.previewBody.ifBlank { c.summaryText }.trim()
            val line = SpannableStringBuilder(header)
            line.setSpan(StyleSpan(Typeface.BOLD), 0, header.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (body.isNotBlank() && !body.equals(c.appLabel, ignoreCase = true)) {
                line.append(": ").append(body)
            }
            inbox.addLine(line)
        }

        val style: NotificationCompat.Style = if (hasAiNarrative) {
            NotificationCompat.BigTextStyle()
                .setBigContentTitle(title)
                .bigText(
                    buildString {
                        append(resolvedNarrative.narrativeText)
                        val highlights = topLines.take(3).joinToString("\n") { c ->
                            val lbl = if (c.itemCount > 1) "${c.appLabel} (${c.itemCount})" else c.appLabel
                            val snippet = c.previewBody.ifBlank { c.summaryText }.trim().take(72)
                            if (snippet.isNotBlank() && !snippet.equals(c.appLabel, true)) "• $lbl: $snippet" else "• $lbl"
                        }
                        if (highlights.isNotBlank()) append("\n\n").append(highlights)
                    },
                )
                .setSummaryText(footerText)
        } else {
            inbox
        }

        val builder = NotificationCompat.Builder(context, SCHEDULED_SUMMARY_CHANNEL_ID)
            .setSmallIcon(de.faserf.hamqtt.NotificationUxHelpers.resolveCategoryIcon(context, "digest"))
            .setContentTitle(title)
            .setContentText(if (hasAiNarrative) resolvedNarrative.narrativeText.take(120) else collapsedApps)
            .setSubText(subText)
            .setNumber(total)
            .setStyle(style)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .addAction(0, context.getString(R.string.digest_action_open), openPending)
            .addAction(0, context.getString(R.string.digest_action_mark_read), markReadPending)
            .addAction(0, if (isDe) "Stumm" else "Mute", mutePending)
        runCatching { nm.notify(SCHEDULED_SUMMARY_NOTIFICATION_ID, builder.build()) }
            .onFailure { err -> FaserfLogger.d(TAG, "Scheduled summary notify failed: ${err.message}") }
    }
}

/** Handles quick-action broadcasts from silent digest and Scheduled Summary notifications. */
class DigestActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            SilentDigestNotifier.ACTION_CLEAR_CLUSTER -> {
                val clusterKey = intent.getStringExtra(SilentDigestNotifier.EXTRA_CLUSTER_KEY)?.trim().orEmpty()
                if (clusterKey.isNotEmpty()) {
                    NotificationDigestCoordinator.get(context).clearCluster(context, clusterKey)
                }
            }
            SilentDigestNotifier.ACTION_MARK_SUMMARY_READ -> {
                NotificationDigestCoordinator.get(context).markSummaryRead(context)
            }
        }
    }
}
