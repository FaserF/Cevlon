// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import app.flick.tv.R
import de.faserf.notify.android.Android18StyleBuilder
import de.faserf.notify.android.FaserfNotificationChannelRegistry
import de.faserf.notify.android.UpdateNotificationPermissionHelper
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.UpdatePreferencesStore

/**
 * OS-style actionable Android update notifications for BOTH Launcher Self-OTA
 * and Centralized Fleet/App updates (Morphe, Antigravity, Apps, Custom, HA),
 * with playback deferral, version deduplication, Snooze (24h), and Skip Version actions.
 */
object LauncherUpdateNotifier {
    const val NOTIFICATION_ID = 7105
    const val FLEET_NOTIFICATION_ID = 7106
    const val FLEET_AUTO_INSTALLED_NOTIFICATION_ID = 7107
    const val FLEET_PROGRESS_NOTIFICATION_ID = 7108
    const val FLEET_CHILD_ID_BASE = 7130
    const val MAX_FLEET_CHILD_NOTIFICATIONS = 4
    const val GROUP_KEY = FaserfNotificationChannelRegistry.CH_SYS_UPDATES
    const val FLEET_GROUP_KEY = FaserfNotificationChannelRegistry.CH_FLEET_UPDATES
    const val ACTION_SNOOZE_24H = "app.flick.tv.updates.ACTION_SNOOZE_24H"
    const val ACTION_SKIP_VERSION = "app.flick.tv.updates.ACTION_SKIP_VERSION"
    const val ACTION_UPDATE_ALL = "app.flick.tv.updates.ACTION_UPDATE_ALL"
    const val ACTION_UPDATE_SINGLE = "app.flick.tv.updates.ACTION_UPDATE_SINGLE"
    const val EXTRA_VERSION = "extra_update_version"
    const val EXTRA_ITEM_ID = "extra_update_item_id"
    private const val PREFS_DEDUPE = "fleet_update_notifier_state"
    private const val KEY_LAST_FINGERPRINT = "last_fleet_fingerprint"

    fun notifyAvailable(
        context: Context,
        version: String,
        channel: String,
        changelogSummary: String? = null,
        stagedReady: Boolean = false,
        isMediaPlaying: Boolean = false,
    ) {
        val app = context.applicationContext
        val otaSettings = LauncherOtaSettings(app)
        if (otaSettings.notifyMode != LauncherNotifyMode.OS_AND_BADGE) return
        if (otaSettings.shouldSkipVersion(version)) return
        if (!UpdateNotificationPermissionHelper.isGranted(app)) return
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val suppressAlert = isMediaPlaying && otaSettings.deferDuringPlayback
        val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
        val title = if (stagedReady) {
            if (isDe) "Update v$version bereit ($channel)" else "Update v$version ready ($channel)"
        } else {
            if (isDe) "Cevlon v$version verfügbar ($channel)" else "Cevlon v$version available ($channel)"
        }
        val body = changelogSummary?.trim()?.takeIf { it.isNotBlank() }?.take(220)
            ?: if (stagedReady) {
                if (isDe) "Verifiziert & bereit zur Installation." else "Verified & ready to install."
            } else {
                if (isDe) "Tippen für Changelog oder Update." else "Tap to view changelog or update."
            }

        val openIntent = deepLinkIntent(app, "faserf://updates?tab=ota&action=install", 10)
        val snoozeIntent = actionBroadcastIntent(app, ACTION_SNOOZE_24H, version, 12)
        val skipIntent = actionBroadcastIntent(app, ACTION_SKIP_VERSION, version, 13)

        val builder = NotificationCompat.Builder(app, FaserfNotificationChannelRegistry.CH_SYS_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_update)
            .setContentTitle(title)
            .setSubText(if (isDe) "Launcher-Update · $channel" else "Launcher Update · $channel")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openIntent)
            .setGroup(GROUP_KEY)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setSilent(suppressAlert)
            .setPriority(if (suppressAlert) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .addAction(0, if (stagedReady) { if (isDe) "Installieren" else "Install Now" } else { if (isDe) "Aktualisieren" else "Update Now" }, openIntent)
            .addAction(0, if (isDe) "24h später" else "Snooze 24h", snoozeIntent)
            .addAction(0, if (isDe) "Überspringen" else "Skip", skipIntent)

        nm.notify(NOTIFICATION_ID, builder.build())
        de.faserf.common.notify.LauncherNotificationHub.ensureInitialized(app)
        de.faserf.common.notify.LauncherNotificationHub.upsert(
            de.faserf.notify.NotificationEnvelope(
                id = "ota_update",
                replaceTag = "ota_update",
                topic = "updates",
                title = title,
                message = body,
                badge = if (isDe) "Launcher OTA" else "Launcher OTA",
                triageTier = de.faserf.notify.TriageTier.NORMAL,
                expandableDetails = changelogSummary?.trim().orEmpty(),
                url = "faserf://updates?tab=ota",
                channel = FaserfNotificationChannelRegistry.CH_SYS_UPDATES,
                timestampMs = System.currentTimeMillis(),
            ),
            origin = "updater",
        )
        if (activeChildrenInGroup(nm, GROUP_KEY) >= 2) {
            postUpdatesGroupSummary(app, isDe, title)
        } else {
            nm.cancel("group:$GROUP_KEY", GROUP_KEY.hashCode())
        }
    }

