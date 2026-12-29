// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android Quick Settings Tile ("Cast to Cevlon") allowing one-tap system-wide Screen + Internal Audio
 * casting from ANY app on the phone to the paired/last Linux TV OS, HA Add-on, or Android TV receiver.
 */
class CastToCevlonTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        syncTileState()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        if (isCasting.get()) {
            val stopIntent = Intent(this, PhoneCastService::class.java).setAction(PhoneCastService.ACTION_STOP)
            startService(stopIntent)
            isCasting.set(false)
            syncTileState()
            return
        }
        val consent = Intent(this, ScreenCastConsentActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                TILE_REQUEST_CODE,
                consent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(consent)
        }
    }

    private fun syncTileState() {
        val tile = qsTile ?: return
        val active = isCasting.get()
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Cast to Cevlon"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (active) "Mirroring active" else "Tap to mirror screen"
        }
        tile.updateTile()
    }

    companion object {
        private const val TILE_REQUEST_CODE = 8766
        val isCasting = AtomicBoolean(false)
    }
}
