// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import app.flick.tv.R
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.TriageTier
import de.faserf.notify.android.FaserfNotificationChannelRegistry
import de.faserf.updater.ManagedUpdateItem

/**
 * Pure formatting helpers and Android notification builders for Central Updater
 * child sub-notifications, group summaries, and unified Notification Center envelopes.
 */
internal object FleetUpdateNotificationBuilder {
    private val MD_LINK_RE = Regex("""\[([^\]]+)]\([^)]+\)""")
    private val MD_HEADING_RE = Regex("""(?m)^#{1,6}\s*""")
    private val MD_DECOR_RE = Regex("""[*_`~]+""")
    private val MULTI_SPACE_RE = Regex("""[ \t]+""")

    fun formatVersionTransition(item: ManagedUpdateItem): String {
        val installed = item.installedVersion.trim().removePrefix("v")
        val latest = item.latestVersion.trim().removePrefix("v")
        return when {
            installed.isNotBlank() && latest.isNotBlank() && !installed.equals(latest, ignoreCase = true) ->
                "$installed → $latest"
            latest.isNotBlank() -> "v$latest"
            else -> ""
        }
    }

    fun extractChangelogSnippet(rawMarkdown: String, maxChars: Int = 280): String {
        if (rawMarkdown.isBlank()) return ""
        val cleaned = rawMarkdown
            .replace(MD_LINK_RE, "$1")
            .replace(MD_HEADING_RE, "")
            .replace(MD_DECOR_RE, "")
            .lineSequence()
            .map { it.trim().replace(MULTI_SPACE_RE, " ") }
            .filter { it.isNotEmpty() && !it.startsWith("---") && !it.startsWith("<!--") }
            .joinToString("\n")
            .trim()
        if (cleaned.length <= maxChars) return cleaned
        return cleaned.take((maxChars - 1).coerceAtLeast(1)).trimEnd() + "…"
    }

    fun buildChildBigText(item: ManagedUpdateItem, isDe: Boolean): String {
        val parts = mutableListOf<String>()
        val ver = formatVersionTransition(item)
        val src = LauncherUpdateNotifier.normalizeFleetSource(item.title, item.sourceLabel.ifBlank { item.categoryLabel })
        val meta = buildList {
            if (ver.isNotBlank()) add(ver)
            if (src.isNotBlank()) add(src)
            if (item.deviceName.isNotBlank()) add(item.deviceName.trim())
        }.joinToString(" · ")
        if (meta.isNotBlank()) parts.add(meta)
        val notes = extractChangelogSnippet(item.changelogMarkdown, maxChars = 280)
        if (notes.isNotBlank()) {
            parts.add(notes)
        } else if (item.subtitle.isNotBlank()) {
            parts.add(item.subtitle.trim())
        } else {
            parts.add(if (isDe) "Tippen für Details oder Update." else "Tap for details or update.")
        }
        return parts.joinToString("\n")
    }

