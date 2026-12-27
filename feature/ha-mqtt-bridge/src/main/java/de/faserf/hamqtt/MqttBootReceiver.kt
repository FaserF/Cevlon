package de.faserf.hamqtt

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import de.faserf.common.EcosystemConfigStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MqttBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val isTv = context.packageManager.hasSystemFeature("android.software.leanback")
            if (isTv) {
                // On Android TV, MainActivity.onStart() starts HaMqttBridgeService after the settle
                // window so Home gets full CPU/I/O immediately after boot.
                if (DefaultHomePersistence.isConfigured(context) && !DefaultHomePersistence.isHomeRoleOrDefaultHeld(context)) {
                    val pending = goAsync()
                    val appCtx = context.applicationContext
                    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                        try {
                            DefaultHomePersistence.attemptPrivilegedRestore(context = appCtx)
                        } finally {
                            pending.finish()
                        }
                    }
                }
                return
            }
            val alwaysOn = EcosystemConfigStore.readFastBootstrap(context).alwaysOnFleetBridge
            if (alwaysOn) {
                runCatching { HaMqttBridgeService.start(context) }
            }
            if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
                val pending = goAsync()
                val appCtx = context.applicationContext
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        runCatching {
                            AutomationRuntimeBridge.ensureInitialized(appCtx)
                            AutomationRuntimeBridge.dispatchBootCompleted()
                        }
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }
}
