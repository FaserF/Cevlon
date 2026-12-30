// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.widget.Toast
import app.flick.tv.phone.PhoneSystemActions
import de.faserf.hamqtt.LiveUpdateNotification

/** Safe Android intent launchers for Cevlon Hub pills and cards. */
internal object DiscoverHubIntentHelpers {
    fun openCalendar(context: Context, german: Boolean) {
        val uri = CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build()
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            Toast.makeText(
                context,
                if (german) "Keine Kalender-App verfügbar" else "No calendar app available",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    fun openAlarms(context: Context, german: Boolean) {
        runCatching {
            context.startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            Toast.makeText(
                context,
                if (german) "Keine Uhr-App verfügbar" else "No clock app available",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    fun openLiveUpdate(context: Context, update: LiveUpdateNotification) {
        val sent = runCatching {
            update.contentIntent?.let { pi ->
                pi.send()
                true
            } ?: false
        }.getOrDefault(false)
        if (!sent) {
            PhoneSystemActions.expandNotificationsShade(context)
        }
    }
}
