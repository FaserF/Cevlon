// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import android.content.Context
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

internal data class DreamKpiPill(
    val kind: String,
    val iconRes: Int,
    val tintHex: String,
    val label: String,
    val target: String = "",
    val eta: String = "",
    val delayBadge: String = "",
    val cancelled: Boolean = false,
)

private val DELAY_REGEX = Regex("""\(\+(\d+)\)""")
private val CANCELLED_REGEX = Regex("""\b(?:ausfall|cancelled)\b""", RegexOption.IGNORE_CASE)
private val TRANSIT_SPLIT_REGEX = Regex("""\s*(?:·|:)\s*""")
private val ENERGY_NUM_REGEX = Regex("""^\d+(?:[.,]\d+)?\s*(?:W|kW)$""", RegexOption.IGNORE_CASE)

internal fun stripDreamLeadingEmoji(raw: String): String {
    val s = raw.trim()
    var i = 0
    while (i < s.length) {
        val cp = s.codePointAt(i)
        val isEmojiOrJoiner = cp in 0x2600..0x27BF ||
            cp in 0x1F300..0x1FAFF ||
            cp == 0xFE0F ||
            cp == 0x200D ||
            cp == 0x20E3
        if (!isEmojiOrJoiner) break
        i += Character.charCount(cp)
    }
    return s.substring(i).trim()
}

internal fun parseDreamKpiPill(raw: String): DreamKpiPill {
    val text = raw.trim()
    var kind = "default"
    var iconRes = R.drawable.ic_dream_sparkles
    var tintHex = "#CBD5E1"

    when {
        text.startsWith("⚡") -> { kind = "energy"; iconRes = R.drawable.ic_dream_bolt; tintHex = "#34D399" }
        text.startsWith("💡") -> { kind = "light"; iconRes = R.drawable.ic_dream_lightbulb; tintHex = "#FBBF24" }
        text.startsWith("🚆") || text.startsWith("→") -> { kind = "transit"; iconRes = R.drawable.ic_dream_train; tintHex = "#38BDF8" }
        text.startsWith("🎵") || text.startsWith("🎬") -> { kind = "media"; iconRes = R.drawable.ic_dream_music; tintHex = "#A78BFA" }
        text.startsWith("🤖") -> { kind = "bot"; iconRes = R.drawable.ic_dream_bot; tintHex = "#60A5FA" }
        text.startsWith("✅") -> { kind = "check"; iconRes = R.drawable.ic_dream_check; tintHex = "#34D399" }
        text.startsWith("⏱") || text.startsWith("🍳") -> { kind = "timer"; iconRes = R.drawable.ic_dream_timer; tintHex = "#F59E0B" }
    }

    val cleaned = stripDreamLeadingEmoji(text).removePrefix("→").trim()
    if (kind == "default") {
        when {
            ENERGY_NUM_REGEX.matches(cleaned) -> { kind = "energy"; iconRes = R.drawable.ic_dream_bolt; tintHex = "#34D399" }
            cleaned.contains("licht", true) || cleaned.contains("light", true) -> { kind = "light"; iconRes = R.drawable.ic_dream_lightbulb; tintHex = "#FBBF24" }
            (cleaned.contains("min", true) || CANCELLED_REGEX.containsMatchIn(cleaned)) && (cleaned.contains(":") || cleaned.contains("·")) -> {
                kind = "transit"; iconRes = R.drawable.ic_dream_train; tintHex = "#38BDF8"
            }
            cleaned.startsWith("AGY", true) -> { kind = "check"; iconRes = R.drawable.ic_dream_check; tintHex = "#34D399" }
        }
    }

    if (kind == "transit") {
        val cancelled = CANCELLED_REGEX.containsMatchIn(cleaned)
        val delayBadge = DELAY_REGEX.find(cleaned)?.groupValues?.get(1)?.let { "+$it" }.orEmpty()
        val body = cleaned
            .replace(DELAY_REGEX, "")
            .replace(Regex("""\s*·\s*(?:Ausfall|Cancelled)""", RegexOption.IGNORE_CASE), "")
            .trim()
        val parts = body.split(TRANSIT_SPLIT_REGEX).map(String::trim).filter(String::isNotEmpty)
        if (parts.size >= 2) {
            val eta = parts.drop(1).joinToString(" · ")
            return DreamKpiPill(kind, iconRes, tintHex, "${parts[0]} · $eta", parts[0], eta, delayBadge, cancelled)
        }
        return DreamKpiPill(kind, iconRes, tintHex, body, delayBadge = delayBadge, cancelled = cancelled)
    }
    return DreamKpiPill(kind, iconRes, tintHex, cleaned.ifBlank { text })
}

