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
import app.flick.tv.R
import de.faserf.common.OsDateTimeFormat
import de.faserf.common.widgets.WidgetDomainArchetype
import de.faserf.common.widgets.WidgetSnapshotCache
import de.faserf.common.widgets.WidgetSnapshotId
import de.faserf.widgetglance.FaserfGlanceBreakpoints
import de.faserf.widgetglance.FaserfGlanceCard
import de.faserf.widgetglance.FaserfGlanceHeader
import de.faserf.widgetglance.FaserfGlanceTheme
import de.faserf.widgetglance.GlanceWidgetConfigStore
import java.util.Date

class CevlonAtAGlanceWidget : GlanceAppWidget() {
    override val sizeMode = FaserfGlanceBreakpoints.RESPONSIVE

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = runCatching { GlanceAppWidgetManager(context).getAppWidgetId(id) }.getOrDefault(-1)
        val tileCfg = if (appWidgetId > 0) GlanceWidgetConfigStore.load(context, appWidgetId) else GlanceWidgetConfigStore.load(context, 0)
        val style = FaserfGlanceTheme.resolveStyle(tileCfg.visual, archetype = WidgetDomainArchetype.HERO_AMBIENT)
        val snaps = WidgetSnapshotCache.loadAll(context)
        val aag = snaps[WidgetSnapshotId.AT_A_GLANCE]
        val weather = snaps[WidgetSnapshotId.WEATHER]
        val dateStr = GlanceWidgetTitleStore.load(context, appWidgetId).ifBlank { OsDateTimeFormat.formatShortDate(context, Date()) }
        val subtitle = aag?.headline?.ifBlank { aag.subtitle }
            ?: weather?.heroValue?.ifBlank { weather.subtitle }
            ?: "All clear"

        provideContent {
            FaserfGlanceCard(style = style, onClick = actionStartActivity<MainActivity>()) {
                FaserfGlanceHeader(
                    title = dateStr,
                    iconRes = android.R.drawable.ic_menu_today,
                    accent = FaserfGlanceTheme.defaultAccent,
                    style = style,
                    badge = weather?.heroValue.orEmpty(),
                )
                Spacer(GlanceModifier.height(6.dp))
                Text(
                    text = subtitle,
                    style = TextStyle(color = style.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium),
                    maxLines = 2,
                )
            }
        }
    }
}

class CevlonAtAGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CevlonAtAGlanceWidget()
}
