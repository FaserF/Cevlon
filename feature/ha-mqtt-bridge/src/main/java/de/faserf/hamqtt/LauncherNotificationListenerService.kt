package de.faserf.hamqtt

import android.app.UiModeManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.media.session.MediaSessionManager
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import de.faserf.common.FaserfLogger
import de.faserf.notify.redroid.RedroidNotificationTranslator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ActiveMediaSnapshot(
    val state: String = "idle",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val packageName: String = "",
    val artworkUri: String = "",
    val artworkBitmap: Bitmap? = null,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val canSkipNext: Boolean = true,
    val canSkipPrev: Boolean = true,
    val mediaHubActive: Boolean = false,
    val isRetained: Boolean = false,
    val isResumableFromRetention: Boolean = false,
    val updatedAtMs: Long = 0L,
    val sessionFingerprint: String = "",
) {
    val isActive: Boolean
        get() = (state == "playing" || state == "paused" || (state == "stopped" && isRetained)) &&
            (title.isNotBlank() || packageName.isNotBlank())
}

data class PhoneNotificationBadge(
    val packageName: String,
    val count: Int,
    val title: String,
    val text: String,
    val key: String,
    val contentIntent: android.app.PendingIntent?,
)

/**
 * Tracks active MediaSession playback state, Play Store update notifications,
 * Android 16/17 Promoted Ongoing Live Updates, and live per-package notification
 * badges/previews for the smartphone launcher.
 */
