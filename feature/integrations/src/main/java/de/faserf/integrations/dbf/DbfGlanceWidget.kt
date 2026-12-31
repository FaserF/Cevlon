// SPDX-License-Identifier: MIT
package de.faserf.integrations.dbf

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
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.widgets.WidgetDomainArchetype
import de.faserf.widgetglance.FaserfGlanceTheme
import de.faserf.feature.integrations.R
import de.faserf.integration.transit.TransitDensity
import de.faserf.integration.transit.TransitDeparture
import de.faserf.integration.transit.TransitDepartureFormatter
import de.faserf.integration.transit.TransitLocationResolver
import de.faserf.integration.transit.TransitReachability
import de.faserf.integration.transit.TransitSeverity
import de.faserf.integration.transit.TransitWalkAdvice

/** Modern M3 Glance AppWidget with train icon, manual refresh button, walk advice, and delay pills. */
class DbfGlanceWidget : GlanceAppWidget() {
    override val sizeMode = de.faserf.widgetglance.FaserfGlanceBreakpoints.RESPONSIVE

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val cfg = EcosystemConfigStore.get(context).current
        val sysLang = context.resources.configuration.locales[0]?.language.orEmpty()
        val effectiveLang = cfg.appLanguage.takeIf { it.isNotBlank() && !it.equals("system", ignoreCase = true) } ?: sysLang
        val german = effectiveLang.startsWith("de", ignoreCase = true)
        val launchIntent = Intent(Intent.ACTION_VIEW, Uri.parse("faserf-app://transit")).apply {
            setPackage(context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }.takeIf { it.resolveActivity(context.packageManager) != null }
            ?: context.packageManager.getLaunchIntentForPackage(context.packageName)
        val entries = TransitLocationResolver.parseStationConfigs(cfg.dbfFavoriteStations, cfg.dbfWalkTimeMinutes)
        val activeEntry = entries.firstOrNull()
        val station = activeEntry?.name.orEmpty()
        val walkMinutes = activeEntry?.walkMinutes ?: cfg.dbfWalkTimeMinutes.coerceIn(1, 45)
        val board = if (station.isNotBlank() && cfg.dbfBaseUrl.isNotBlank()) {
            DbfApiClient(
                baseUrlProvider = { cfg.dbfBaseUrl },
                dataSourceProvider = { cfg.dbfDataSource },
            ).fetchDepartures(station, limit = 6).getOrNull()
        } else null
        val pickedDeps = pickWidgetDepartures(board?.departures.orEmpty(), walkMinutes, german, maxCount = 3)
        val headerAccent = Color(0xFF38BDF8)
        val style = FaserfGlanceTheme.resolveStyle(archetype = WidgetDomainArchetype.TRANSIT_BOARD)

        provideContent {
            GlanceTheme {
                Column(
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .background(style.background)
                        .cornerRadius(style.cornerRadius)
                        .padding(14.dp)
                        .let { mod -> if (launchIntent != null) mod.clickable(actionStartActivity(launchIntent)) else mod },
                ) {
                    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            provider = ImageProvider(R.drawable.ic_widget_train),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(ColorProvider(headerAccent)),
                            modifier = GlanceModifier.size(16.dp),
                        )
                        Spacer(GlanceModifier.width(6.dp))
                        Text(
                            text = station.ifBlank { context.getString(R.string.int_dbf_title) }.uppercase(),
                            style = TextStyle(color = ColorProvider(headerAccent), fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            modifier = GlanceModifier.defaultWeight(),
                        )
                        Box(
                            modifier = GlanceModifier
                                .background(headerAccent.copy(alpha = 0.16f))
                                .cornerRadius(999.dp)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = if (pickedDeps.isNotEmpty()) "LIVE" else "SETUP",
                                style = TextStyle(color = ColorProvider(headerAccent), fontSize = 9.sp, fontWeight = FontWeight.Bold),
                                maxLines = 1,
                            )
                        }
                        Spacer(GlanceModifier.width(6.dp))
                        Box(
                            modifier = GlanceModifier
                                .size(28.dp)
                                .background(style.surfaceVariant)
                                .cornerRadius(14.dp)
                                .clickable(actionRunCallback<RefreshDbfAction>()),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                provider = ImageProvider(R.drawable.ic_widget_refresh),
                                contentDescription = "Refresh",
                                colorFilter = ColorFilter.tint(style.textSecondary),
                                modifier = GlanceModifier.size(15.dp),
                            )
                        }
                    }
                    Spacer(GlanceModifier.height(8.dp))
                    if (pickedDeps.isEmpty()) {
                        Text(
                            text = if (station.isBlank()) {
                                if (german) "Tippen zum Auswählen eines Bahnhofs" else "Tap to choose a station"
                            } else context.getString(R.string.int_dbf_no_departures),
                            style = TextStyle(color = style.textSecondary, fontSize = 12.sp),
                            maxLines = 2,
                        )
                    } else {
                        pickedDeps.forEachIndexed { idx, dep ->
                            val transitDep = dep.toTransitDeparture()
                            val summary = TransitDepartureFormatter.formatDeparture(transitDep, TransitDensity.WIDGET_ROW, german)
                            val walkAdvice = TransitLocationResolver.computeWalkAdvice(transitDep, walkMinutes, german)
                            val walkLabel = compactWalkLabel(walkAdvice, dep.isCancelled, german)
                            val accent = severityColor(summary.severity)
                            val walkColor = reachabilityColor(walkAdvice.reachability)
                            val metaLine = summary.disruptionNote?.let { note ->
                                summary.subtitle.removeSuffix(" · $note").removeSuffix(note).trimEnd(' ', '·')
                            } ?: summary.subtitle
                            if (idx > 0) Spacer(GlanceModifier.height(6.dp))
                            Column(modifier = GlanceModifier.fillMaxWidth()) {
                                Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = summary.headline,
                                        style = TextStyle(color = style.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                        maxLines = 1,
                                        modifier = GlanceModifier.defaultWeight(),
                                    )
                                    if (walkLabel.isNotBlank()) {
                                        Spacer(GlanceModifier.width(4.dp))
                                        Box(
                                            modifier = GlanceModifier.background(walkColor.copy(alpha = 0.20f)).cornerRadius(6.dp).padding(horizontal = 5.dp, vertical = 2.dp),
                                        ) {
                                            Text(walkLabel, style = TextStyle(color = ColorProvider(walkColor), fontSize = 9.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                                        }
                                    }
                                    Spacer(GlanceModifier.width(4.dp))
                                    Box(
                                        modifier = GlanceModifier.background(accent.copy(alpha = 0.20f)).cornerRadius(6.dp).padding(horizontal = 6.dp, vertical = 2.dp),
                                    ) {
                                        Text(summary.badge, style = TextStyle(color = ColorProvider(accent), fontSize = 9.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                                    }
                                }
                                if (metaLine.isNotBlank()) {
                                    Text(metaLine, style = TextStyle(color = style.textSecondary, fontSize = 10.sp), maxLines = 1)
                                }
                                summary.disruptionNote?.let { note ->
                                    Text(note, style = TextStyle(color = ColorProvider(accent), fontSize = 10.sp), maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun pickWidgetDepartures(departures: List<DbfDeparture>, walkMinutes: Int, german: Boolean, maxCount: Int = 3): List<DbfDeparture> {
        if (departures.size <= maxCount) return departures
        val transitDeps = departures.map(DbfDeparture::toTransitDeparture)
        val indexQueues = HashMap<TransitDeparture, ArrayDeque<Int>>()
        transitDeps.forEachIndexed { idx, td -> indexQueues.getOrPut(td) { ArrayDeque() }.addLast(idx) }
        val pickedIndices = LinkedHashSet<Int>()
        for (group in TransitLocationResolver.groupByDirection(transitDeps, german)) {
            if (pickedIndices.size >= maxCount) break
            for (td in group.departures) {
                val idx = indexQueues[td]?.firstOrNull { it !in pickedIndices } ?: continue
                if (TransitLocationResolver.computeWalkAdvice(td, walkMinutes, german).reachability != TransitReachability.UNREACHABLE) {
                    pickedIndices.add(idx)
                    break
                }
            }
        }
        for (i in departures.indices) {
            if (pickedIndices.size >= maxCount) break
            if (i in pickedIndices) continue
            if (TransitLocationResolver.computeWalkAdvice(transitDeps[i], walkMinutes, german).reachability != TransitReachability.UNREACHABLE) {
                pickedIndices.add(i)
            }
        }
        for (i in departures.indices) {
            if (pickedIndices.size >= maxCount) break
            pickedIndices.add(i)
        }
        return pickedIndices.sorted().map(departures::get)
    }

    private fun compactWalkLabel(advice: TransitWalkAdvice, isCancelled: Boolean, german: Boolean): String = when {
        isCancelled -> ""
        advice.reachability == TransitReachability.LEAVE_NOW -> if (german) "Jetzt los!" else "Leave now!"
        advice.reachability == TransitReachability.LEAVE_IN_X -> advice.leaveInMinutes?.let { if (german) "In $it Min." else "In $it min" }.orEmpty()
        advice.reachability == TransitReachability.UNREACHABLE -> if (german) "Zu spät" else "Unreach."
        else -> ""
    }

    private fun reachabilityColor(reachability: TransitReachability): Color = when (reachability) {
        TransitReachability.LEAVE_IN_X -> Color(0xFF34D399)
        TransitReachability.LEAVE_NOW -> Color(0xFFFBBF24)
        TransitReachability.UNREACHABLE, TransitReachability.UNKNOWN -> Color(0xFF94A3B8)
    }

    private fun severityColor(severity: TransitSeverity): Color = when (severity) {
        TransitSeverity.ON_TIME -> Color(0xFF34D399)
        TransitSeverity.MINOR_DELAY -> Color(0xFFFBBF24)
        TransitSeverity.MAJOR_DELAY, TransitSeverity.CANCELLED -> Color(0xFFFA233B)
    }
}

class RefreshDbfAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        DbfGlanceWidget().update(context, glanceId)
    }
}

class DbfGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = DbfGlanceWidget()
}
