package de.faserf.hermesjarvis

import android.content.Context
import de.faserf.notify.AutopilotStatusBadge
import de.faserf.notify.ScreensaverApplianceCard
import org.json.JSONObject
import java.io.File

/**
 * Live-Cards parser (`appliances` + `autopilot`) and offline retry-cache helper for
 * [HermesTvDreamService] and [HermesTvDreamConfig].
 */
internal object HermesTvDreamLiveHelper {
    private const val BASE_REFRESH_MS = 60_000L
    private const val MAX_RETRY_BACKOFF_MS = 300_000L
    private const val CACHE_TTL_MS = 12 * 3600_000L

    fun computeRefreshDelayMs(consecutiveFailures: Int): Long {
        if (consecutiveFailures <= 0) return BASE_REFRESH_MS
        val shift = (consecutiveFailures - 1).coerceIn(0, 3)
        return (BASE_REFRESH_MS * (1L shl shift)).coerceAtMost(MAX_RETRY_BACKOFF_MS)
    }

    fun mergeWallpaperPool(
        snapshotWallpapers: List<TvDreamWallpaper>,
        fallbackWallpapers: List<TvDreamWallpaper> = HermesTvDreamConfig.FALLBACK_WALLPAPERS,
    ): List<TvDreamWallpaper> = (snapshotWallpapers + fallbackWallpapers).distinctBy { it.url }

    fun extractLiveCardsAndKpis(json: JSONObject): Pair<List<TvDreamInsightCard>, List<String>> {
        val cards = mutableListOf<TvDreamInsightCard>()
        val kpis = mutableListOf<String>()

        json.optJSONObject("autopilot")?.let { apObj ->
            val badge = AutopilotStatusBadge.fromJson(apObj)
            if (badge.label.isNotBlank()) {
                val pill = if (badge.pendingApprovals > 0) {
                    "⚡ ${badge.label}: ${badge.pendingApprovals}"
                } else {
                    "⚡ ${badge.label}"
                }
                kpis.add(pill)
            }
        }

        val appArr = json.optJSONArray("appliances")
            ?: json.optJSONObject("smarthome")?.optJSONArray("appliance_cards")
        if (appArr != null) {
            for (i in 0 until appArr.length()) {
                val obj = appArr.optJSONObject(i) ?: continue
                val item = ScreensaverApplianceCard.fromJson(obj)
                if (item.name.isBlank()) continue
                val progress = item.progressPercent?.let { "$it%" }.orEmpty()
                val eta = item.etaLabel.ifBlank { item.etaMinutes?.let { "${it}m" }.orEmpty() }
                val sub = listOf(item.stateLabel, progress, eta).filter(String::isNotBlank).joinToString(" · ")
                cards.add(
                    TvDreamInsightCard(
                        category = if (item.urgent) "KÜCHE · DRINGEND" else "KÜCHE & GERÄTE",
                        icon = item.icon.ifBlank { "🍳" },
                        title = item.name,
                        subtitle = sub.ifBlank { item.stateLabel },
                        accentHex = if (item.urgent) "#EF4444" else item.accentHex,
                    ),
                )
                kpis.add("${item.icon.ifBlank { "🍳" }} ${item.name}: ${eta.ifBlank { item.stateLabel }}")
            }
        }
        return cards to kpis
    }

    fun isCacheFresh(file: File, nowMs: Long = System.currentTimeMillis()): Boolean =
        file.exists() && file.length() >= 10 && (nowMs - file.lastModified()) <= CACHE_TTL_MS

    fun normalizeDbfCancelFlags(json: String): String {
        if (!json.contains("\"isCancelled\"") && !json.contains("\"cancelled\"")) return json
        return runCatching {
            val normalize: (org.json.JSONArray) -> Unit = { arr ->
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    for (k in arrayOf("isCancelled", "cancelled")) {
                        val v = obj.opt(k)
                        if (v is Number) obj.put(k, v.toInt() == 1)
                    }
                }
            }
            val trimmed = json.trim()
            if (trimmed.startsWith("[")) org.json.JSONArray(trimmed).also(normalize).toString()
            else JSONObject(trimmed).also { it.optJSONArray("departures")?.let(normalize) }.toString()
        }.getOrDefault(json)
    }

    fun parseDwdWarningDetails(weather: JSONObject): DreamWarningDetail? {
        weather.optJSONObject("warning_detail")?.let { wd ->
            val name = wd.optString("name").ifBlank { wd.optString("headline") }.trim()
            if (name.isNotBlank()) {
                return DreamWarningDetail(
                    name = name,
                    level = wd.optInt("level", 0),
                    timeframe = wd.optString("timeframe").trim(),
                    gusts = wd.optString("gusts").trim(),
                    description = wd.optString("description").trim(),
                    accentHex = wd.optString("accent_hex").ifBlank { if (wd.optInt("level", 0) >= 3) "#F87171" else "#FB923C" },
                    extraCount = wd.optInt("extra_count", 0),
                    summaryLine = wd.optString("summary_line").trim(),
                )
            }
        }
        val headline = weather.optString("dwd_warning_headline").ifBlank { weather.optString("dwd_warning") }.trim()
        if (headline.isBlank()) return null
        val tf = weather.optString("dwd_warning_timeframe").trim()
        val lvl = weather.optInt("dwd_warning_level", 0)
        val detail = weather.optString("dwd_warning_detail").trim()
        val gusts = weather.optString("dwd_warning_gusts").trim()
        val extra = listOf(gusts, tf, detail).filter(String::isNotBlank).joinToString(" · ")
        return DreamWarningDetail(
            name = headline,
            level = lvl,
            timeframe = tf,
            gusts = gusts,
            description = detail,
            accentHex = if (lvl >= 3) "#F87171" else if (lvl == 2) "#FB923C" else "#FBBF24",
            extraCount = weather.optInt("dwd_warning_extra_count", 0),
            summaryLine = extra,
        )
    }

    fun formatHaWarning(weather: JSONObject): String {
        val d = parseDwdWarningDetails(weather) ?: return ""
        val meta = listOfNotNull(if (d.level > 0) "Stufe ${d.level}" else null, d.timeframe.ifBlank { null }).joinToString(" · ")
        return buildString {
            append(d.name)
            if (meta.isNotEmpty()) append(" ($meta)")
            val extra = listOf(d.gusts, d.description).filter(String::isNotBlank).joinToString(" · ")
            if (extra.isNotBlank()) append("\n").append(extra)
        }
    }
}

data class DreamWarningDetail(
    val name: String,
    val level: Int = 0,
    val timeframe: String = "",
    val gusts: String = "",
    val description: String = "",
    val accentHex: String = "#F87171",
    val extraCount: Int = 0,
    val summaryLine: String = "",
)
