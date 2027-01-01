// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hermesjarvis

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import de.faserf.common.screensaver.CanonicalScreensaverFormat
import de.faserf.common.screensaver.CanonicalScreensaverModel
import de.faserf.common.screensaver.CanonicalScreensaverSnapshot
import de.faserf.common.screensaver.ScreensaverHourlySlot
import de.faserf.common.screensaver.ScreensaverKpiSlot

/**
 * Shared bridge converting live/fallback [TvDreamIntelligence] into the centralized
 * [CanonicalScreensaverSnapshot] from `repo-template` so TV Dashboard Screensaver layout
 * geometry never changes when offline (missing values render cleanly as `"-"`).
 */
internal fun Context.buildCanonicalDreamSnapshot(
    intelligence: TvDreamIntelligence,
): CanonicalScreensaverSnapshot {
    val german = resources.configuration.locales[0]?.language == "de"
    val (cond, sub) = splitDreamWeatherMeta(intelligence.weatherSubtitle, intelligence.location)
    val currentHour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    val distributedHourly = DreamHourlyForecastSelector.select(intelligence.hourlyForecast, currentHour, maxSlots = 4)
    return CanonicalScreensaverModel.withPlaceholders(
        CanonicalScreensaverSnapshot(
            weatherTemp = intelligence.weatherFormatted,
            weatherCondition = cond,
            weatherHighLow = sub,
            warningText = intelligence.warning,
            hourlySlots = distributedHourly.map {
                ScreensaverHourlySlot(it.time, it.temp, it.icon)
            },
            kpis = intelligence.kpis.take(4).mapIndexed { i, k ->
                ScreensaverKpiSlot("kpi_$i", k, k)
            },
        ),
        german = german,
    )
}

internal fun Context.renderCanonicalHourlyChips(
    hourlyRow: LinearLayout,
    canonical: CanonicalScreensaverSnapshot,
    visible: Boolean,
) {
    hourlyRow.removeAllViews()
    if (visible) {
        canonical.hourlySlots.forEachIndexed { idx, slot ->
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = dreamRoundedBg(Color.argb(46, 15, 23, 42), 10, 1f, Color.argb(31, 255, 255, 255))
                setPadding(dreamDp(10), dreamDp(5), dreamDp(10), dreamDp(5))
            }
            chip.addView(TextView(this).apply {
                text = "${slot.hourLabel} "
                textSize = 10.5f
                setTextColor(Color.parseColor("#CBD5E1"))
            })
            if (slot.iconLabel != CanonicalScreensaverFormat.PLACEHOLDER && slot.iconLabel.isNotBlank()) {
                val (resId, tintHex) = resolveDreamWeatherIconRes(slot.iconLabel)
                chip.addView(
                    buildDreamVectorIcon(resId, sizeDp = 12, tintColor = parseDreamColorSafe(tintHex)),
                    LinearLayout.LayoutParams(dreamDp(12), dreamDp(12)).apply { marginEnd = dreamDp(4) },
                )
            }
            chip.addView(TextView(this).apply {
                text = slot.tempLabel
                textSize = 10.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
            })
            hourlyRow.addView(chip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                if (idx > 0) marginStart = dreamDp(6)
            })
        }
    }
    hourlyRow.visibility = if (visible) View.VISIBLE else View.GONE
}

internal fun canonicalPlaceholderInsights(canonical: CanonicalScreensaverSnapshot): List<TvDreamInsightCard> =
    canonical.homeTiles.take(2).map { tile ->
        TvDreamInsightCard(
            icon = "•",
            category = tile.title.uppercase(),
            title = tile.value,
            subtitle = tile.subtitle,
            accentHex = "#64748B",
        )
    }
