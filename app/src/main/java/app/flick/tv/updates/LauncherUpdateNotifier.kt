// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import app.flick.tv.R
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
    const val ACTION_SNOOZE_24H = "app.flick.tv.updates.ACTION_SNOOZE_24H"
    const val ACTION_SKIP_VERSION = "app.flick.tv.updates.ACTION_SKIP_VERSION"
    const val EXTRA_VERSION = "extra_update_version"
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
        val title = if (stagedReady) {
            "Update v$version ready ($channel)"
        } else {
            "Smart Home Launcher v$version available ($channel)"
        }
        val body = changelogSummary?.trim()?.takeIf { it.isNotBlank() }?.take(220)
            ?: if (stagedReady) "Verified & ready to install." else "Tap to view changelog or update."

        val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
        val openIntent = deepLinkIntent(app, "faserf://updates?tab=ota&action=install", 10)
        val snoozeIntent = actionBroadcastIntent(app, ACTION_SNOOZE_24H, version, 12)
        val skipIntent = actionBroadcastIntent(app, ACTION_SKIP_VERSION, version, 13)

        val builder = NotificationCompat.Builder(app, FaserfNotificationChannelRegistry.CH_SYS_UPDATES)
            .setSmallIcon(R.drawable.ic_virtual_updates)
            .setContentTitle(title)
            .setSubText(if (isDe) "Launcher-Update · $channel" else "Launcher Update · $channel")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setSilent(suppressAlert)
            .setPriority(if (suppressAlert) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .addAction(0, if (stagedReady) { if (isDe) "Installieren" else "Install Now" } else { if (isDe) "Aktualisieren" else "Update Now" }, openIntent)
            .addAction(0, if (isDe) "24h später" else "Snooze 24h", snoozeIntent)
            .addAction(0, if (isDe) "Überspringen" else "Skip", skipIntent)

        nm.notify(NOTIFICATION_ID, builder.build())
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
            val autoNotif = NotificationCompat.Builder(app, FaserfNotificationChannelRegistry.CH_SYS_UPDATES)
                .setSmallIcon(R.drawable.ic_virtual_updates)
                .setContentTitle(summaryTitle)
                .setSubText(if (isDe) "Zentraler Updater" else "Central Updater")
                .setContentText(summaryBody)
                .setStyle(NotificationCompat.BigTextStyle().bigText(summaryBody))
                .setContentIntent(openFleetIntent)
                .setAutoCancel(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .build()
            nm.notify(FLEET_AUTO_INSTALLED_NOTIFICATION_ID, autoNotif)
        }

        if (pendingItems.isEmpty()) {
            nm.cancel(FLEET_NOTIFICATION_ID)
            return
        }
        if (otaSettings.isSnoozed()) return

        val fingerprint = buildFleetFingerprint(pendingItems)
        val prefs = app.getSharedPreferences(PREFS_DEDUPE, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_LAST_FINGERPRINT, "") == fingerprint) return
        prefs.edit().putString(KEY_LAST_FINGERPRINT, fingerprint).apply()

        val suppressAlert = isMediaPlaying && otaSettings.deferDuringPlayback
        val title = if (pendingItems.size == 1) {
            val single = pendingItems.first()
            if (isDe) {
                "Update verfügbar: ${single.title} ${single.latestVersion}".trim()
            } else {
                "Update available: ${single.title} ${single.latestVersion}".trim()
            }
        } else {
            if (isDe) "${pendingItems.size} Updates im zentralen Updater"
            else "${pendingItems.size} updates in Central Updater"
        }

        val lines = pendingItems.take(6).map { item ->
            val ver = item.latestVersion.takeIf { it.isNotBlank() }?.let { " → $it" }.orEmpty()
            "• ${item.title}$ver (${item.sourceLabel.ifBlank { item.categoryLabel }})"
        }
        val extraCount = (pendingItems.size - lines.size).coerceAtLeast(0)
        val summaryLine = buildString {
            append(lines.joinToString("\n"))
            if (extraCount > 0) append(if (isDe) "\n+$extraCount weitere Updates" else "\n+$extraCount more updates")
        }
        val compactText = pendingItems.take(3).joinToString(", ") { "${it.title} ${it.latestVersion}".trim() }

        val inbox = NotificationCompat.InboxStyle().setBigContentTitle(title)
        lines.forEach { inbox.addLine(it) }
        if (extraCount > 0) inbox.setSummaryText(if (isDe) "+$extraCount weitere" else "+$extraCount more")

        val snoozeIntent = actionBroadcastIntent(app, ACTION_SNOOZE_24H, "", 22)
        val builder = NotificationCompat.Builder(app, FaserfNotificationChannelRegistry.CH_SYS_UPDATES)
            .setSmallIcon(R.drawable.ic_virtual_updates)
            .setContentTitle(title)
            .setSubText(if (isDe) "Zentraler Updater" else "Central Updater")
            .setContentText(compactText.ifBlank { summaryLine })
            .setStyle(if (pendingItems.size > 1) inbox else NotificationCompat.BigTextStyle().bigText(summaryLine))
            .setContentIntent(openFleetIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setSilent(suppressAlert)
            .setPriority(if (suppressAlert) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .addAction(0, if (isDe) "Updater öffnen" else "Open Updater", openFleetIntent)
            .addAction(0, if (isDe) "24h später" else "Snooze 24h", snoozeIntent)

        val singleManual = pendingItems.singleOrNull()?.takeIf { it.downloadUrl.isBlank() && it.manualFallbackUrl.isNotBlank() }
        if (singleManual != null) {
            val browserIntent = PendingIntent.getActivity(
                app,
                23,
                Intent(Intent.ACTION_VIEW, Uri.parse(singleManual.manualFallbackUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, if (isDe) "Download öffnen" else "Open Download", browserIntent)
        }

        nm.notify(FLEET_NOTIFICATION_ID, builder.build())
    }

    internal fun buildFleetFingerprint(items: List<ManagedUpdateItem>): String =
        items.sortedBy { it.id }.joinToString("|") { "${it.id}@${it.latestVersion}@${it.sha256.take(8)}" }

    fun dismiss(context: Context) {
        val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(NOTIFICATION_ID)
    }

    fun dismissFleet(context: Context) {
        val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(FLEET_NOTIFICATION_ID)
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
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString)).apply {
            `package` = context.packageName
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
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
}
