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

class CevlonHomeControlsGlanceWidget : GlanceAppWidget() {
    override val sizeMode = FaserfGlanceBreakpoints.RESPONSIVE

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = runCatching { GlanceAppWidgetManager(context).getAppWidgetId(id) }.getOrDefault(-1)
        val tileCfg = if (appWidgetId > 0) GlanceWidgetConfigStore.load(context, appWidgetId) else GlanceWidgetConfigStore.load(context, 0)
        val style = FaserfGlanceTheme.resolveStyle(tileCfg.visual, archetype = WidgetDomainArchetype.SMART_HOME_MATRIX)
        val snap = WidgetSnapshotCache.loadAll(context)[WidgetSnapshotId.HOME_CONTROLS]
        val lines = snap?.extraLines?.filter(String::isNotBlank).orEmpty()

        val title = GlanceWidgetTitleStore.load(context, appWidgetId).ifBlank { "Home Controls" }
        provideContent {
            FaserfGlanceCard(style = style, onClick = actionStartActivity<MainActivity>()) {
                FaserfGlanceHeader(
                    title = title,
                    iconRes = android.R.drawable.ic_menu_manage,
                    accent = Color(0xFF34D399),
                    style = style,
                    badge = snap?.badge.orEmpty(),
                )
                Spacer(GlanceModifier.height(6.dp))
                if (lines.isEmpty()) {
                    FaserfGlanceStatusBody(title = snap?.headline?.ifBlank { "Ready" } ?: "Ready", subtitle = snap?.subtitle ?: "Tap to open Smart Home", style = style)
                } else {
                    lines.take(3).forEach { line ->
                        Text(text = line, style = TextStyle(color = style.textPrimary, fontSize = 11.5.sp), maxLines = 1)
                    }
                }
            }
        }
    }
}

class CevlonHomeControlsGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CevlonHomeControlsGlanceWidget()
}
