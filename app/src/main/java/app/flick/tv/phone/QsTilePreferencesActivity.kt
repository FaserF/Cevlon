// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.phone

import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.quicksettings.TileService
import androidx.activity.ComponentActivity

/**
 * Pure intent router mapping press-and-hold (`ACTION_QS_TILE_PREFERENCES`) on any Cevlon
 * Quick Settings tile directly to the matching Android System Settings screen.
 */
object QsTilePreferencesRouter {
    fun resolveSettingsIntents(componentClassName: String): List<String> {
        val simple = componentClassName.substringAfterLast('.')
        return when (simple) {
            "PrivateDnsTileService" -> listOf(
                Settings.ACTION_WIRELESS_SETTINGS,
                Settings.ACTION_WIFI_SETTINGS,
                Settings.ACTION_SETTINGS,
            )
            "AodModeTileService" -> listOf(
                Settings.ACTION_DISPLAY_SETTINGS,
                Settings.ACTION_SETTINGS,
            )
            "TailscaleOnDemandTileService" -> listOf(
                Settings.ACTION_VPN_SETTINGS,
                Settings.ACTION_WIRELESS_SETTINGS,
                Settings.ACTION_SETTINGS,
            )
            "CastToCevlonTileService" -> listOf(
                Settings.ACTION_CAST_SETTINGS,
                Settings.ACTION_DISPLAY_SETTINGS,
                Settings.ACTION_SETTINGS,
            )
            "MusicRecognitionTileService" -> listOf(
                Settings.ACTION_SOUND_SETTINGS,
                Settings.ACTION_SETTINGS,
            )
            "MediaWallpaperTileService" -> listOf(
                Settings.ACTION_DISPLAY_SETTINGS,
                Intent.ACTION_SET_WALLPAPER,
                Settings.ACTION_SETTINGS,
            )
            "AutomationQuickTile1Service",
            "AutomationQuickTile2Service",
            "AutomationQuickTile3Service",
            -> listOf(
                Settings.ACTION_ACCESSIBILITY_SETTINGS,
                Settings.ACTION_SETTINGS,
            )
            "NexScoreQuickTileService" -> listOf(Settings.ACTION_SETTINGS)
            else -> listOf(Settings.ACTION_SETTINGS)
        }
    }
}

/**
 * Handles Android Quick Settings tile press-and-hold by launching the preferred Android Settings screen.
 */
class QsTilePreferencesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val component: ComponentName? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME)
        }
        val targets = QsTilePreferencesRouter.resolveSettingsIntents(component?.className.orEmpty())
        for (action in targets) {
            val target = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val launched = runCatching {
                if (target.resolveActivity(packageManager) != null) {
                    startActivity(target)
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
            if (launched) break
        }
        finish()
    }

    companion object {
        const val ACTION_QS_TILE_PREFERENCES = TileService.ACTION_QS_TILE_PREFERENCES
    }
}
