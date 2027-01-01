// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import de.faserf.notify.android.FaserfNotificationChannelRegistry

/** Connection state snapshot displayed in the quiet `IMPORTANCE_MIN` MQTT bridge notification. */
enum class BridgeConnectionState {
    CONNECTED,
    CELLULAR_SLEEP,
    RECONNECTING,
    OFFLINE,
}

/**
 * Formats and builds the quiet (`IMPORTANCE_MIN`) Home Assistant MQTT Bridge status notification
 * with live broker telemetry and `Reconnect` / `Sync` quick actions.
 */
object HaMqttBridgeNotificationHelper {
    const val ACTION_RECONNECT = "de.faserf.hamqtt.ACTION_BRIDGE_RECONNECT"
    const val ACTION_SYNC = "de.faserf.hamqtt.ACTION_BRIDGE_SYNC"
    const val NOTIF_ID = 4201
    const val GROUP_KEY = "cevlon_bridge"
    @Volatile private var lastNotifiedKey: String? = null

    internal fun buildNotificationDedupKey(
        state: BridgeConnectionState,
        brokerHost: String,
        entityCount: Int,
        companionConnected: Boolean,
        isDe: Boolean,
    ): String = "${state.name}|${brokerHost.trim()}|$entityCount|$companionConnected|$isDe"

    internal fun resetDedupForTest() {
        lastNotifiedKey = null
    }

    fun formatTitleAndBody(
        state: BridgeConnectionState,
        brokerHost: String,
        entityCount: Int,
        companionConnected: Boolean,
        isDe: Boolean,
    ): Pair<String, String> {
        val host = brokerHost.trim().ifBlank { "Home Assistant" }
        return when (state) {
            BridgeConnectionState.CONNECTED -> {
                val title = if (isDe) "Verbunden · $host" else "Connected · $host"
                val ent = if (entityCount > 0) {
                    if (isDe) "$entityCount Entitäten" else "$entityCount entities"
                } else {
                    if (isDe) "MQTT aktiv" else "MQTT active"
                }
                val comp = if (companionConnected) "Companion OK" else "MQTT Bridge"
                title to "$ent · $comp"
            }
            BridgeConnectionState.CELLULAR_SLEEP -> {
                val title = if (isDe) "Standby (Mobilfunk-Schlaf)" else "Standby (Cellular Sleep)"
                val body = if (isDe) "Push-Wake aktiv · $host" else "Push-wake active · $host"
                title to body
            }
            BridgeConnectionState.RECONNECTING -> {
                val title = if (isDe) "Verbindung wird aufgebaut…" else "Reconnecting…"
                val body = if (isDe) "Broker: $host" else "Last broker: $host"
                title to body
            }
            BridgeConnectionState.OFFLINE -> {
                val title = if (isDe) "Bridge getrennt" else "Bridge offline"
                val body = if (isDe) "Tippen zum Prüfen · $host" else "Tap to check · $host"
                title to body
            }
        }
    }

    fun buildNotification(
        context: Context,
        state: BridgeConnectionState,
        brokerHost: String,
        entityCount: Int,
        companionConnected: Boolean,
        isDe: Boolean = NotificationUxHelpers.isGermanLocale(),
    ): Notification {
        val ch = FaserfNotificationChannelRegistry.ensureChannel(
            context,
            FaserfNotificationChannelRegistry.CH_SYS_BRIDGE,
            isGerman = isDe,
        )
        val (title, body) = formatTitleAndBody(state, brokerHost, entityCount, companionConnected, isDe)
        val reconnectPi = PendingIntent.getBroadcast(
            context,
            NOTIF_ID + 1,
            Intent(context, BridgeNotificationActionReceiver::class.java).setAction(ACTION_RECONNECT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val syncPi = PendingIntent.getBroadcast(
            context,
            NOTIF_ID + 2,
            Intent(context, BridgeNotificationActionReceiver::class.java).setAction(ACTION_SYNC),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, ch)
            .setSmallIcon(NotificationUxHelpers.resolveCategoryIcon(context, "bridge"))
            .setContentTitle(title)
            .setSubText("Home Assistant MQTT")
            .setContentText(body)
            .setContentIntent(NotificationUxHelpers.deepLinkIntent(context, "faserf-app://settings", NOTIF_ID))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setGroup(GROUP_KEY)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .addAction(0, if (isDe) "Neu verbinden" else "Reconnect", reconnectPi)
            .addAction(0, "Sync", syncPi)
            .build()
    }

    fun updateNotification(
        context: Context,
        state: BridgeConnectionState,
        brokerHost: String,
        entityCount: Int,
        companionConnected: Boolean,
    ) {
        val isDe = NotificationUxHelpers.isGermanLocale()
        val key = buildNotificationDedupKey(state, brokerHost, entityCount, companionConnected, isDe)
        if (key == lastNotifiedKey) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching {
            nm.notify(NOTIF_ID, buildNotification(context, state, brokerHost, entityCount, companionConnected, isDe))
        }.onSuccess {
            lastNotifiedKey = key
        }
    }

    /** Evaluates current bridge telemetry and refreshes the quiet foreground notification. */
    fun refresh(
        context: Context,
        mqttConnected: Boolean,
        companionConnected: Boolean,
        mqttHost: String,
        haUrl: String,
        overrideState: BridgeConnectionState? = null,
    ) {
        val isCellularSleep = !mqttConnected &&
            !context.packageManager.hasSystemFeature("android.software.leanback") &&
            (HaMqttUnifiedControlHelper.unifiedPushRegisteredProvider?.invoke(context) == true)
        val state = overrideState ?: when {
            mqttConnected -> BridgeConnectionState.CONNECTED
            isCellularSleep -> BridgeConnectionState.CELLULAR_SLEEP
            mqttHost.isNotBlank() -> BridgeConnectionState.RECONNECTING
            else -> BridgeConnectionState.OFFLINE
        }
        val host = mqttHost.ifBlank {
            haUrl.removePrefix("https://").removePrefix("http://").substringBefore('/')
        }
        updateNotification(context, state, host, entityCount = 0, companionConnected = companionConnected)
    }
}

/** Handles `Reconnect` and `Sync` quick actions on the MQTT bridge notification. */
class BridgeNotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            HaMqttBridgeNotificationHelper.ACTION_RECONNECT -> HaMqttBridgeService.requestWakeBurst(context)
            HaMqttBridgeNotificationHelper.ACTION_SYNC -> HaMqttBridgeService.requestImmediateSync()
        }
    }
}
