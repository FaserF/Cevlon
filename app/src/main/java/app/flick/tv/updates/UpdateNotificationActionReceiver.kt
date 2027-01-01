// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.launch

/**
 * Handles Snooze 24h, Skip Version, and ADB-triggerable `ACTION_SELF_UPDATE` broadcasts.
 * `ACTION_SELF_UPDATE` accepts ZERO external URL/APK extras — it strictly enqueues the
 * verified GitHub Releases self-update pipeline in [LauncherOtaBackgroundWorker].
 */
class UpdateNotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_SELF_UPDATE -> {
                FaserfLogger.i("SelfUpdate", "CEVLON_SELF_UPDATE_TRIGGERED via broadcast")
                LauncherOtaBackgroundWorker.writeSelfUpdateStatus(
                    context = context,
                    state = "triggered",
                    fromVersion = runCatching {
                        context.packageManager.getPackageInfo(context.packageName, 0).versionName
                    }.getOrNull().orEmpty(),
                    targetVersion = "",
                    engine = "workmanager",
                    message = "Broadcast received; enqueueing verified self-update check.",
                )
                val data = Data.Builder()
                    .putBoolean(LauncherOtaBackgroundWorker.KEY_FORCE, true)
                    .putBoolean(LauncherOtaBackgroundWorker.KEY_BYPASS_COOLDOWN, true)
                    .putBoolean(LauncherOtaBackgroundWorker.KEY_AUTO_INSTALL, true)
                    .putBoolean(LauncherOtaBackgroundWorker.KEY_IGNORE_PLAYBACK, true)
                    .build()
                val req = OneTimeWorkRequestBuilder<LauncherOtaBackgroundWorker>()
                    .setInputData(data)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .build()
                WorkManager.getInstance(context.applicationContext)
                    .enqueueUniqueWork(SELF_UPDATE_WORK_NAME, ExistingWorkPolicy.REPLACE, req)
            }
            LauncherUpdateNotifier.ACTION_SNOOZE_24H -> LauncherUpdateNotifier.handleSnooze(context)
            LauncherUpdateNotifier.ACTION_SKIP_VERSION -> {
                val version = intent.getStringExtra(LauncherUpdateNotifier.EXTRA_VERSION).orEmpty()
                LauncherUpdateNotifier.handleSkip(context, version)
            }
            LauncherUpdateNotifier.ACTION_UPDATE_SINGLE -> {
                val app = context.applicationContext
                val itemId = intent.getStringExtra(LauncherUpdateNotifier.EXTRA_ITEM_ID).orEmpty().trim()
                if (itemId.isNotEmpty()) {
                    val fleet = de.faserf.hamqtt.FleetUpdateOrchestrator.getOrCreate(app)
                    val target = fleet.localItemsSnapshot().firstOrNull { it.id == itemId }
                    if (target != null) {
                        val pending = goAsync()
                        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                            try {
                                LauncherUpdateNotifier.publishFleetProgressLiveUpdate(app, 1, 1, target.title, 20)
                                val ok = runCatching { fleet.runUpdate(target).ok }.getOrDefault(false)
                                LauncherUpdateNotifier.endFleetProgressLiveUpdate(app, if (ok) 1 else 0, 1)
                                LauncherUpdateNotifier.clearFleetDedupe(app)
                                val remaining = fleet.localItemsSnapshot().filter { it.hasUpdate && (!ok || it.id != itemId) }
                                LauncherUpdateNotifier.notifyFleetUpdates(app, remaining)
                            } finally {
                                pending.finish()
                            }
                        }
                    }
                } else {
                    de.faserf.hamqtt.HaMqttBridgeService.start(app, force = true)
                }
            }
            LauncherUpdateNotifier.ACTION_UPDATE_ALL -> {
                val app = context.applicationContext
                val fleet = de.faserf.hamqtt.FleetUpdateOrchestrator.getOrCreate(app)
                val items = fleet.localItemsSnapshot().filter { it.hasUpdate && (it.downloadUrl.isNotBlank() || it.supportsRemoteTrigger) }
                if (items.isNotEmpty()) {
                    val pending = goAsync()
                    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                        try {
                            var ok = 0
                            val failedIds = mutableSetOf<String>()
                            items.forEachIndexed { idx, item ->
                                LauncherUpdateNotifier.publishFleetProgressLiveUpdate(app, idx + 1, items.size, item.title, 15)
                                val done = runCatching { fleet.runUpdate(item).ok }.getOrDefault(false)
                                if (done) ok++ else failedIds.add(item.id)
                                LauncherUpdateNotifier.publishFleetProgressLiveUpdate(app, idx + 1, items.size, item.title, 100)
                            }
                            if (failedIds.isEmpty()) {
                                LauncherUpdateNotifier.dismissFleet(app)
                            } else {
                                LauncherUpdateNotifier.clearFleetDedupe(app)
                                val remaining = fleet.localItemsSnapshot().filter { it.hasUpdate && it.id in failedIds }
                                LauncherUpdateNotifier.notifyFleetUpdates(app, remaining)
                            }
                            LauncherUpdateNotifier.endFleetProgressLiveUpdate(app, ok, items.size)
                        } finally {
                            pending.finish()
                        }
                    }
                } else {
                    // Android 12+ forbids notification-trampoline startActivity from BroadcastReceiver;
                    // start bridge in background instead (notification already has a direct PendingIntent.getActivity button).
                    de.faserf.hamqtt.HaMqttBridgeService.start(app, force = true)
                }
            }
        }
    }

    companion object {
        const val ACTION_SELF_UPDATE = "de.faserf.cevlon.action.SELF_UPDATE"
        const val SELF_UPDATE_WORK_NAME = "cevlon_triggered_self_update"
    }
}
