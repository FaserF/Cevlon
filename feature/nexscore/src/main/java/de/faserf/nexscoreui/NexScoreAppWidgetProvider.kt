// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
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
import de.faserf.widgetglance.FaserfGlanceTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Modern Jetpack Glance 1.1.1 NexScore widget (migrated from legacy RemoteViews XML). */
class NexScoreGlanceWidget : GlanceAppWidget() {
    override val sizeMode = de.faserf.widgetglance.FaserfGlanceBreakpoints.RESPONSIVE

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val prefs = context.getSharedPreferences(NexScoreAppWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE)
        val subtitle = prefs.getString(NexScoreAppWidgetProvider.KEY_SUBTITLE, null)?.takeIf { it.isNotBlank() }
            ?: "29 Games · Couch Party · Career"
        val cta = prefs.getString(NexScoreAppWidgetProvider.KEY_CTA, null)?.takeIf { it.isNotBlank() } ?: "Play"
        val deepLink = prefs.getString(NexScoreAppWidgetProvider.KEY_DEEP_LINK, null)?.takeIf { it.isNotBlank() }
            ?: "faserf-app://nexscore"
        val launchIntent = Intent(Intent.ACTION_VIEW, Uri.parse(deepLink))
            .setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val accent = Color(0xFF8B5CF6)
        val style = FaserfGlanceTheme.resolveStyle(archetype = WidgetDomainArchetype.HERO_AMBIENT)

        provideContent {
            GlanceTheme {
                Row(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .background(style.background)
                        .cornerRadius(style.cornerRadius)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .clickable(actionStartActivity(launchIntent)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = GlanceModifier.size(40.dp).background(accent.copy(alpha = 0.22f)).cornerRadius(14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            provider = ImageProvider(R.drawable.ic_widget_trophy),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(ColorProvider(accent)),
                            modifier = GlanceModifier.size(22.dp),
                        )
                    }
                    Spacer(GlanceModifier.width(12.dp))
                    Column(modifier = GlanceModifier.defaultWeight()) {
                        Text(
                            text = "NEXSCORE",
                            style = TextStyle(color = ColorProvider(accent), fontSize = 10.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1,
                        )
                        Text(
                            text = subtitle,
                            style = TextStyle(color = style.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium),
                            maxLines = 1,
                        )
                    }
                    Spacer(GlanceModifier.width(8.dp))
                    Box(
                        modifier = GlanceModifier
                            .background(ColorProvider(accent))
                            .cornerRadius(999.dp)
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = cta,
                            style = TextStyle(color = ColorProvider(Color.White), fontSize = 12.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

class NexScoreAppWidgetProvider : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NexScoreGlanceWidget()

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
            val ids = mgr.getAppWidgetIds(ComponentName(context, NexScoreAppWidgetProvider::class.java))
            if (ids.isNotEmpty()) {
                CoroutineScope(Dispatchers.IO).launch {
                    runCatching { NexScoreGlanceWidget().updateAll(context.applicationContext) }
                }
            }
        }
    }
}
