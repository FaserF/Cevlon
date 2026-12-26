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

    override fun onClick() {
        super.onClick()
        val trigger: () -> Unit = {
            AutomationRuntimeBridge.dispatchQuickTileTapped(slot)
            val msg = if (isGerman()) "Automation $slot ausgeführt" else "Routine $slot triggered"
            mainHandler.post {
                Toast.makeText(this@BaseAutomationQuickTileService, msg, Toast.LENGTH_SHORT).show()
                qsTile?.apply {
                    state = Tile.STATE_ACTIVE
                    updateTile()
                    mainHandler.postDelayed({
                        qsTile?.apply {
                            state = Tile.STATE_INACTIVE
                            updateTile()
                        }
                    }, 350L)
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
