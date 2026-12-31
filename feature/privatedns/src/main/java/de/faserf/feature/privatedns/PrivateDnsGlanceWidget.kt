// SPDX-License-Identifier: MIT
package de.faserf.feature.privatedns

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import de.faserf.common.widgets.WidgetDomainArchetype
import de.faserf.privatedns.PrivateDnsController
import de.faserf.privatedns.PrivateDnsMode
import de.faserf.widgetglance.FaserfGlanceTheme

/** One-tap M3 Glance AppWidget cycling Android Private DNS (Off -> Auto -> DoT providers). */
class PrivateDnsGlanceWidget : GlanceAppWidget() {
    override val sizeMode = de.faserf.widgetglance.FaserfGlanceBreakpoints.RESPONSIVE

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val state = PrivateDnsController.create(context).currentState()
        val accent = when (state.mode) {
            PrivateDnsMode.OFF -> Color(0xFF94A3B8)
            PrivateDnsMode.OPPORTUNISTIC -> Color(0xFF38BDF8)
            PrivateDnsMode.HOSTNAME -> Color(0xFF34D399)
        }
        val modeBadge = when (state.mode) {
            PrivateDnsMode.OFF -> "OFF"
            PrivateDnsMode.OPPORTUNISTIC -> "AUTO"
            PrivateDnsMode.HOSTNAME -> "DoT"
        }
        val tierLabel = state.elevationTier.name.lowercase().replace('_', ' ')
        val style = FaserfGlanceTheme.resolveStyle(archetype = WidgetDomainArchetype.INFRA_TELEMETRY)

        provideContent {
            GlanceTheme {
                Row(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .background(style.background)
                        .cornerRadius(style.cornerRadius)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .clickable(actionRunCallback<CyclePrivateDnsAction>()),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = GlanceModifier.size(38.dp).background(accent.copy(alpha = 0.20f)).cornerRadius(19.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            provider = ImageProvider(R.drawable.ic_widget_dns),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(ColorProvider(accent)),
                            modifier = GlanceModifier.size(20.dp),
                        )
                    }
                    Spacer(GlanceModifier.width(10.dp))
                    Column(modifier = GlanceModifier.defaultWeight()) {
                        Text(
                            text = context.getString(R.string.pdns_title).uppercase(),
                            style = TextStyle(color = ColorProvider(accent), fontSize = 10.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1,
                        )
                        Text(
                            text = state.displayLabel(),
                            style = TextStyle(color = style.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1,
                        )
                        Text(
                            text = tierLabel,
                            style = TextStyle(color = style.textSecondary, fontSize = 10.5.sp),
                            maxLines = 1,
                        )
                    }
                    Box(
                        modifier = GlanceModifier
                            .background(accent.copy(alpha = 0.20f))
                            .cornerRadius(999.dp)
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = modeBadge,
                            style = TextStyle(color = ColorProvider(accent), fontSize = 10.sp, fontWeight = FontWeight.Bold),
                        )
                    }
                }
            }
        }
    }
}

class CyclePrivateDnsAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        PrivateDnsTileController.create(context).toggleNext()
        PrivateDnsTileService.requestUpdate(context)
        PrivateDnsGlanceWidget().update(context, glanceId)
    }
}

class PrivateDnsGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PrivateDnsGlanceWidget()
}