    /**
     * Posts a grouped, deduplicated OS notification for pending Central Updater items
     * (Morphe apps, Morphe Manager, MicroG RE, Google Antigravity, GitHub/F-Droid/Custom/HA updates)
     * and an optional silent summary when background auto-install updated packages.
     */
    fun notifyFleetUpdates(
        context: Context,
        pendingItems: List<ManagedUpdateItem>,
        autoInstalledTitles: List<String> = emptyList(),
        isMediaPlaying: Boolean = false,
    ) {
        val app = context.applicationContext
        val otaSettings = LauncherOtaSettings(app)
        if (otaSettings.notifyMode != LauncherNotifyMode.OS_AND_BADGE) return
        if (!UpdateNotificationPermissionHelper.isGranted(app)) return
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
        val openFleetIntent = deepLinkIntent(app, "faserf://updates?tab=fleet", 20)

        if (autoInstalledTitles.isNotEmpty()) {
            val summaryTitle = if (isDe) {
                "${autoInstalledTitles.size} App(s) automatisch aktualisiert"
            } else {
                "Auto-updated ${autoInstalledTitles.size} app(s)"
            }
            val summaryBody = autoInstalledTitles.joinToString(" · ").take(240)
            val autoNotif = NotificationCompat.Builder(app, FaserfNotificationChannelRegistry.CH_FLEET_UPDATES)
                .setSmallIcon(R.drawable.ic_stat_update)
                .setContentTitle(summaryTitle)
                .setSubText(if (isDe) "Zentraler Updater" else "Central Updater")
                .setContentText(summaryBody)
                .setStyle(NotificationCompat.BigTextStyle().bigText(summaryBody))
                .setContentIntent(openFleetIntent)
                .setGroup(FLEET_GROUP_KEY)
                .setAutoCancel(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .build()
            nm.notify(FLEET_AUTO_INSTALLED_NOTIFICATION_ID, autoNotif)
            postFleetGroupSummary(app, isDe, summaryTitle)
        }

        if (pendingItems.isEmpty()) {
            dismissFleet(app)
            return
        }
        de.faserf.common.notify.LauncherNotificationHub.ensureInitialized(app)
        de.faserf.common.notify.LauncherNotificationHub.upsert(
            FleetUpdateNotificationBuilder.toInboxEnvelope(pendingItems, isDe),
            origin = "updater",
        )
        if (otaSettings.isSnoozed()) return

        val fingerprint = buildFleetFingerprint(pendingItems)
        val prefs = app.getSharedPreferences(PREFS_DEDUPE, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_LAST_FINGERPRINT, "") == fingerprint) return
        prefs.edit().putString(KEY_LAST_FINGERPRINT, fingerprint).apply()

        val suppressAlert = isMediaPlaying && otaSettings.deferDuringPlayback
        val snoozeIntent = actionBroadcastIntent(app, ACTION_SNOOZE_24H, "", 22)
        val hasInstallable = hasInstallableUpdates(pendingItems)
        cancelFleetChildren(nm)
        nm.cancel("group:$FLEET_GROUP_KEY", FLEET_GROUP_KEY.hashCode())

        if (pendingItems.size == 1) {
            val single = pendingItems.first()
            val updateSingleIntent = actionSingleUpdateIntent(app, single.id, 30)
            val singleNotif = FleetUpdateNotificationBuilder.buildChildNotification(
                context = app,
                item = single,
                requestCodeBase = 30,
                openFleetIntent = openFleetIntent,
                updateSingleIntent = updateSingleIntent,
                isDe = isDe,
                suppressAlert = suppressAlert,
                grouped = activeChildrenInGroup(nm, FLEET_GROUP_KEY) >= 1,
                extraAction = if (!hasInstallable) (if (isDe) "24h später" else "Snooze 24h") to snoozeIntent else null,
            ).build()
            nm.notify(FLEET_NOTIFICATION_ID, singleNotif)
            if (activeChildrenInGroup(nm, FLEET_GROUP_KEY) >= 2) {
                postFleetGroupSummary(app, isDe, single.title)
            } else {
                nm.cancel("group:$FLEET_GROUP_KEY", FLEET_GROUP_KEY.hashCode())
            }
            return
        }

        val individualCount = if (pendingItems.size <= MAX_FLEET_CHILD_NOTIFICATIONS) {
            pendingItems.size
        } else {
            MAX_FLEET_CHILD_NOTIFICATIONS - 1
        }
        pendingItems.take(individualCount).forEachIndexed { idx, item ->
            val reqBase = 40 + idx * 4
            val childNotif = FleetUpdateNotificationBuilder.buildChildNotification(
                context = app,
                item = item,
                requestCodeBase = reqBase,
                openFleetIntent = openFleetIntent,
                updateSingleIntent = actionSingleUpdateIntent(app, item.id, reqBase),
                isDe = isDe,
                suppressAlert = true,
                grouped = true,
            ).build()
            nm.notify(FLEET_CHILD_ID_BASE + idx, childNotif)
        }
        if (pendingItems.size > individualCount) {
            val overflowNotif = FleetUpdateNotificationBuilder.buildOverflowChildNotification(
                context = app,
                overflowItems = pendingItems.drop(individualCount),
                openFleetIntent = openFleetIntent,
                isDe = isDe,
                suppressAlert = true,
            ).build()
            nm.notify(FLEET_CHILD_ID_BASE + individualCount, overflowNotif)
        }
        val updateAllIntent = if (hasInstallable) actionBroadcastIntent(app, ACTION_UPDATE_ALL, "", 24) else null
        val summaryNotif = FleetUpdateNotificationBuilder.buildFleetSummaryNotification(
            context = app,
            pendingItems = pendingItems,
            openFleetIntent = openFleetIntent,
            updateAllIntent = updateAllIntent,
            snoozeIntent = snoozeIntent,
            isDe = isDe,
            suppressAlert = suppressAlert,
        ).build()
        nm.notify(FLEET_NOTIFICATION_ID, summaryNotif)
    }

