// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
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
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import de.faserf.common.NowPlayingDreamBus
import de.faserf.common.OsDateTimeFormat
import de.faserf.common.widgets.WidgetDomainArchetype
import de.faserf.widgetglance.FaserfGlanceTheme

/**
 * Jetpack Glance 1.1.1 Ambient Hub AppWidget (migrated from legacy RemoteViews XML).
 * Retains class name [HermesAmbientHubGlanceWidget] as the receiver for seamless upgrades.
 */
class HermesAmbientHubAppWidget : GlanceAppWidget() {
    override val sizeMode = de.faserf.widgetglance.FaserfGlanceBreakpoints.RESPONSIVE

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = (batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val batteryPct = if (level >= 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else 0
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val source = when (batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            BatteryManager.BATTERY_PLUGGED_DOCK -> "Dock"
            else -> ""
        }

        val cached = runCatching { HermesTvDreamConfig.loadCachedDreamState(context) }.getOrNull()
        val snap = NowPlayingDreamBus.state.value
        val idleTokens = setOf("aus", "off", "idle", "standby", "bereit", "ready", "inaktiv", "unavailable", "unknown", "none", "null")
        val cleanWarning = cached?.warning?.trim().orEmpty().takeUnless { it.lowercase() in idleTokens }.orEmpty()
        val priorityInsight = cached?.insights.orEmpty().firstOrNull { ins ->
            val cat = ins.category.lowercase()
            val sub = ins.subtitle.trim().lowercase()
            ("timer" in cat || "appliance" in cat || "alert" in cat || "warn" in cat) &&
                sub !in idleTokens &&
                !HermesTvDreamSnapshotParser.isLowValueOrIdleCard(ins.category, ins.title, ins.subtitle)
        }
        val display = ChargingAmbientPriorityBuilder.build(
            ChargingAmbientInput(
                batteryPct = batteryPct,
                isCharging = isCharging,
                chargeSourceLabel = source,
                hermesActiveTasks = cached?.activeAgents ?: 0,
                haWarningText = cleanWarning,
                haCriticalCount = if (cleanWarning.isNotBlank()) 1 else 0,
                powerWatts = cached?.powerWatts?.takeIf { it > 0 },
                weatherSummary = cached?.weatherFormatted.orEmpty(),
                mediaTitle = snap?.title.orEmpty(),
                mediaArtist = snap?.artist.orEmpty(),
                activeLiveUpdateTitle = priorityInsight?.title.orEmpty(),
                activeLiveUpdateDetail = priorityInsight?.subtitle.orEmpty(),
            ),
        )
        val summary = if (display.isMinimalIdle) {
            context.getString(R.string.widget_ambient_hub_idle)
        } else {
            display.priorityItems.joinToString("  ·  ") { item ->
                if (item.detail.isNotBlank() && item.id == "live_update") "${item.label} (${item.detail})" else item.label
            }
        }
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val batteryAccent = if (isCharging) Color(0xFF34D399) else Color(0xFF38BDF8)
        val style = FaserfGlanceTheme.resolveStyle(archetype = WidgetDomainArchetype.AI_PROMPT)

        provideContent {
            GlanceTheme {
                val rootMod = GlanceModifier
                    .fillMaxSize()
                    .background(style.background)
                    .cornerRadius(style.cornerRadius)
                    .padding(14.dp)
                    .let { m -> if (launchIntent != null) m.clickable(actionStartActivity(launchIntent)) else m }

                Column(modifier = rootMod, verticalAlignment = Alignment.CenterVertically) {
                    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = OsDateTimeFormat.formatTime(context),
                            style = TextStyle(color = style.textPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            modifier = GlanceModifier.defaultWeight(),
                        )
                        Box(
                            modifier = GlanceModifier
                                .background(batteryAccent.copy(alpha = 0.20f))
                                .cornerRadius(999.dp)
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = "$batteryPct%${if (isCharging) " · $source" else ""}".trimEnd(' ', '·'),
                                style = TextStyle(color = ColorProvider(batteryAccent), fontSize = 11.sp, fontWeight = FontWeight.Bold),
                                maxLines = 1,
                            )
                        }
                        Spacer(GlanceModifier.width(6.dp))
                        Box(
                            modifier = GlanceModifier
                                .size(30.dp)
                                .background(style.surfaceVariant)
                                .cornerRadius(15.dp)
                                .clickable(actionRunCallback<RefreshAmbientHubAction>()),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                provider = ImageProvider(R.drawable.ic_widget_refresh),
                                contentDescription = "Refresh",
                                colorFilter = ColorFilter.tint(style.textSecondary),
                                modifier = GlanceModifier.size(16.dp),
                            )
                        }
                    }
                    Spacer(GlanceModifier.height(6.dp))
                    Text(
                        text = summary,
                        style = TextStyle(color = style.textSecondary, fontSize = 12.sp),
                        maxLines = 2,
                    )
                    if (display.mediaLine != null) {
                        Spacer(GlanceModifier.height(6.dp))
                        Text(
                            text = display.mediaLine,
                            style = TextStyle(color = ColorProvider(Color(0xFF93C5FD)), fontSize = 11.sp, fontWeight = FontWeight.Medium),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

class RefreshAmbientHubAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        HermesAmbientHubAppWidget().update(context, glanceId)
    }
}

class HermesAmbientHubGlanceWidget : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = HermesAmbientHubAppWidget()
}
