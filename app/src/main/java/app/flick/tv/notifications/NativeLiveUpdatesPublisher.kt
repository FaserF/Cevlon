// SPDX-License-Identifier: MIT
package app.flick.tv.notifications

import android.app.Notification
import android.content.Context
import de.faserf.notify.NotificationStyle
import de.faserf.notify.android.FaserfNotificationChannelRegistry
import de.faserf.notify.android.ProgressPointSpec
import de.faserf.notify.android.ProgressSegmentSpec
import de.faserf.notify.android.RichNotificationDispatcher
import de.faserf.notify.android.RichNotificationRequest

/**
 * Thin launcher delegate over centralized `repo-template/notify-android`
 * [RichNotificationDispatcher] for Android 16–18 Promoted `ProgressStyle` Live Updates.
 */
object NativeLiveUpdatesPublisher {
    fun publishProgress(
        context: Context,
        notificationId: Int,
        title: String,
        subtitle: String,
        shortPillText: String,
        progress: Int,
        maxProgress: Int = 100,
        segments: List<ProgressSegmentSpec> = emptyList(),
        points: List<ProgressPointSpec> = emptyList(),
    ) {
        if (!app.flick.tv.phone.PhoneLauncherPrefsStore.get(context).current.publishLauncherLiveUpdates) {
            RichNotificationDispatcher.endLiveUpdate(context, notificationId, cancelAfter = true)
            return
        }
        val openIntent = android.content.Intent(
            android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse("faserf-app://ai-notifications"),
        ).apply {
            setPackage(context.packageName)
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openPi = android.app.PendingIntent.getActivity(
            context,
            notificationId,
            openIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        RichNotificationDispatcher.publish(
            context,
            RichNotificationRequest(
                channelId = FaserfNotificationChannelRegistry.CH_LIVE_UPDATES,
                notificationId = notificationId,
                groupKey = "live_updates",
                groupSummaryTitle = if (java.util.Locale.getDefault().language.equals("de", ignoreCase = true)) "Live-Updates" else "Live Updates",
                smallIconRes = app.flick.tv.R.drawable.ic_stat_cevlon,
                title = title,
                body = subtitle,
                ongoing = true,
                silent = true,
                progress = progress,
                progressMax = maxProgress,
                promotedShortText = shortPillText.trim().take(7),
                style = NotificationStyle.PROGRESS,
                category = Notification.CATEGORY_PROGRESS,
                contentIntent = openPi,
                actionReceiverPackage = context.packageName,
                progressSegments = segments,
                progressPoints = points,
            ),
        )
    }

    fun dismiss(context: Context, notificationId: Int) {
        RichNotificationDispatcher.endLiveUpdate(context, notificationId, cancelAfter = true)
    }
}