    internal fun hasInstallableUpdates(items: List<ManagedUpdateItem>): Boolean =
        items.any { it.downloadUrl.isNotBlank() || it.supportsRemoteTrigger }

    internal fun compactFleetTitle(rawTitle: String): String {
        val clean = rawTitle.trim()
        return when {
            clean.equals("Home Assistant Companion", ignoreCase = true) -> "HA Companion"
            clean.equals("Google Play Store", ignoreCase = true) -> "Play Store"
            else -> clean
        }
    }

    internal fun normalizeFleetSource(title: String, rawSource: String): String {
        val src = rawSource.trim()
        val t = title.trim()
        if (src.isEmpty()) return ""
        val srcLow = src.lowercase()
        val tLow = t.lowercase()
        if (srcLow.startsWith("jellyfin-plugin-") || srcLow.startsWith("jellyfin_plugin_")) return "Jellyfin"
        if (srcLow == tLow) return ""
        if (tLow.length >= 4 && (srcLow.contains(tLow) || tLow.contains(srcLow))) return ""
        if (srcLow.startsWith("jellyfin") && src.length > 16) return "Jellyfin"
        if (src.contains('-') && !src.contains(' ')) return ""
        if (src.length > 18) return ""
        return src
    }

    /** Publishes a promoted Android 16+ `ProgressStyle` Live Update during batch Central Updater installs. */
    fun publishFleetProgressLiveUpdate(
        context: Context,
        currentIdx: Int,
        totalCount: Int,
        itemTitle: String,
        percent: Int,
    ) {
        val app = context.applicationContext
        val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
        val safeTotal = totalCount.coerceAtLeast(1)
        val safeIdx = currentIdx.coerceIn(1, safeTotal)
        val safePct = percent.coerceIn(0, 100)
        val overallPct = (((safeIdx - 1) * 100 + safePct) / safeTotal).coerceIn(0, 100)
        val openPi = deepLinkIntent(app, "faserf://updates?tab=fleet", 25)
        de.faserf.notify.android.RichNotificationDispatcher.publish(
            app,
            de.faserf.notify.android.RichNotificationRequest(
                channelId = FaserfNotificationChannelRegistry.CH_LIVE_UPDATES,
                notificationId = FLEET_PROGRESS_NOTIFICATION_ID,
                groupKey = "live_updates:fleet",
                groupSummaryTitle = if (isDe) "Zentraler Updater" else "Central Updater",
                smallIconRes = R.drawable.ic_stat_update,
                subText = "$safeIdx/$safeTotal",
                title = if (isDe) "Aktualisiere $itemTitle" else "Updating $itemTitle",
                body = if (isDe) "$safePct% · Gesamt $overallPct%" else "$safePct% · Overall $overallPct%",
                ongoing = true,
                silent = true,
                timeoutMs = 300_000L,
                progress = overallPct,
                progressMax = 100,
                promotedShortText = "$safeIdx/$safeTotal",
                style = de.faserf.notify.NotificationStyle.PROGRESS,
                category = android.app.Notification.CATEGORY_PROGRESS,
                contentIntent = openPi,
            ),
        )
    }