class LauncherNotificationListenerService : NotificationListenerService() {
    private var sessionsListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        registerSessionsListener()
        // Offload active-notification sweeps & IPC off the main looper to prevent TV frame stalls.
        ioScope.launch {
            runCatching {
                NotificationHiderEngine.sweepActiveNotifications(this@LauncherNotificationListenerService)
                de.faserf.hamqtt.digest.NotificationDigestCoordinator.get(this@LauncherNotificationListenerService).sweepActiveNotifications(this@LauncherNotificationListenerService)
                refreshMediaSession(this@LauncherNotificationListenerService)
                refreshBadges(this@LauncherNotificationListenerService)
                MessagingNotificationBridge.refreshFrom(this@LauncherNotificationListenerService)
            }.onFailure { FaserfLogger.d("NotifListener", "Listener connect sweep skipped: ${it.message}") }
        }
    }

    override fun onListenerDisconnected() {
        unregisterSessionsListener()
        super.onListenerDisconnected()
    }

    private fun registerSessionsListener() {
        val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        unregisterSessionsListener()
        val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            updateFromControllers(controllers.orEmpty())
        }
        val cn = ComponentName(this, LauncherNotificationListenerService::class.java)
        runCatching {
            msm.addOnActiveSessionsChangedListener(listener, cn)
            sessionsListener = listener
        }.onFailure {
            FaserfLogger.d("NotifListener", "ActiveSessions listener failed: ${it.message}")
        }
    }

    private fun unregisterSessionsListener() {
        val listener = sessionsListener ?: return
        val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
        runCatching { msm?.removeOnActiveSessionsChangedListener(listener) }
        sessionsListener = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        ioScope.launch {
            runCatching { handleNotificationPosted(posted) }
                .onFailure { FaserfLogger.d("NotifListener", "Notification posted handling skipped: ${it.message}") }
        }
    }

    private fun handleNotificationPosted(sbn: StatusBarNotification) {
        val notif = sbn.notification
        if (sbn.packageName == packageName &&
            isSystemAutoGroupSummary(
                notificationId = sbn.id,
                tag = sbn.tag,
                groupKey = notif?.group,
                flags = notif?.flags ?: 0,
            )
        ) {
            FaserfLogger.d(
                "NotifListener",
                "Ignoring system auto-group summary channel=${notif?.channelId.orEmpty()} id=${sbn.id} tag=${sbn.tag.orEmpty()} flags=${notif?.flags ?: 0}",
            )
            return
        }
        de.faserf.notify.android.FaserfNotificationIntegrityGuard.inspectLiveOwnNotification(sbn, packageName) { finding ->
            FaserfLogger.anomaly(
                anomalyType = finding.anomalyType,
                source = "NotificationIntegrity",
                message = finding.detail,
                details = mapOf(
                    "channel" to finding.channelId,
                    "id" to finding.notificationId.toString(),
                    "tag" to sbn.tag.orEmpty(),
                    "group" to notif?.group.orEmpty(),
                ),
            )
            if (finding.isGroupSummary) {
                runCatching { cancelNotification(sbn.key) }
            }
        }
        if (NotificationHiderEngine.evaluateAndSuppress(this, sbn)) return
        val digestSuppressed = de.faserf.hamqtt.digest.NotificationDigestCoordinator.get(this).processPosted(this, sbn)
        val pkg = sbn.packageName ?: return
        if (pkg == "com.android.vending") {
            val extras = sbn.notification?.extras
            val title = extras?.getCharSequence("android.title")?.toString().orEmpty()
            val text = extras?.getCharSequence("android.text")?.toString().orEmpty()
            if (title.contains("update", ignoreCase = true) || text.contains("update", ignoreCase = true) ||
                title.contains("Aktualisier", ignoreCase = true) || text.contains("Aktualisier", ignoreCase = true)
            ) {
                lastPlayStoreUpdateNotice = "$title $text".trim()
            }
        }
        refreshBadges(this)
        val notifExtras = sbn.notification?.extras
        val notifBody = "${notifExtras?.getCharSequence("android.title")?.toString().orEmpty()} ${notifExtras?.getCharSequence("android.text")?.toString().orEmpty()}".trim()
        GoogleClockAlarmMonitor.onNotificationPosted(sbn)
        AutomationSystemMonitors.onNotificationEvent(pkg, notifBody, posted = true)
        if (pkg != packageName && notifBody.isNotBlank()) AutomationRuntimeBridge.dispatchNotification(pkg, notifBody)
        val curMedia = media.value
        if (curMedia.isActive && sbn.notification?.category == android.app.Notification.CATEGORY_TRANSPORT) {
            refreshMediaSession(this)
            AutomationRuntimeBridge.dispatchMediaMetadata(curMedia.title, curMedia.artist)
        }
        CallSynergyDetector.onNotificationPosted(sbn)
        MessagingNotificationBridge.onNotificationPosted(sbn)
        val plConfig = de.faserf.hamqtt.phonelink.PhoneLinkConfigStore(this)
        if (pkg !in plConfig.mutedPackages) {
            val obj = NotificationActionHelper.sbnToJson(this, sbn)
            if (obj.optString("title").isNotBlank() || obj.optString("text").isNotBlank()) {
                val deviceId = de.faserf.common.EcosystemConfigStore.get(this).current.deviceId
                val isTvMode = (getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)
                    ?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
                val source = if (RedroidNotificationTranslator.isRedroidDeviceId(deviceId)) "redroid" else "native"
                obj.put("source", source)
                if (deviceId.isNotBlank()) obj.put("source_device_id", deviceId)
                if (isTvMode) {
                    obj.put("tv", org.json.JSONObject().put("suppress_stock_toast", true))
                    obj.put("suppress_stock_toast", true)
                }
                de.faserf.hamqtt.phonelink.PhoneLinkEventBus.emit("notification_posted", obj)
            }
        }
        if (!digestSuppressed) {
            maybeForwardToTv(sbn)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        ioScope.launch {
            runCatching {
                if (sbn != null) {
                    GoogleClockAlarmMonitor.onNotificationRemoved(sbn)
                    val title = sbn.notification?.extras?.getCharSequence("android.title")?.toString().orEmpty()
                    AutomationSystemMonitors.onNotificationEvent(sbn.packageName.orEmpty(), title, posted = false)
                    CallSynergyDetector.onNotificationRemoved(sbn)
                    MessagingNotificationBridge.onNotificationRemoved(sbn.key)
                    de.faserf.hamqtt.digest.NotificationDigestCoordinator.get(this@LauncherNotificationListenerService).onOsNotificationRemoved(sbn.key)
                    de.faserf.hamqtt.phonelink.PhoneLinkEventBus.emit(
                        "notification_removed",
                        org.json.JSONObject().put("key", sbn.key).put("pkg", sbn.packageName.orEmpty()),
                    )
                }
                refreshBadges(this@LauncherNotificationListenerService)
            }.onFailure { FaserfLogger.d("NotifListener", "Notification removed handling skipped: ${it.message}") }
        }
    }

    private fun maybeForwardToTv(sbn: android.service.notification.StatusBarNotification) {
        val cfg = de.faserf.common.EcosystemConfigStore.get(this).current
        if (!cfg.forwardPhoneNotificationsToTv || cfg.pairedTvDeviceId.isBlank()) return
        if (!de.faserf.common.DeviceModeHelper.isPhoneMode(this, cfg.formFactorOverride)) return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName || pkg == "android" || pkg == "com.android.systemui") return
        val notif = sbn.notification ?: return
        if ((notif.flags and android.app.Notification.FLAG_ONGOING_EVENT) != 0) return
        val allow = cfg.forwardedAppAllowlist.split(',').map { it.trim() }.filter { it.isNotBlank() }.toSet()
        if (allow.isNotEmpty() && pkg !in allow) return
        val extras = notif.extras ?: return
        val title = extras.getCharSequence("android.title")?.toString().orEmpty().trim()
        val text = extras.getCharSequence("android.text")?.toString().orEmpty().trim()
        if (title.isBlank() && text.isBlank()) return
        val appLabel = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg.substringAfterLast('.'))
        val deviceId = cfg.deviceId.ifBlank { Build.MODEL.orEmpty() }
        val source = if (RedroidNotificationTranslator.isRedroidDeviceId(deviceId)) "redroid" else "phone_mirror"
        val body = org.json.JSONObject()
            .put("title", "$appLabel: $title".take(100))
            .put("message", text.take(240))
            .put("source", source)
            .put("source_device_id", deviceId)
            .put("duration", 7)
            .toString()
        HaMqttBridgeService.publishToPairedTv("notify/command", body)
    }

    override fun onDestroy() {
        unregisterSessionsListener()
        ioScope.cancel()
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        var instance: LauncherNotificationListenerService? = null
            private set

        @Volatile
        var lastPlayStoreUpdateNotice: String = ""

        val media: StateFlow<ActiveMediaSnapshot> get() = MediaSessionTracker.media

        private val _badges = MutableStateFlow<Map<String, PhoneNotificationBadge>>(emptyMap())
        val badges: StateFlow<Map<String, PhoneNotificationBadge>> = _badges.asStateFlow()

        private val _liveUpdates = MutableStateFlow<List<LiveUpdateNotification>>(emptyList())
        val liveUpdates: StateFlow<List<LiveUpdateNotification>> = _liveUpdates.asStateFlow()

        fun refreshBadges(service: NotificationListenerService? = instance) {
            val active = service?.let { runCatching { it.activeNotifications }.getOrNull() }
            if (active == null) {
                if (service == null) {
                    _badges.value = emptyMap()
                    _liveUpdates.value = emptyList()
                }
                return
            }
            val ownPkg = service.packageName
            val hiderStore = NotificationHiderStore.get(service)
            val grouped = LinkedHashMap<String, MutableList<StatusBarNotification>>()
            val ongoingChips = mutableListOf<LiveUpdateNotification>()
            val appLabels = HashMap<String, String>()
            for (sbn in active) {
                val pkg = sbn.packageName ?: continue
                if (pkg == ownPkg || pkg == "android" || pkg == "com.android.systemui") continue
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && sbn.notification?.channelId == de.faserf.hamqtt.digest.SilentDigestNotifier.CHANNEL_ID) continue
                if (NotificationHiderEngine.shouldHide(hiderStore, sbn)) continue
                val n = sbn.notification ?: continue
                if ((n.flags and android.app.Notification.FLAG_GROUP_SUMMARY) != 0) continue
                val isOngoing = (n.flags and android.app.Notification.FLAG_ONGOING_EVENT) != 0
                val extras = n.extras
                val title = extras?.getCharSequence("android.title")?.toString().orEmpty().trim()
                val text = extras?.getCharSequence("android.text")?.toString().orEmpty().trim()
                if (isOngoing && n.category != android.app.Notification.CATEGORY_TRANSPORT) {
                    val label = appLabels.getOrPut(pkg) {
                        runCatching {
                            service.packageManager.getApplicationLabel(
                                service.packageManager.getApplicationInfo(pkg, 0),
                            ).toString()
                        }.getOrDefault(pkg.substringAfterLast('.'))
                    }
                    LiveUpdateParser.parseStatusBarNotification(sbn, label)?.let(ongoingChips::add)
                }
                if (isOngoing && title.isBlank() && text.isBlank()) continue
                if (isOngoing && (n.category == android.app.Notification.CATEGORY_SERVICE || n.category == android.app.Notification.CATEGORY_TRANSPORT)) continue
                grouped.getOrPut(pkg) { mutableListOf() }.add(sbn)
            }
            val next = LinkedHashMap<String, PhoneNotificationBadge>(grouped.size)
            for ((pkg, list) in grouped) {
                val latest = list.maxByOrNull { it.postTime } ?: continue
                val extras = latest.notification?.extras
                next[pkg] = PhoneNotificationBadge(
                    packageName = pkg,
                    count = list.size,
                    title = extras?.getCharSequence("android.title")?.toString().orEmpty().trim(),
                    text = extras?.getCharSequence("android.text")?.toString().orEmpty().trim(),
                    key = latest.key,
                    contentIntent = latest.notification?.contentIntent,
                )
            }
            _badges.value = next
            _liveUpdates.value = LiveUpdateParser.rankAndDedupe(ongoingChips, limit = LiveUpdateParser.DEFAULT_LIMIT)
        }

        fun dismissBadgeNotification(key: String): Boolean {
            val svc = instance ?: return false
            return runCatching {
                svc.cancelNotification(key)
                true
            }.getOrDefault(false)
        }

        fun sweepHiddenNotifications(): Int =
            instance?.let { NotificationHiderEngine.sweepActiveNotifications(it) } ?: 0

        fun activeNotificationCandidates(): List<ActiveNotificationCandidate> =
            instance?.let { NotificationHiderEngine.listActiveCandidates(it) }.orEmpty()

        private fun updateFromControllers(controllers: List<android.media.session.MediaController>): android.media.session.MediaController? =
            MediaSessionTracker.updateFromControllers(controllers)

        fun dismissCurrentMedia() = MediaSessionTracker.dismissCurrentMedia()

        fun refreshMediaSession(context: Context): android.media.session.MediaController? =
            MediaSessionTracker.refreshMediaSession(context)

        fun openActiveApp(context: Context): Boolean =
            MediaSessionTracker.openActiveApp(context)

        fun sendTransportCommand(context: Context, command: String, seekMs: Long = 0L): Boolean =
            MediaSessionTracker.sendTransportCommand(context, command, seekMs)

        fun seekByDelta(context: Context, deltaMs: Long): Boolean =
            MediaSessionTracker.seekByDelta(context, deltaMs)

        fun setPlaybackSpeed(context: Context, speed: Float): Boolean =
            MediaSessionTracker.setPlaybackSpeed(context, speed)

        internal const val RANKER_GROUP_KEY = "ranker_group"
        internal const val RANKER_BUNDLE_KEY = "ranker_bundle"

        // Matches hidden android.app.Notification.FLAG_AUTOGROUP_SUMMARY.
        internal const val FLAG_AUTOGROUP_SUMMARY = 0x00000400

        internal fun isSystemAutoGroupSummary(
            notificationId: Int,
            tag: String?,
            groupKey: String?,
            flags: Int,
        ): Boolean {
            if ((flags and android.app.Notification.FLAG_GROUP_SUMMARY) == 0) return false
            if ((flags and FLAG_AUTOGROUP_SUMMARY) != 0) return true
            val isRankerGroup = tag == RANKER_GROUP_KEY ||
                groupKey == RANKER_GROUP_KEY ||
                tag == RANKER_BUNDLE_KEY ||
                groupKey == RANKER_BUNDLE_KEY
            val isSystemSummaryId = notificationId == 0 || notificationId == 1 || notificationId == Int.MAX_VALUE
            return isRankerGroup || (isSystemSummaryId && !tag.orEmpty().startsWith("group:"))
        }
    }
}
