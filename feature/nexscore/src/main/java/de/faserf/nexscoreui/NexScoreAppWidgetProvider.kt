// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews

/** Home-screen widget showing NexScore quick-launch & active career/save status. */
class NexScoreAppWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, widgetIds: IntArray) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val subtitle = prefs.getString(KEY_SUBTITLE, null)?.takeIf { it.isNotBlank() }
            ?: "29 Games · Couch Party · Career"
        val cta = prefs.getString(KEY_CTA, null)?.takeIf { it.isNotBlank() } ?: "Play"
        val deepLink = prefs.getString(KEY_DEEP_LINK, null)?.takeIf { it.isNotBlank() }
            ?: "faserf-app://nexscore"

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(deepLink))
            .setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(
            context,
            4043,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        widgetIds.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.widget_nexscore_layout).apply {
                setTextViewText(R.id.nexscore_widget_subtitle, subtitle)
                setTextViewText(R.id.nexscore_widget_cta, cta)
                setOnClickPendingIntent(R.id.nexscore_widget_root, pi)
                setOnClickPendingIntent(R.id.nexscore_widget_cta, pi)
            }
            manager.updateAppWidget(id, views)
        }
    }

    companion object {
        const val PREFS_NAME = "nexscore_widget_prefs"
        const val KEY_SUBTITLE = "subtitle"
        const val KEY_CTA = "cta"
        const val KEY_DEEP_LINK = "deep_link"

        fun updateSnapshot(context: Context, subtitle: String, cta: String = "Play", deepLink: String = "faserf-app://nexscore") {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putString(KEY_SUBTITLE, subtitle)
                .putString(KEY_CTA, cta)
                .putString(KEY_DEEP_LINK, deepLink)
                .apply()
            val mgr = AppWidgetManager.getInstance(context)
            val cn = android.content.ComponentName(context, NexScoreAppWidgetProvider::class.java)
            val ids = mgr.getAppWidgetIds(cn)
            if (ids.isNotEmpty()) {
                NexScoreAppWidgetProvider().onUpdate(context, mgr, ids)
            }
        }
    }
}