    fun endFleetProgressLiveUpdate(context: Context, succeededCount: Int, totalCount: Int) {
        val app = context.applicationContext
        val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
        val openPi = deepLinkIntent(app, "faserf://updates?tab=fleet", 25)
        de.faserf.notify.android.RichNotificationDispatcher.endLiveUpdate(
            context = app,
            notificationId = FLEET_PROGRESS_NOTIFICATION_ID,
            finalRequest = de.faserf.notify.android.RichNotificationRequest(
                channelId = FaserfNotificationChannelRegistry.CH_FLEET_UPDATES,
                notificationId = FLEET_PROGRESS_NOTIFICATION_ID,
                smallIconRes = R.drawable.ic_stat_update,
                subText = if (isDe) "Zentraler Updater" else "Central Updater",
                title = if (isDe) "$succeededCount/$totalCount Updates fertig" else "Updated $succeededCount/$totalCount apps",
                body = if (isDe) "Tippen zum Prüfen" else "Tap to review",
                ongoing = false,
                silent = true,
                timeoutMs = 60_000L,
                contentIntent = openPi,
            ),
            cancelAfter = false,
            forceFinalIfMissing = true,
        )
    }

    internal fun formatFleetUpdateLine(item: ManagedUpdateItem): String {
        val title = compactFleetTitle(item.title)
        val ver = item.latestVersion.trim().removePrefix("v").takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
        val src = normalizeFleetSource(item.title, item.sourceLabel.ifBlank { item.categoryLabel })
        return if (src.isNotEmpty()) "• $title$ver · $src" else "• $title$ver"
    }

