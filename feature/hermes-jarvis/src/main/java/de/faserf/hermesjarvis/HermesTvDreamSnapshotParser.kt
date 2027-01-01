// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import org.json.JSONObject

/**
 * Pure JSON parser for HA Integration SSoT `GET /api/smarthome_launcher/ambient_snapshot?device_id=...`
 * responses, keeping [HermesTvDreamConfig] concise and making snapshot parsing unit-testable.
 */
internal object HermesTvDreamSnapshotParser {
    private val IDLE_CARD_VALUES = setOf(
        "aus", "off", "idle", "standby", "bereit", "ready", "inaktiv", "inactive",
        "unavailable", "unknown", "none", "null", "stop", "stopped", "gestoppt",
    )
    private val RAW_HELPER_PREFIX_RE = Regex("""\b(?:automation|script|scene|input_select|input_text|input_boolean|button)\.[a-z0-9_]+\b""", RegexOption.IGNORE_CASE)

    internal fun isLowValueOrIdleCard(category: String, title: String, subtitle: String): Boolean {
        val cat = category.trim().lowercase()
        val t = title.trim()
        val tLow = t.lowercase()
        val sLow = subtitle.trim().lowercase()
        if (t.isBlank()) return true
        if (RAW_HELPER_PREFIX_RE.containsMatchIn(t) || RAW_HELPER_PREFIX_RE.containsMatchIn(subtitle)) return true
        if (sLow in IDLE_CARD_VALUES && ("timer" in cat || "appliance" in cat || "gerät" in cat || "status" in tLow || "wasch" in tLow || "reiskocher" in tLow || "trockner" in tLow || "spül" in tLow)) {
            return true
        }
        if ("reiskocher fertig" in tLow && (sLow == "läuft" || sLow == "running" || sLow == "on" || sLow == "aktiv")) return true
        if (tLow in IDLE_CARD_VALUES) return true
        return false
    }

