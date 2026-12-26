// SPDX-License-Identifier: MIT
package de.faserf.integrations.tailscale

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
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
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import de.faserf.common.EcosystemConfigStore
import de.faserf.feature.integrations.R
import kotlinx.coroutines.delay

class TailscaleGlanceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val connected = TailscaleMonitor(context).checkVpnNow()
        val cfg = EcosystemConfigStore.get(context).current
        val sysLang = context.resources.configuration.locales[0]?.language.orEmpty()
        val effectiveLang = cfg.appLanguage.takeIf { it.isNotBlank() && !it.equals("system", ignoreCase = true) } ?: sysLang
        val isDe = effectiveLang.startsWith("de", ignoreCase = true)
        val statusLabel = if (connected) {
            if (isDe) "Verbunden" else "Connected"
        } else {
            if (isDe) "Getrennt" else "Disconnected"
        }
        val accent = if (connected) Color(0xFF34D399) else Color(0xFF94A3B8)
        provideContent {
            Row(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(Color(0xE60B1221))
                    .cornerRadius(22.dp)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .clickable(actionRunCallback<ToggleTailscaleAction>()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = GlanceModifier.defaultWeight()) {
                    Text(
                        text = context.getString(R.string.int_tailscale_title).uppercase(),
                        style = TextStyle(color = ColorProvider(accent), fontSize = 10.sp, fontWeight = FontWeight.Bold),
                        maxLines = 1,
                    )
                    Text(
                        text = statusLabel,
                        style = TextStyle(color = ColorProvider(Color(0xFFF8FAFC)), fontSize = 14.sp, fontWeight = FontWeight.Bold),
                        maxLines = 1,
                    )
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