    internal fun buildFleetDisplayLines(items: List<ManagedUpdateItem>): Pair<List<String>, Int> {
        val limit = if (items.size > 6) 5 else 6
        val shown = items.take(limit).map(::formatFleetUpdateLine)
        return shown to (items.size - shown.size).coerceAtLeast(0)
    }

    internal fun buildFleetFingerprint(items: List<ManagedUpdateItem>): String =
        items.sortedBy { it.id }.joinToString("|") { "${it.id}@${it.latestVersion}@${it.sha256.take(8)}" }

    fun clearFleetDedupe(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_DEDUPE, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_LAST_FINGERPRINT)
            .apply()
    }

    fun dismiss(context: Context) {
        val app = context.applicationContext
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(NOTIFICATION_ID)
        Android18StyleBuilder.cancelGroupSummaryIfOrphaned(app, GROUP_KEY)
        de.faserf.common.notify.LauncherNotificationHub.dismiss("ota_update", origin = "updater")
    }

    fun dismissFleet(context: Context) {
        val app = context.applicationContext
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(FLEET_NOTIFICATION_ID)
        cancelFleetChildren(nm)
        nm.cancel("group:$FLEET_GROUP_KEY", FLEET_GROUP_KEY.hashCode())
        Android18StyleBuilder.cancelGroupSummaryIfOrphaned(app, FLEET_GROUP_KEY)
        de.faserf.common.notify.LauncherNotificationHub.dismiss("fleet_updates", origin = "updater")
    }

    private fun cancelFleetChildren(nm: NotificationManager) {
        for (idx in 0 until MAX_FLEET_CHILD_NOTIFICATIONS) {
            nm.cancel(FLEET_CHILD_ID_BASE + idx)
        }
    }

    private fun activeChildrenInGroup(nm: NotificationManager, groupKey: String): Int =
        runCatching {
            nm.activeNotifications.count { sbn ->
                sbn.notification.group == groupKey &&
                    (sbn.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY) == 0
            }
        }.getOrDefault(0)

    private fun postUpdatesGroupSummary(context: Context, isDe: Boolean, summaryText: String = "") {
        Android18StyleBuilder.postGroupSummary(
            context = context,
            channelId = FaserfNotificationChannelRegistry.CH_SYS_UPDATES,
            groupKey = GROUP_KEY,
            title = if (isDe) "App- & System-Updates" else "App & System Updates",
            summaryText = summaryText,
        )
    }

    private fun postFleetGroupSummary(context: Context, isDe: Boolean, summaryText: String = "") {
        Android18StyleBuilder.postGroupSummary(
            context = context,
            channelId = FaserfNotificationChannelRegistry.CH_FLEET_UPDATES,
            groupKey = FLEET_GROUP_KEY,
            title = if (isDe) "Flotten- & App-Updates" else "Fleet & Managed App Updates",
            summaryText = summaryText,
        )
    }

    fun handleSnooze(context: Context) {
        LauncherOtaSettings(context).snoozeForHours(24)
        dismiss(context)
        dismissFleet(context)
    }

    fun handleSkip(context: Context, version: String) {
        val clean = version.trim().removePrefix("v")
        if (clean.isNotBlank()) {
            UpdatePreferencesStore(context).ignoredVersion = clean
        }
        dismiss(context)
    }

    private fun deepLinkIntent(context: Context, uriString: String, requestCode: Int): PendingIntent {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString), context, app.flick.tv.MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun actionBroadcastIntent(
        context: Context,
        action: String,
        version: String,
        requestCode: Int,
    ): PendingIntent {
        val intent = Intent(context, UpdateNotificationActionReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_VERSION, version)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun actionSingleUpdateIntent(
        context: Context,
        itemId: String,
        requestCode: Int,
    ): PendingIntent {
        val intent = Intent(context, UpdateNotificationActionReceiver::class.java).apply {
            action = ACTION_UPDATE_SINGLE
            putExtra(EXTRA_ITEM_ID, itemId)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
