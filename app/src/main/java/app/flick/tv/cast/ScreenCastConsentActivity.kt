// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import app.flick.tv.FlickApplication
import de.faserf.common.FaserfLogger

/**
 * Translucent Activity launched by [CastToCevlonTileService] to request Android `MediaProjection`
 * consent and start [PhoneCastService] towards the configured Cevlon receiver.
 */
class ScreenCastConsentActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mgr == null) {
            finish()
            return
        }
        @Suppress("DEPRECATION")
        startActivityForResult(mgr.createScreenCaptureIntent(), REQUEST_PROJECTION)
    }

    @Deprecated("Using standard Activity result API for translucent consent host")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PROJECTION && resultCode == RESULT_OK && data != null) {
            val targetName = (applicationContext as? FlickApplication)
                ?.ecosystem?.configStore?.current?.pairedTvDeviceId
                ?.takeIf { it.isNotBlank() } ?: "Cevlon TV"
            val svc = Intent(this, PhoneCastService::class.java).apply {
                putExtra(PhoneCastService.EXTRA_TARGET_NAME, targetName)
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svc)
            } else {
                startService(svc)
            }
            CastToCevlonTileService.isCasting.set(true)
            FaserfLogger.i(TAG, "Started PhoneCastService screen mirror toward $targetName")
        }
        finish()
    }

    companion object {
        private const val TAG = "ScreenCastConsent"
        private const val REQUEST_PROJECTION = 8767
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_RESULT_DATA = "projection_result_data"
    }
}
