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
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import app.flick.tv.MainActivity
import de.faserf.common.widgets.WidgetDomainArchetype
import de.faserf.common.widgets.WidgetSnapshotCache
import de.faserf.common.widgets.WidgetSnapshotId
import de.faserf.widgetglance.FaserfGlanceBreakpoints
import de.faserf.widgetglance.FaserfGlanceCard
import de.faserf.widgetglance.FaserfGlanceHeader
import de.faserf.widgetglance.FaserfGlanceStatusBody
import de.faserf.widgetglance.FaserfGlanceTheme
import de.faserf.widgetglance.GlanceWidgetConfigStore

class CevlonLiveUpdatesGlanceWidget : GlanceAppWidget() {
    override val sizeMode = FaserfGlanceBreakpoints.RESPONSIVE

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = runCatching { GlanceAppWidgetManager(context).getAppWidgetId(id) }.getOrDefault(-1)
        val tileCfg = if (appWidgetId > 0) GlanceWidgetConfigStore.load(context, appWidgetId) else GlanceWidgetConfigStore.load(context, 0)
        val style = FaserfGlanceTheme.resolveStyle(tileCfg.visual, archetype = WidgetDomainArchetype.TRANSIT_BOARD)
        val snap = WidgetSnapshotCache.loadAll(context)[WidgetSnapshotId.LIVE_UPDATES]
        val lines = snap?.extraLines?.filter(String::isNotBlank).orEmpty()

        val title = GlanceWidgetTitleStore.load(context, appWidgetId).ifBlank { "Live Updates" }
        provideContent {
            FaserfGlanceCard(style = style, onClick = actionStartActivity<MainActivity>()) {
                FaserfGlanceHeader(
                    title = title,
                    iconRes = android.R.drawable.ic_popup_reminder,
                    accent = Color(0xFFFB923C),
                    style = style,
                    badge = if (lines.isEmpty()) "QUIET" else "${lines.size}",
                )
                Spacer(GlanceModifier.height(6.dp))
                if (lines.isEmpty()) {
                    FaserfGlanceStatusBody(title = "All clear", subtitle = "No active alerts", style = style)
                } else {
                    lines.take(3).forEach { line ->
                        Text(text = "• $line", style = TextStyle(color = style.textPrimary, fontSize = 11.5.sp), maxLines = 1)
                    }
                }
            }
        }
    }
}

class CevlonLiveUpdatesGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CevlonLiveUpdatesGlanceWidget()
}
