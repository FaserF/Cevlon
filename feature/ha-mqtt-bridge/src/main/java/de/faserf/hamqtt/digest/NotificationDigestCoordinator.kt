// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.digest

import android.app.Notification
import android.content.Context
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Orchestrates the 100% on-device notification categorization, Snapchat anti-spam grouping,
 * encrypted 24h storage, staged AI summarization, and silent OS digest re-posting.
 */
class NotificationDigestCoordinator(
    private val store: EncryptedNotificationDigestStore,
    private val summarizer: OnDeviceSummarizer = TieredOnDeviceSummarizer(
        aiEnabledProvider = { store.config.value.aiEnabled },
    ),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    val items: StateFlow<List<CapturedNotificationItem>> get() = store.items
    val clusters: StateFlow<List<DigestClusterSummary>> get() = store.clusters
    val config: StateFlow<NotificationDigestConfig> get() = store.config

    /**
     * Evaluates an incoming notification.
     *
     * @return `true` if the raw notification was cancelled/replaced and should NOT be forwarded
     *         to TV or duplicated as a raw badge.
     */
    fun processPosted(service: NotificationListenerService, sbn: StatusBarNotification): Boolean {
        val cfg = store.config.value
        if (!cfg.masterEnabled) return false

        val pkg = sbn.packageName?.trim().orEmpty()
        if (pkg.isEmpty() || pkg == service.packageName || pkg == "android" || pkg == "com.android.systemui") {
            return false
        }
        val notif = sbn.notification ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && notif.channelId == SilentDigestNotifier.CHANNEL_ID) {
            return false
        }
        if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return false
        if (notif.category == Notification.CATEGORY_TRANSPORT) return false
        if ((notif.flags and Notification.FLAG_ONGOING_EVENT) != 0 && notif.category == Notification.CATEGORY_SERVICE) {
            return false
        }
        val extras = notif.extras
        if ((notif.flags and Notification.FLAG_ONGOING_EVENT) != 0) {
            val hasProgress = (extras?.getInt(Notification.EXTRA_PROGRESS_MAX, 0) ?: 0) > 0 ||
                extras?.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false) == true
            val isChronometer = extras?.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) == true
            if (hasProgress || isChronometer) return false
        }
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val text = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?.takeIf { it.isNotBlank() }
            ?: extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()
        if (title.isBlank() && text.isBlank()) return false

        val channelId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) notif.channelId.orEmpty() else ""
        val isOngoing = (notif.flags and Notification.FLAG_ONGOING_EVENT) != 0
        val appLabel = resolveAppLabel(service, pkg)
        if (NotificationNoiseFilter.isBackgroundNoise(
                packageName = pkg,
                appLabel = appLabel,
                title = title,
                text = text,
                channelId = channelId,
                isOngoing = isOngoing,
            )
        ) {
            FaserfLogger.d(TAG, "Filtered background/sync noise from $pkg")
            return false
        }
        val isSnapchat = SnapchatNotificationClassifier.isSnapchat(pkg)
        val snapType = if (isSnapchat) SnapchatNotificationClassifier.classify(title, text, channelId) else null

        // Immediate typing indicator kill for Snapchat Smart Mode.
        if (isSnapchat && cfg.snapchatSmartModeEnabled && snapType == SnapchatEventType.TYPING) {
            cancelSafe(service, sbn.key)
            FaserfLogger.d(TAG, "Dropped Snapchat typing notification")
            return true
        }

        val category = NotificationCategoryClassifier.classify(
            packageName = pkg,
            androidCategory = notif.category,
            title = title,
            text = text,
            snapchatType = snapType,
            vipPackages = cfg.vipPackages,
            vipKeywords = cfg.vipKeywords,
        )
        val sender = if (isSnapchat) {
            SnapchatNotificationClassifier.extractSender(title, text)
        } else {
            title.ifBlank { appLabel }
        }
        val mode = cfg.modeFor(pkg)
        val heldByFocus = de.faserf.hamqtt.dnd.CevlonDndCoordinator.shouldSuppress(
            category = when (category) {
                NotificationDigestCategory.PRIORITY_VIP -> "critical"
                NotificationDigestCategory.MESSAGING -> "chat"
                else -> "general"
            },
            priority = if (category == NotificationDigestCategory.PRIORITY_VIP) 5 else 3,
            sourceKey = "$pkg:$sender",
        )
        val shouldSuppress = category != NotificationDigestCategory.PRIORITY_VIP &&
            (mode != AppShadeMode.PASSIVE_MIRROR || heldByFocus)

        val item = CapturedNotificationItem(
            id = "${pkg}_${sbn.postTime}_${(title + text).hashCode()}",
            key = sbn.key,
            packageName = pkg,
            appLabel = appLabel,
            sender = sender,
            title = title,
            text = text,
            channelId = channelId,
            timestampMs = if (sbn.postTime > 0L) sbn.postTime else System.currentTimeMillis(),
            category = category,
            snapchatType = snapType,
            count = 1,
            isSilenced = shouldSuppress,
        )
        val snapshot = store.record(item)
        val targetClusterKey = NotificationCategoryClassifier.clusterKeyFor(item)

        if (shouldSuppress) {
            cancelSafe(service, sbn.key)
        }

        val appContext = service.applicationContext
        scope.launch {
            val summary = rebuildAndPublishClusters(snapshot, targetClusterKey)
            val pendingCount = store.pendingForSummary().sumOf { it.count.coerceAtLeast(1) }
            de.faserf.hamqtt.dnd.CevlonDndCoordinator.setPendingDigestCount(pendingCount)
            if (shouldSuppress && !heldByFocus && mode == AppShadeMode.REPLACE_WITH_DIGEST && summary != null) {
                SilentDigestNotifier.postOrUpdateCluster(appContext, summary)
            }
        }
        return shouldSuppress
    }

    /** Sweeps already-active notifications when the listener connects (e.g. catches existing Snapchat spam). */
    fun sweepActiveNotifications(service: NotificationListenerService): Int {
        val cfg = store.config.value
        if (!cfg.masterEnabled) return 0
        val active = runCatching { service.activeNotifications }.getOrNull() ?: return 0
        var suppressed = 0
        for (sbn in active) {
            if (SnapchatNotificationClassifier.isSnapchat(sbn.packageName) || cfg.modeFor(sbn.packageName.orEmpty()) != AppShadeMode.PASSIVE_MIRROR) {
                if (processPosted(service, sbn)) suppressed++
            }
        }
        scope.launch { rebuildAndPublishClusters(store.pruneExpiredNow()) }
        return suppressed
    }

    fun refreshSummariesAsync() {
        scope.launch { rebuildAndPublishClusters(store.pruneExpiredNow()) }
    }

    /**
     * Delivers a single Scheduled Summary notification containing only newly held (silenced,
     * non-VIP) items since the last flush, marks them summarized, and resets the pending count.
     */
    fun flushScheduledSummary(context: Context, slotLabel: String = "20:00") {
        val pendingItems = store.pendingForSummary()
        if (pendingItems.isEmpty()) {
            de.faserf.hamqtt.dnd.CevlonDndCoordinator.setPendingDigestCount(0)
            return
        }
        val grouped = pendingItems.groupBy { NotificationCategoryClassifier.clusterKeyFor(it) }
        val built = ArrayList<DigestClusterSummary>(grouped.size)
        val heuristic = HeuristicDigestSummarizer()
        scope.launch {
            for ((key, list) in grouped) {
                if (list.isEmpty()) continue
                val summary = if (store.config.value.aiEnabled) {
                    summarizer.summarize(key, list)
                } else {
                    heuristic.summarize(key, list)
                }
                built.add(summary)
            }
            if (built.isNotEmpty()) {
                val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
                val narrative = if (summarizer is TieredOnDeviceSummarizer) {
                    summarizer.summarizeOverallDigest(built, isDe)
                } else {
                    DigestNarrativeSummary.fallbackFrom(built, isDe)
                }
                SilentDigestNotifier.postScheduledSummary(context, built, slotLabel, narrative)
                store.markSummaryFlushed(pendingItems.map { it.id }.toSet())
            }
            syncPendingDigestCount()
        }
    }

    private fun syncPendingDigestCount() {
        val remaining = store.pendingForSummary().sumOf { it.count.coerceAtLeast(1) }
        de.faserf.hamqtt.dnd.CevlonDndCoordinator.setPendingDigestCount(remaining)
    }

    /** Dismisses the Scheduled Summary notification and marks all pending held items as read. */
    fun markSummaryRead(context: Context) {
        val pendingIds = store.pendingForSummary().map { it.id }.toSet()
        if (pendingIds.isNotEmpty()) {
            store.markSummaryFlushed(pendingIds)
        }
        SilentDigestNotifier.cancelScheduledSummary(context)
        syncPendingDigestCount()
    }

    fun toggleVipPackage(packageName: String) {
        val pkg = packageName.trim().lowercase()
        if (pkg.isEmpty()) return
        updateConfig { cfg ->
            val updated = cfg.vipPackages.toMutableSet()
            val existing = updated.firstOrNull { it.equals(pkg, ignoreCase = true) }
            if (existing != null) updated.remove(existing) else updated.add(pkg)
            cfg.copy(vipPackages = updated)
        }
    }

    fun clearCluster(context: Context, clusterKey: String) {
        store.clearCluster(clusterKey)
        SilentDigestNotifier.cancelCluster(context, clusterKey)
        syncPendingDigestCount()
    }

    fun clearCategory(context: Context, category: NotificationDigestCategory) {
        val keys = store.clusters.value.filter { it.category == category }.map { it.clusterKey }
        store.clearCategory(category)
        SilentDigestNotifier.cancelAll(context, keys)
        syncPendingDigestCount()
    }

    fun clearAll(context: Context) {
        val keys = store.clusters.value.map { it.clusterKey }
        store.clearAll()
        SilentDigestNotifier.cancelAll(context, keys)
        syncPendingDigestCount()
    }

    fun setAppShadeMode(packageName: String, mode: AppShadeMode) {
        store.setAppShadeMode(packageName, mode)
    }

    fun updateConfig(transform: (NotificationDigestConfig) -> NotificationDigestConfig) {
        store.updateConfig(transform)
        refreshSummariesAsync()
    }

    private suspend fun rebuildAndPublishClusters(
        allItems: List<CapturedNotificationItem>,
        updatedClusterKey: String? = null,
    ): DigestClusterSummary? {
        val grouped = allItems.groupBy { NotificationCategoryClassifier.clusterKeyFor(it) }
        val built = ArrayList<DigestClusterSummary>(grouped.size)
        var targetSummary: DigestClusterSummary? = null
        for ((key, list) in grouped) {
            if (list.isEmpty()) continue
            val summary = summarizer.summarize(key, list)
            built.add(summary)
            if (key == updatedClusterKey) targetSummary = summary
        }
        store.publishClusters(built)
        return targetSummary
    }

    private fun cancelSafe(service: NotificationListenerService, key: String) {
        runCatching { service.cancelNotification(key) }
            .onFailure { err -> FaserfLogger.d(TAG, "cancelNotification failed for $key: ${err.message}") }
    }

    private fun resolveAppLabel(context: Context, pkg: String): String =
        if (SnapchatNotificationClassifier.isSnapchat(pkg)) {
            "Snapchat"
        } else {
            runCatching {
                context.packageManager.getApplicationLabel(
                    context.packageManager.getApplicationInfo(pkg, 0),
                ).toString()
            }.getOrDefault(pkg.substringAfterLast('.'))
        }

    companion object {
        private const val TAG = "NotifDigestCoordinator"

        @Volatile
        private var instance: NotificationDigestCoordinator? = null

        fun get(context: Context): NotificationDigestCoordinator =
            instance ?: synchronized(this) {
                instance ?: NotificationDigestCoordinator(
                    store = EncryptedNotificationDigestStore.get(context.applicationContext),
                ).also { instance = it }
            }
    }
}