    fun parseAmbientSnapshot(
        json: JSONObject,
        settings: TvDreamSettings,
        fallbackWallpapers: List<TvDreamWallpaper> = HermesTvDreamConfig.FALLBACK_WALLPAPERS,
    ): TvDreamIntelligence {
        val wallpapers = mutableListOf<TvDreamWallpaper>()
        if (settings.customUrl.startsWith("http")) {
            wallpapers.add(TvDreamWallpaper(settings.customUrl, "Custom Backdrop", "Custom"))
        }
        json.optJSONArray("wallpapers")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val u = o.optString("url")
                if (u.startsWith("http")) {
                    wallpapers.add(
                        TvDreamWallpaper(
                            url = u,
                            title = o.optString("title", "Ambient Backdrop"),
                            source = o.optString("source", "Home Assistant"),
                            author = o.optString("author", ""),
                        ),
                    )
                }
            }
        }
        if (wallpapers.isEmpty()) wallpapers.addAll(fallbackWallpapers)

        val weather = json.optJSONObject("weather") ?: JSONObject()
        val weatherFormatted = weather.optString("formatted")
            .ifBlank { json.optString("weather_formatted") }
            .ifBlank {
                val temp = weather.optString("temp").ifBlank { weather.optString("temperature") }
                val icon = weather.optString("icon")
                if (temp.isNotBlank()) listOf(icon, "${temp}°C").filter(String::isNotBlank).joinToString(" ") else ""
            }
        val weatherSubtitle = weather.optString("subtitle")
            .ifBlank {
                listOf(weather.optString("label"), weather.optString("condition"))
                    .firstOrNull(String::isNotBlank)
                    .orEmpty()
            }
        val location = weather.optString("location").ifBlank { weather.optString("location_label") }

        val hourly = buildList {
            (weather.optJSONArray("hourly_forecast") ?: json.optJSONArray("hourly_forecast"))?.let { arr ->
                for (i in 0 until arr.length()) {
                    val h = arr.optJSONObject(i) ?: continue
                    add(
                        TvDreamHourlyForecast(
                            time = h.optString("time"),
                            icon = h.optString("icon", "🌤"),
                            temp = h.optString("temp"),
                        ),
                    )
                }
            }
        }

        val insights = buildList {
            json.optJSONArray("insights")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val cat = o.optString("category").ifBlank { o.optString("badge", "INSIGHT") }
                    if (!settings.showSmartHome && cat.contains("SMART HOME", true)) continue
                    if (!settings.showAgents && cat.contains("SWARM", true)) continue
                    if (!settings.showMedia && cat.contains("PLAYING", true)) continue
                    if (!settings.showCalendar && cat.contains("CALENDAR", true)) continue
                    if (!settings.showNews && cat.contains("NEWS", true)) continue
                    if (!settings.showTransit && (cat.contains("COMMUTE", true) || cat.contains("TRANSIT", true))) continue
                    if (!settings.showTimers && cat.contains("TIMER", true)) continue
                    if (!settings.showAlerts && cat.contains("ALERT", true)) continue
                    val title = o.optString("title")
                    val subtitle = o.optString("subtitle")
                    if (isLowValueOrIdleCard(cat, title, subtitle)) continue
                    add(
                        TvDreamInsightCard(
                            category = cat,
                            icon = o.optString("icon", "✨"),
                            title = title,
                            subtitle = subtitle,
                            accentHex = o.optString("accent_hex").ifBlank { o.optString("accent", "#06B6D4") },
                            qrUrl = o.optString("qr_url").ifBlank { o.optString("qrUrl") }.trim(),
                            qrCaption = o.optString("qr_caption").ifBlank { o.optString("qrCaption") }.trim(),
                            warningLevel = o.optInt("warning_level", 0),
                            extraCount = o.optInt("extra_count", 0),
                        ),
                    )
                }
            }
        }

        val kpis = buildList {
            json.optJSONArray("kpis")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) add(v)
                }
            }
        }

        val sh = json.optJSONObject("smarthome") ?: JSONObject()
        val media = buildList {
            sh.optJSONArray("media_playing")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) add(v)
                }
            }
        }

        val energyObj = json.optJSONObject("energy")
        val powerWatts = energyObj?.optInt("watts", -1)?.takeIf { it >= 0 }
        val activeLights = buildList {
            (energyObj?.optJSONArray("active_lights") ?: json.optJSONArray("active_lights"))?.let { arr ->
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) add(v)
                }
            }
        }

        val mediaObj = json.optJSONObject("media")
        val parsedMediaTitles = buildList {
            addAll(media)
            val mTitle = mediaObj?.optString("title")?.trim().orEmpty()
            if (mTitle.isNotEmpty() && mTitle !in media) add(mTitle)
        }

        val warningDetail = HermesTvDreamLiveHelper.parseDwdWarningDetails(weather)
        val warning = warningDetail?.name.orEmpty()
            .ifBlank { json.optString("warning") }
            .ifBlank { weather.optString("warning") }
            .ifBlank { weather.optString("dwd_warning_headline") }
            .ifBlank { weather.optString("dwd_warning") }
            .trim()
        val commuteObj = json.optJSONObject("commute")
        val commute = commuteObj?.optString("formatted")?.trim().orEmpty()
            .ifBlank { json.optString("commute_status") }
            .ifBlank { if (commuteObj == null) json.optString("commute") else "" }
            .trim()
        val briefing = json.optJSONObject("ai_briefing") ?: JSONObject()
        val (liveCards, liveKpis) = HermesTvDreamLiveHelper.extractLiveCardsAndKpis(json)

        val extraNews = buildList {
            json.optJSONArray("news_items")?.let { arr ->
                for (i in 0 until minOf(arr.length(), 4)) {
                    val n = arr.optJSONObject(i) ?: continue
                    val title = n.optString("title").trim()
                    if (title.isBlank()) continue
                    val src = n.optString("source", "Google News").trim()
                    val url = n.optString("url").trim()
                    add(TvDreamInsightCard(category = n.optString("category", "NEWS"), icon = "📰", title = title, subtitle = src, accentHex = n.optString("accent", "#38BDF8"), qrUrl = url, qrCaption = "Scan"))
                }
            }
        }
        var agyDigestCount = json.optJSONObject("spotlight_stage")?.optInt("agy_digest_count", 0) ?: 0
        val pinnedAlerts = mutableListOf<TvDreamInsightCard>()
        json.optJSONArray("active_notices")?.let { arr ->
            for (i in 0 until arr.length()) {
                val n = arr.optJSONObject(i) ?: continue
                if (HermesTvDreamPrivacy.isSensitiveFinanceJson(n)) continue
                val nTitle = n.optString("title")
                val nMsg = n.optString("message")
                if (HermesTvDreamPrivacy.isWindowContactAlert(nTitle, nMsg, n.optString("entity_id"))) continue
                val nid = n.optString("id").trim()
                val rtag = n.optString("replace_tag").trim()
                if (nid == "agy_digest:done" || rtag == "agy_digest:done") {
                    val occ = n.optInt("occurrence_count", 1).coerceAtLeast(1)
                    if (agyDigestCount < occ) agyDigestCount = occ
                    continue
                }
                val tier = n.optString("triage_tier").lowercase()
                if (tier == "urgent" || tier == "critical") {
                    pinnedAlerts.add(
                        TvDreamInsightCard(
                            category = n.optString("badge").ifBlank { "ALERT" },
                            icon = if (n.optString("topic").equals("antigravity", true)) "🤖" else "⚠️",
                            title = n.optString("title"),
                            subtitle = n.optString("message"),
                            accentHex = n.optString("accent_hex").ifBlank { if (tier == "critical") "#EF4444" else "#F59E0B" },
                            qrUrl = n.optString("url").trim(),
                        ),
                    )
                }
                runCatching {
                    de.faserf.common.notify.LauncherNotificationHub.upsert(
                        de.faserf.notify.NotificationEnvelope.fromJson(n),
                        origin = de.faserf.notify.inbox.UnifiedNotificationInbox.ORIGIN_HA,
                    )
                }
            }
        }
        val extraAlerts = buildList {
            json.optJSONArray("alerts")?.let { arr ->
                for (i in 0 until minOf(arr.length(), 3)) {
                    val a = arr.optJSONObject(i) ?: continue
                    val title = a.optString("title").trim()
                    val detail = a.optString("detail").trim()
                    if (isLowValueOrIdleCard("SMART HOME ALERT", title, detail)) continue
                    if (HermesTvDreamPrivacy.isBlockedOnTvCard("SMART HOME ALERT", title, detail, a.optString("entity_id"))) continue
                    add(TvDreamInsightCard(category = "SMART HOME ALERT", icon = "⚠️", title = title, subtitle = detail, accentHex = "#F87171"))
                }
            }
        }
        return TvDreamIntelligence(
            weatherFormatted = weatherFormatted,
            weatherSubtitle = weatherSubtitle,
            location = location,
            warning = warning,
            warningDetail = warningDetail,
            hourlyForecast = hourly,
            commuteStatus = commute,
            mediaPlaying = parsedMediaTitles,
            aiGreeting = briefing.optString("greeting").trim(),
            aiNarrative = briefing.optString("narrative").trim(),
            activeAgents = json.optJSONObject("fleet")?.optInt("paseo_running", 0)
                ?: json.optInt("active_agents", 0),
            insights = (pinnedAlerts + liveCards + extraAlerts + insights + extraNews)
                .filterNot { isLowValueOrIdleCard(it.category, it.title, it.subtitle) }
                .filterNot { HermesTvDreamPrivacy.isBlockedOnTvCard(it.category, it.title, it.subtitle) }
                .distinctBy { "${it.category}:${it.title}" },
            kpis = (liveKpis + kpis).filterNot { HermesTvDreamPrivacy.isSensitiveFinanceText(it) }.distinct(),
            wallpapers = wallpapers.distinctBy { it.url },
            powerWatts = powerWatts,
            activeLights = activeLights,
            scenarioOverride = json.optString("scenario").trim().lowercase(),
            agyDigestCount = agyDigestCount,
            pinnedAlerts = pinnedAlerts,
            isFallback = false,
        )
    }
}