internal fun resolveDreamCardIconRes(kind: String, badge: String, iconHint: String): Int {
    val k = kind.lowercase()
    val b = badge.lowercase()
    val h = iconHint.trim().lowercase()
    return when {
        k == "camera_alert" || h == "camera" || h == "📷" -> R.drawable.ic_dream_camera
        k == "weather_warning" || b.contains("warn") || b.contains("wetter") || b.contains("alert") || h == "warning" || h.contains("⚠") -> R.drawable.ic_dream_warning
        k == "live_appliance" || b.contains("timer") || b.contains("küche") || h == "timer" || h.contains("⏱") -> R.drawable.ic_dream_timer
        k == "calendar" || b.contains("calendar") || b.contains("termin") || h == "calendar" || h == "📅" -> R.drawable.ic_dream_calendar
        k == "news" || b.contains("news") || h == "news" || h == "📰" -> R.drawable.ic_dream_news
        k == "commute" || b.contains("commute") || b.contains("transit") || h == "transit" || h == "🚆" -> R.drawable.ic_dream_train
        h == "bot" || h == "🤖" -> R.drawable.ic_dream_bot
        h == "media" || h == "🎵" || h == "🎬" -> R.drawable.ic_dream_music
        h == "energy" || h == "⚡" -> R.drawable.ic_dream_bolt
        h == "light" || h == "💡" -> R.drawable.ic_dream_lightbulb
        else -> R.drawable.ic_dream_sparkles
    }
}

internal fun resolveDreamWeatherIconRes(conditionOrEmoji: String): Pair<Int, String> {
    val s = conditionOrEmoji.trim().lowercase()
    return when {
        s.contains("clear-night") || s.contains("🌙") -> R.drawable.ic_dream_moon to "#C7D2FE"
        s.contains("lightning") || s.contains("thunder") || s.contains("⛈") -> R.drawable.ic_dream_storm to "#FDE047"
        s.contains("snow") || s.contains("hail") || s.contains("sleet") || s.contains("🌨") -> R.drawable.ic_dream_snow to "#BAE6FD"
        s.contains("rain") || s.contains("pouring") || s.contains("🌧") -> R.drawable.ic_dream_rain to "#7DD3FC"
        s.contains("fog") || s.contains("mist") || s.contains("🌫") -> R.drawable.ic_dream_fog to "#E2E8F0"
        s.contains("wind") || s.contains("💨") -> R.drawable.ic_dream_wind to "#E2E8F0"
        s.contains("partly") || s.contains("⛅") || s.contains("🌤") -> R.drawable.ic_dream_cloud_sun to "#E2E8F0"
        s.contains("cloud") || s.contains("☁") -> R.drawable.ic_dream_cloud to "#E2E8F0"
        s.contains("sun") || s.contains("clear") || s.contains("☀") -> R.drawable.ic_dream_sun to "#FEF08A"
        else -> R.drawable.ic_dream_cloud_sun to "#E2E8F0"
    }
}

internal fun Context.buildDreamVectorIcon(resId: Int, sizeDp: Int, tintColor: Int): ImageView =
    ImageView(this).apply {
        setImageResource(resId)
        setColorFilter(tintColor, PorterDuff.Mode.SRC_IN)
        scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LinearLayout.LayoutParams(dreamDp(sizeDp), dreamDp(sizeDp))
    }

internal fun Context.buildDreamWeatherRow(tempText: String, conditionOrEmoji: String): LinearLayout {
    val (resId, tintHex) = resolveDreamWeatherIconRes(conditionOrEmoji)
    return LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL or Gravity.END
        addView(
            buildDreamVectorIcon(resId, sizeDp = 26, tintColor = parseDreamColorSafe(tintHex)),
            LinearLayout.LayoutParams(dreamDp(26), dreamDp(26)).apply { marginEnd = dreamDp(8) },
        )
        addView(
            TextView(this@buildDreamWeatherRow).apply {
                text = stripDreamLeadingEmoji(tempText).ifBlank { tempText }
                textSize = 32f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                includeFontPadding = false
                maxLines = 1
            },
        )
    }
}

internal fun Context.buildDreamMetaTag(label: String, urgent: Boolean = false): TextView =
    TextView(this).apply {
        text = label
        textSize = 8.5f
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        letterSpacing = 0.05f
        setTextColor(if (urgent) Color.parseColor("#FEE2E2") else Color.parseColor("#F1F5F9"))
        background = dreamRoundedBg(
            fillColor = if (urgent) Color.argb(66, 239, 68, 68) else Color.argb(28, 255, 255, 255),
            radiusDp = 99,
            strokeWidthDp = 1f,
            strokeColor = if (urgent) Color.argb(140, 248, 113, 113) else Color.argb(44, 255, 255, 255),
        )
        setPadding(dreamDp(7), dreamDp(2), dreamDp(7), dreamDp(2))
    }