    fun buildChildNotification(
        context: Context,
        item: ManagedUpdateItem,
        requestCodeBase: Int,
        openFleetIntent: PendingIntent,
        updateSingleIntent: PendingIntent?,
        isDe: Boolean,
        suppressAlert: Boolean,
        grouped: Boolean,
        extraAction: Pair<String, PendingIntent>? = null,
    ): NotificationCompat.Builder {
        val cleanTitle = LauncherUpdateNotifier.compactFleetTitle(item.title)
        val verTransition = formatVersionTransition(item)
        val src = LauncherUpdateNotifier.normalizeFleetSource(item.title, item.sourceLabel.ifBlank { item.categoryLabel })
        val contentTitle = if (verTransition.isNotBlank()) "$cleanTitle $verTransition" else cleanTitle
        val bigText = buildChildBigText(item, isDe)
        val compactText = extractChangelogSnippet(item.changelogMarkdown, maxChars = 110)
            .replace('\n', ' ')
            .ifBlank { item.subtitle.trim() }
            .ifBlank { if (isDe) "Update verfügbar" else "Update available" }
        val subText = listOf(src, item.deviceName.trim()).filter(String::isNotBlank).joinToString(" · ")
            .ifBlank { if (isDe) "Zentraler Updater" else "Central Updater" }

        val builder = NotificationCompat.Builder(context, FaserfNotificationChannelRegistry.CH_FLEET_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_update)
            .setContentTitle(contentTitle)
            .setSubText(subText)
            .setContentText(compactText)
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(contentTitle).bigText(bigText))
            .setContentIntent(openFleetIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setSilent(suppressAlert)
            .setPriority(if (suppressAlert) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
        if (grouped) {
            builder
                .setGroup(LauncherUpdateNotifier.FLEET_GROUP_KEY)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
        }
        val installable = item.downloadUrl.isNotBlank() || item.supportsRemoteTrigger
        if (installable && updateSingleIntent != null) {
            builder.addAction(0, if (isDe) "Aktualisieren" else "Update", updateSingleIntent)
        } else if (item.manualFallbackUrl.isNotBlank()) {
            val browserIntent = PendingIntent.getActivity(
                context,
                requestCodeBase + 1,
                Intent(Intent.ACTION_VIEW, Uri.parse(item.manualFallbackUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, if (isDe) "Download öffnen" else "Open Download", browserIntent)
        }
        builder.addAction(0, if (isDe) "Updater öffnen" else "Open Updater", openFleetIntent)
        if (extraAction != null) {
            builder.addAction(0, extraAction.first, extraAction.second)
        }
        return builder
    }

    fun buildOverflowChildNotification(
        context: Context,
        overflowItems: List<ManagedUpdateItem>,
        openFleetIntent: PendingIntent,
        isDe: Boolean,
        suppressAlert: Boolean,
    ): NotificationCompat.Builder {
        val title = if (isDe) "+${overflowItems.size} weitere Updates" else "+${overflowItems.size} more updates"
        val body = overflowItems.joinToString("\n") { LauncherUpdateNotifier.formatFleetUpdateLine(it) }
        val compact = overflowItems.take(3).joinToString(", ") { LauncherUpdateNotifier.compactFleetTitle(it.title) }
        return NotificationCompat.Builder(context, FaserfNotificationChannelRegistry.CH_FLEET_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_update)
            .setContentTitle(title)
            .setSubText(if (isDe) "Zentraler Updater" else "Central Updater")
            .setContentText(compact)
            .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(title).bigText(body))
            .setContentIntent(openFleetIntent)
            .setGroup(LauncherUpdateNotifier.FLEET_GROUP_KEY)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setSilent(suppressAlert)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .addAction(0, if (isDe) "Updater öffnen" else "Open Updater", openFleetIntent)
    }

    fun buildFleetSummaryNotification(
        context: Context,
        pendingItems: List<ManagedUpdateItem>,
        openFleetIntent: PendingIntent,
        updateAllIntent: PendingIntent?,
        snoozeIntent: PendingIntent,
        isDe: Boolean,
        suppressAlert: Boolean,
    ): NotificationCompat.Builder {
        val title = if (isDe) {
            "${pendingItems.size} Updates im zentralen Updater"
        } else {
            "${pendingItems.size} updates in Central Updater"
        }
        val (displayLines, extraCount) = LauncherUpdateNotifier.buildFleetDisplayLines(pendingItems)
        val extraLabel = if (isDe) "+$extraCount weitere Updates" else "+$extraCount more updates"
        val compactText = pendingItems.take(3).joinToString(", ") {
            "${LauncherUpdateNotifier.compactFleetTitle(it.title)} ${it.latestVersion.removePrefix("v")}".trim()
        }
        val inbox = NotificationCompat.InboxStyle().setBigContentTitle(title)
        displayLines.forEach(inbox::addLine)
        if (extraCount > 0) {
            inbox.addLine(extraLabel)
            inbox.setSummaryText(if (isDe) "+$extraCount weitere" else "+$extraCount more")
        }
        val builder = NotificationCompat.Builder(context, FaserfNotificationChannelRegistry.CH_FLEET_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_update)
            .setContentTitle(title)
            .setSubText(if (isDe) "Zentraler Updater" else "Central Updater")
            .setContentText(compactText)
            .setNumber(pendingItems.size)
            .setStyle(inbox)
            .setContentIntent(openFleetIntent)
            .setGroup(LauncherUpdateNotifier.FLEET_GROUP_KEY)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setSilent(suppressAlert)
            .setPriority(if (suppressAlert) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
        if (updateAllIntent != null) {
            builder.addAction(0, if (isDe) "Alle aktualisieren" else "Update all", updateAllIntent)
        }
        builder.addAction(0, if (isDe) "Updater öffnen" else "Open Updater", openFleetIntent)
        builder.addAction(0, if (isDe) "Später" else "Snooze", snoozeIntent)
        return builder
    }

    fun toInboxEnvelope(pendingItems: List<ManagedUpdateItem>, isDe: Boolean): NotificationEnvelope {
        val title = if (pendingItems.size == 1) {
            val single = pendingItems.first()
            val ver = formatVersionTransition(single)
            if (isDe) "Update verfügbar: ${single.title} $ver".trim() else "Update available: ${single.title} $ver".trim()
        } else {
            if (isDe) "${pendingItems.size} Updates im zentralen Updater" else "${pendingItems.size} updates in Central Updater"
        }
        val message = pendingItems.take(3).joinToString(", ") {
            "${LauncherUpdateNotifier.compactFleetTitle(it.title)} ${it.latestVersion.removePrefix("v")}".trim()
        }
        val details = pendingItems.joinToString("\n\n") { item ->
            val header = "${LauncherUpdateNotifier.compactFleetTitle(item.title)} ${formatVersionTransition(item)}".trim()
            val body = buildChildBigText(item, isDe)
            "• $header\n$body"
        }
        return NotificationEnvelope(
            id = "fleet_updates",
            replaceTag = "fleet_updates",
            topic = "updates",
            title = title,
            message = message,
            badge = if (isDe) "Zentraler Updater" else "Central Updater",
            occurrenceCount = pendingItems.size.coerceAtLeast(1),
            triageTier = TriageTier.NORMAL,
            expandableDetails = details,
            url = "faserf://updates?tab=fleet",
            channel = FaserfNotificationChannelRegistry.CH_FLEET_UPDATES,
            timestampMs = System.currentTimeMillis(),
        )
    }
}
