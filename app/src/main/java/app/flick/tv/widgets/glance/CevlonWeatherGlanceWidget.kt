// SPDX-License-Identifier: MIT
package app.flick.tv.widgets.glance

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.actionStartActivity
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Spacer
import androidx.glance.layout.height
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import app.flick.tv.MainActivity
import app.flick.tv.home.WidgetStructuredPersistence
import de.faserf.common.widgets.WidgetDomainArchetype
import de.faserf.common.widgets.WidgetSnapshotCache
import de.faserf.common.widgets.WidgetSnapshotId
import de.faserf.widgetglance.FaserfGlanceBreakpoints
import de.faserf.widgetglance.FaserfGlanceCard
import de.faserf.widgetglance.FaserfGlanceHeader
import de.faserf.widgetglance.FaserfGlanceStatusBody
import de.faserf.widgetglance.FaserfGlanceTheme
import de.faserf.widgetglance.GlanceWidgetConfigStore

class CevlonWeatherGlanceWidget : GlanceAppWidget() {
    override val sizeMode = FaserfGlanceBreakpoints.RESPONSIVE

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = runCatching { GlanceAppWidgetManager(context).getAppWidgetId(id) }.getOrDefault(-1)
        val tileCfg = if (appWidgetId > 0) GlanceWidgetConfigStore.load(context, appWidgetId) else GlanceWidgetConfigStore.load(context, 0)
        val style = FaserfGlanceTheme.resolveStyle(tileCfg.visual, archetype = WidgetDomainArchetype.WEATHER_ATMOSPHERE)
        val city = tileCfg.data.weatherLocationName.ifBlank { "default" }
        val cachedWeather = WidgetStructuredPersistence.loadWeather(context, city)?.first
        val skyColor = when {
            cachedWeather == null -> Color(0xCC0F172A)
            cachedWeather.code >= 61 -> Color(0xDD1E3A5F)
            cachedWeather.isDay && cachedWeather.code <= 2 -> Color(0xDD1D4ED8)
            !cachedWeather.isDay -> Color(0xDD1E1B4B)
            else -> Color(0xDD1E3A5F)
        }
        val weatherStyle = style.copy(background = androidx.glance.unit.ColorProvider(skyColor))
        val snap = WidgetSnapshotCache.loadAll(context)[WidgetSnapshotId.WEATHER]
        val title = GlanceWidgetTitleStore.load(context, appWidgetId).ifBlank {
            tileCfg.data.weatherLocationName.ifBlank { snap?.title?.ifBlank { "Weather" } ?: "Weather" }
        }

        provideContent {
            FaserfGlanceCard(style = weatherStyle, onClick = actionStartActivity<MainActivity>()) {
                FaserfGlanceHeader(
                    title = title,
                    iconRes = android.R.drawable.ic_menu_compass,
                    accent = Color(0xFF38BDF8),
                    style = style,
                    badge = cachedWeather?.takeIf { it.highTemp != null && it.lowTemp != null }
                        ?.let { "${it.highTemp}°/${it.lowTemp}°" }.orEmpty(),
                    isStale = snap?.isStale == true,
                )
                Spacer(GlanceModifier.height(6.dp))
                if (cachedWeather != null) {
                    Text(
                        text = "${cachedWeather.temperature}°",
                        style = TextStyle(color = style.textPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold),
                        maxLines = 1,
                    )
                    Text(
                        text = cachedWeather.condition.label,
                        style = TextStyle(color = style.textSecondary, fontSize = 11.5.sp),
                        maxLines = 1,
                    )
                } else {
                    FaserfGlanceStatusBody(
                        title = snap?.heroValue?.ifBlank { "No data yet" } ?: "No data yet",
                        subtitle = snap?.subtitle.orEmpty(),
                        style = style,
                    )
                }
            }
        }
    }
}

class CevlonWeatherGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CevlonWeatherGlanceWidget()
}
