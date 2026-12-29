// SPDX-License-Identifier: MIT
package app.flick.tv.widgets.glance

import android.content.Context
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import de.faserf.widgetglance.Android18GlanceCompat
import java.util.concurrent.TimeUnit

/**
 * Publishes live Glance widget previews into the Android 15–18 system widget picker
 * once per app startup (reflection-safe on compileSdk 37.2).
 */
class GlanceWidgetPreviewWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (Build.VERSION.SDK_INT < 35) return Result.success()
        val receivers = listOf(
            CevlonAtAGlanceWidgetReceiver::class.java,
            CevlonWeatherGlanceWidgetReceiver::class.java,
            CevlonLiveUpdatesGlanceWidgetReceiver::class.java,
            CevlonHomeControlsGlanceWidgetReceiver::class.java,
        )
        receivers.forEach { receiver ->
            runCatching {
                Android18GlanceCompat.publishLiveWidgetPreview(applicationContext, receiver)
            }
        }
        return Result.success()
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "cevlon_glance_widget_previews"

        fun scheduleStartup(context: Context) {
            if (Build.VERSION.SDK_INT < 35) return
            val request = OneTimeWorkRequestBuilder<GlanceWidgetPreviewWorker>()
                .setInitialDelay(10L, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.KEEP, request)
        }
    }
}
