// SPDX-License-Identifier: MIT
package de.faserf.integrations.tailscale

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
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.widgets.WidgetDomainArchetype
import de.faserf.common.widgets.WidgetSnapshotCache
import de.faserf.common.widgets.WidgetSnapshotId
import de.faserf.feature.integrations.R
import de.faserf.widgetglance.FaserfGlanceTheme
import kotlinx.coroutines.delay

/** Modern M3 Glance AppWidget with vector shield icon, cached peer count, and one-tap VPN toggle. */
class TailscaleGlanceWidget : GlanceAppWidget() {
    override val sizeMode = de.faserf.widgetglance.FaserfGlanceBreakpoints.RESPONSIVE

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val connected = TailscaleMonitor(context).checkVpnNow()
        val cfg = EcosystemConfigStore.get(context).current
        val sysLang = context.resources.configuration.locales[0]?.language.orEmpty()
        val effectiveLang = cfg.appLanguage.takeIf { it.isNotBlank() && !it.equals("system", ignoreCase = true) } ?: sysLang
        val isDe = effectiveLang.startsWith("de", ignoreCase = true)
        val cached = WidgetSnapshotCache.load(context, WidgetSnapshotId.TAILSCALE)
        val nodesMeta = cached?.metrics?.firstOrNull { it.label.equals("Nodes", ignoreCase = true) }?.value
        val statusLabel = if (connected) {
            if (isDe) "Verbunden" else "Connected"
        } else {
            if (isDe) "Getrennt" else "Disconnected"
        }
        val accent = if (connected) Color(0xFF34D399) else Color(0xFF94A3B8)
        val style = FaserfGlanceTheme.resolveStyle(archetype = WidgetDomainArchetype.INFRA_TELEMETRY)

        provideContent {
            GlanceTheme {
                Row(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .background(style.background)
                        .cornerRadius(style.cornerRadius)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .clickable(actionRunCallback<ToggleTailscaleAction>()),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = GlanceModifier.size(38.dp).background(accent.copy(alpha = 0.20f)).cornerRadius(19.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            provider = ImageProvider(R.drawable.ic_widget_shield),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(ColorProvider(accent)),
                            modifier = GlanceModifier.size(20.dp),
                        )
                    }
                    Spacer(GlanceModifier.width(10.dp))
                    Column(modifier = GlanceModifier.defaultWeight()) {
                        Text(
                            text = context.getString(R.string.int_tailscale_title).uppercase(),
                            style = TextStyle(color = ColorProvider(accent), fontSize = 10.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1,
                        )
                        Text(
                            text = statusLabel,
                            style = TextStyle(color = style.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1,
                        )
                        if (!nodesMeta.isNullOrBlank()) {
                            Text(
                                text = "$nodesMeta nodes",
                                style = TextStyle(color = style.textSecondary, fontSize = 11.sp),
                                maxLines = 1,
                            )
                        }
                    }
                    Box(
                        modifier = GlanceModifier
                            .background(accent.copy(alpha = 0.20f))
                            .cornerRadius(999.dp)
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = if (connected) "ON" else "OFF",
                            style = TextStyle(color = ColorProvider(accent), fontSize = 10.sp, fontWeight = FontWeight.Bold),
                        )
                    }
                }
            }
        }
    }
}

class ToggleTailscaleAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        TailscaleMonitor(context).toggle()
        TailscaleGlanceWidget().update(context, glanceId)
        delay(1200L)
        TailscaleGlanceWidget().update(context, glanceId)
    }
}

class TailscaleGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TailscaleGlanceWidget()
}
