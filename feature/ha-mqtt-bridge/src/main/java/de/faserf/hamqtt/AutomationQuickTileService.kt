// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import de.faserf.common.EcosystemConfigStore

/**
 * Base Quick Settings Tile triggering a configurable Automation/Routine slot (`1..3`).
 */
abstract class BaseAutomationQuickTileService(private val slot: Int) : TileService() {
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun isGerman(): Boolean {
        val cfg = runCatching { EcosystemConfigStore.get(this).current }.getOrNull()
        val sysLang = resources.configuration.locales[0]?.language.orEmpty()
        val effective = cfg?.appLanguage?.takeIf { it.isNotBlank() && !it.equals("system", ignoreCase = true) } ?: sysLang
        return effective.startsWith("de", ignoreCase = true)
    }

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = if (isGerman()) "Automation $slot" else "Routine $slot"
            updateTile()
        }
    }

    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val trigger: () -> Unit = {
            val handled = AutomationRuntimeBridge.engine != null
            if (handled) {
                AutomationRuntimeBridge.dispatchQuickTileTapped(slot)
            } else {
                val open = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("faserf-app://routines?tile=$slot"))
                    .setPackage(packageName)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                val target = open.takeIf { it.resolveActivity(packageManager) != null }
                    ?: packageManager.getLaunchIntentForPackage(packageName)
                if (target != null) {
                    runCatching {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            val pi = android.app.PendingIntent.getActivity(this, 4500 + slot, target, android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
                            startActivityAndCollapse(pi)
                        } else {
                            @Suppress("DEPRECATION")
                            startActivityAndCollapse(target)
                        }
                    }
                }
            }
            val msg = if (isGerman()) "Automation $slot ausgeführt" else "Routine $slot triggered"
            mainHandler.post {
                if (handled) Toast.makeText(this@BaseAutomationQuickTileService, msg, Toast.LENGTH_SHORT).show()
                qsTile?.apply {
                    state = Tile.STATE_ACTIVE
                    updateTile()
                    mainHandler.postDelayed({ qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() } }, 350L)
                }
            }
            Unit
        }
        if (isLocked) unlockAndRun(trigger) else trigger()
    }
}

class AutomationQuickTile1Service : BaseAutomationQuickTileService(1)
class AutomationQuickTile2Service : BaseAutomationQuickTileService(2)
class AutomationQuickTile3Service : BaseAutomationQuickTileService(3)
