// SPDX-License-Identifier: MIT
package app.flick.tv.widgets.glance

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private val glanceUpdateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Updates all Cevlon system Glance AppWidgets from the latest [WidgetSnapshotCache]. */
internal suspend fun updateAllCevlonGlanceWidgets(context: Context) {
    val appCtx = context.applicationContext
    runCatching { CevlonAtAGlanceWidget().updateAll(appCtx) }
    runCatching { CevlonHomeControlsGlanceWidget().updateAll(appCtx) }
    runCatching { CevlonWeatherGlanceWidget().updateAll(appCtx) }
    runCatching { CevlonLiveUpdatesGlanceWidget().updateAll(appCtx) }
}

/** Fire-and-forget Glance refresh for synchronous callers such as weather cache writes. */
internal fun requestGlanceWeatherUpdate(context: Context) {
    val appCtx = context.applicationContext
    glanceUpdateScope.launch {
        runCatching { CevlonWeatherGlanceWidget().updateAll(appCtx) }
        runCatching { CevlonAtAGlanceWidget().updateAll(appCtx) }
    }
}

/** Updates the specific Cevlon Glance widget instance corresponding to [providerName] and [appWidgetId]. */
internal suspend fun updateCevlonGlanceWidgetById(
    context: Context,
    providerName: String,
    appWidgetId: Int,
) {
    val appCtx = context.applicationContext
    val glanceId: GlanceId = runCatching {
        GlanceAppWidgetManager(appCtx).getGlanceIdBy(appWidgetId)
    }.getOrNull() ?: return
    val widget = when {
        providerName.contains("AtAGlance", ignoreCase = true) -> CevlonAtAGlanceWidget()
        providerName.contains("HomeControls", ignoreCase = true) -> CevlonHomeControlsGlanceWidget()
        providerName.contains("Weather", ignoreCase = true) -> CevlonWeatherGlanceWidget()
        providerName.contains("LiveUpdates", ignoreCase = true) -> CevlonLiveUpdatesGlanceWidget()
        else -> null
    }
    if (widget != null) {
        runCatching { widget.update(appCtx, glanceId) }
    } else {
        updateAllCevlonGlanceWidgets(appCtx)
    }
}

/** Persists per-instance custom titles configured in [GlanceWidgetConfigActivity]. */
internal object GlanceWidgetTitleStore {
    private const val PREFS_NAME = "faserf_glance_titles_v1"

    fun save(context: Context, appWidgetId: Int, title: String) {
        if (appWidgetId <= 0) return
        val editor = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
        val trimmed = title.trim()
        if (trimmed.isEmpty()) editor.remove(key(appWidgetId)) else editor.putString(key(appWidgetId), trimmed)
        editor.apply()
    }

    fun load(context: Context, appWidgetId: Int): String {
        if (appWidgetId <= 0) return ""
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(key(appWidgetId), "")
            .orEmpty()
    }

    private fun key(appWidgetId: Int): String = "title_$appWidgetId"
}
