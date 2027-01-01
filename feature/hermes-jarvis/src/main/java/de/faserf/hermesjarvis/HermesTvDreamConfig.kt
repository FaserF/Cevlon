package de.faserf.hermesjarvis

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.UnifiedWallpaperStore
import de.faserf.integration.live.LiveIntegrationFormatter
import de.faserf.integration.live.LiveIntegrationHealth
import de.faserf.integration.transit.TransitDensity
import de.faserf.integration.transit.TransitDepartureFormatter
import de.faserf.integration.transit.TransitLocationResolver
import de.faserf.integration.transit.TransitSeverity
import de.faserf.integration.transit.TransitStationBoard
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

data class TvDreamWallpaper(val url: String, val title: String, val source: String, val author: String = "")
data class TvDreamHourlyForecast(val time: String, val icon: String, val temp: String)
data class TvDreamInsightCard(
    val category: String, val icon: String, val title: String, val subtitle: String,
    val accentHex: String = "#06B6D4", val qrUrl: String = "", val qrCaption: String = "",
    val warningLevel: Int = 0, val extraCount: Int = 0,
)

data class TvDreamSettings(
    val intervalSeconds: Int = 60,
    val wallpaperSource: String = "all",
    val subreddits: String = "EarthPorn+SpacePorn+CityPorn+MinimalWallpaper",
    val customUrl: String = "",
    val dimPercent: Int = 35,
    val kenBurnsEnabled: Boolean = true,
    val oledShiftEnabled: Boolean = true,
    val showWeather: Boolean = true,
    val showSmartHome: Boolean = true, val showAgents: Boolean = false, val showMedia: Boolean = true,
    val showCalendar: Boolean = true, val showAllDayEvents: Boolean = true, val showTimers: Boolean = true,
    val showAlerts: Boolean = true, val showTransit: Boolean = true, val showNews: Boolean = false,
    val showIntegrations: Boolean = false, val layoutMode: String = "unified",
    val calendarLookaheadHours: Int = 48, val excludedAlertEntitiesCsv: String = "", val excludedCalendarsCsv: String = "",
    val showDreamLyrics: Boolean = true,
    val showSeconds: Boolean = false,
    val energySaver: Boolean = true,
    val dynamicMediaWallpaperEnabled: Boolean = true,
    val dynamicMediaIncludeHaPlayers: Boolean = true,
    val excludedPackagesCsv: String = "",
    val autoDimEnabled: Boolean = true,
    val autoDimStartMinutes: Int = 10,
    val autoDimRampMinutes: Int = 20,
    val autoDimMinPercent: Int = 30,
    val haUrl: String = "",
    val haFallbackUrl: String = "",
    val haToken: String = "",
    val tvScreensaverPath: String = "/dashboard-tv-screensaver/ambient?kiosk",
    val useHaWebViewDream: Boolean = true,
    val spatialDepthMode: String = "subtle",
    val hermesUrl: String = "",
    val hermesToken: String = "",
    val deviceId: String = "",
)

data class TvDreamIntelligence(
    val weatherFormatted: String = "",
    val weatherSubtitle: String = "",
    val location: String = "",
    val warning: String = "",
    val warningDetail: DreamWarningDetail? = null,
    val hourlyForecast: List<TvDreamHourlyForecast> = emptyList(),
    val commuteStatus: String = "",
    val mediaPlaying: List<String> = emptyList(),
    val aiGreeting: String = "",
    val aiNarrative: String = "",
    val activeAgents: Int = 0,
    val insights: List<TvDreamInsightCard> = emptyList(),
    val kpis: List<String> = emptyList(),
    val wallpapers: List<TvDreamWallpaper> = emptyList(),
    val powerWatts: Int? = null,
    val activeLights: List<String> = emptyList(),
    val scenarioOverride: String = "", val agyDigestCount: Int = 0,
    val pinnedAlerts: List<TvDreamInsightCard> = emptyList(), val isFallback: Boolean = false,
)

/**
 * Full-parity zero-hardcoding configuration, HTTP intelligence fetcher, and disk/memory
 * 4K bitmap cache for [HermesTvDreamService].
 */
object HermesTvDreamConfig {
    private data class DbfLiveSnapshot(
        val board: TransitStationBoard,
        val walkMinutes: Int,
    )

    private const val MAX_TOTAL_HA_INSIGHTS = 6
    private const val PREFS_NAME = "faserf_tv_dream_prefs"
    private const val STATE_CACHE_FILE = "screensaver_state_cache.json"

    private val httpClient = de.faserf.ecosystem.http.FaserfHttpPool.client(connectTimeoutMs = 7_000, readTimeoutMs = 12_000, followRedirects = true)
    private val dbfHttpClient = de.faserf.ecosystem.http.FaserfHttpPool.client(connectTimeoutMs = 3_000, readTimeoutMs = 4_000, followRedirects = true)

    private val memoryCache = object : LruCache<String, Bitmap>(2) {}
    fun clearMemoryCache() { memoryCache.evictAll() }
    val FALLBACK_WALLPAPERS = listOf(
        TvDreamWallpaper("https://images.unsplash.com/photo-1506744038136-46273834b3fb?auto=format&fit=crop&w=1920&q=85", "Yosemite Valley Mist", "Unsplash 4K"),
        TvDreamWallpaper("https://images.unsplash.com/photo-1464822759023-fed622ff2c3b?auto=format&fit=crop&w=1920&q=85", "Alpine Peaks & Clouds", "Unsplash 4K"),
        TvDreamWallpaper("https://images.unsplash.com/photo-1511497584788-87676104235f?auto=format&fit=crop&w=1920&q=85", "Forest Morning Fog", "Unsplash 4K"),
        TvDreamWallpaper("https://images.unsplash.com/photo-1470071459604-3b5ec3a7fe05?auto=format&fit=crop&w=1920&q=85", "Highland Valley Glow", "Unsplash 4K"),
        TvDreamWallpaper("https://images.unsplash.com/photo-1451187580459-43490279c0fa?auto=format&fit=crop&w=1920&q=85", "Orbital Earth Night Lights", "NASA / Unsplash"),
        TvDreamWallpaper("https://images.unsplash.com/photo-1519681393784-d120267933ba?auto=format&fit=crop&w=1920&q=85", "Starry Night Peaks", "Unsplash 4K"),
    )

    fun getSettings(context: Context): TvDreamSettings {
        val eco = EcosystemConfigStore.get(context).current
        val wall = UnifiedWallpaperStore.get(context)
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return TvDreamSettings(
            intervalSeconds = wall.intervalSeconds,
            wallpaperSource = wall.sourceMode.id,
            subreddits = sp.getString("screensaver_reddit_subs", "EarthPorn+SpacePorn+CityPorn+MinimalWallpaper").orEmpty(),
            customUrl = wall.customUrl,
            dimPercent = wall.dimPercent,
            kenBurnsEnabled = sp.getBoolean("screensaver_ken_burns", true),
            oledShiftEnabled = sp.getBoolean("screensaver_oled_shift", true),
            showWeather = sp.getBoolean("screensaver_show_weather", true),
            showSmartHome = sp.getBoolean("screensaver_show_smarthome", true), showAgents = sp.getBoolean("screensaver_show_agents", false),
            showMedia = sp.getBoolean("screensaver_show_media", true), showCalendar = sp.getBoolean("screensaver_show_calendar", true),
            showAllDayEvents = sp.getBoolean("screensaver_show_all_day", true), showTimers = sp.getBoolean("screensaver_show_timers", true),
            showAlerts = sp.getBoolean("screensaver_show_smarthome_alerts", true), showTransit = sp.getBoolean("screensaver_show_transit", true),
            showNews = sp.getBoolean("screensaver_show_news", false), showIntegrations = sp.getBoolean("screensaver_show_integrations", false),
            layoutMode = sp.getString("screensaver_layout_mode", "unified").orEmpty().ifBlank { "unified" },
            calendarLookaheadHours = sp.getInt("screensaver_calendar_lookahead_hours", 48).coerceIn(12, 168),
            excludedAlertEntitiesCsv = sp.getString("screensaver_excluded_alert_entities", "").orEmpty(),
            excludedCalendarsCsv = sp.getString("screensaver_excluded_calendars", "").orEmpty(),
            showDreamLyrics = eco.mediaHubNativeEnabled && eco.mediaHubScreensaverLyricsEnabled,
            showSeconds = sp.getBoolean("screensaver_show_seconds", false),
            energySaver = sp.getBoolean("screensaver_energy_saver", true),
            dynamicMediaWallpaperEnabled = eco.dynamicWallpaper.dynamicMediaWallpaperEnabled,
            dynamicMediaIncludeHaPlayers = eco.dynamicWallpaper.dynamicMediaIncludeHaPlayers,
            excludedPackagesCsv = eco.dynamicWallpaper.dynamicMediaExcludedPackages,
            autoDimEnabled = eco.dynamicWallpaper.screensaverAutoDimEnabled,
            autoDimStartMinutes = eco.dynamicWallpaper.screensaverAutoDimStartMinutes,
            autoDimRampMinutes = eco.dynamicWallpaper.screensaverAutoDimRampMinutes,
            autoDimMinPercent = eco.dynamicWallpaper.screensaverAutoDimMinPercent,
            haUrl = eco.haUrl.trimEnd('/'),
            haFallbackUrl = sp.getString("ha_fallback_url", "").orEmpty().trimEnd('/'),
            haToken = eco.haToken,
            tvScreensaverPath = eco.haScreensaverPath.ifBlank { "/lovelace/0?kiosk" },
            useHaWebViewDream = eco.useHaWebViewDream,
            spatialDepthMode = eco.spatialDepthMode,
            hermesUrl = eco.hermesUrl.trimEnd('/'),
            hermesToken = eco.hermesToken,
            deviceId = eco.deviceId,
        )
    }

    private fun hashUrl(url: String): String =
        MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    fun loadBitmapCached(context: Context, url: String): Bitmap? {
        if (url.isBlank()) return null
        memoryCache.get(url)?.let { if (!it.isRecycled) return it }
        val cacheDir = File(context.cacheDir, "screensaver_wallpapers").apply { mkdirs() }
        val diskFile = File(cacheDir, "${hashUrl(url)}.jpg")
        if (diskFile.exists() && diskFile.length() > 4096) {
            decodeSampled(diskFile.absolutePath, 1920, 1080)?.let { memoryCache.put(url, it); return it }
        }
        return runCatching {
            val req = Request.Builder().url(url).header("User-Agent", "SmartHomeLauncher/1.0 (Android TV)").build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val bytes = resp.body?.bytes() ?: return@use null
                if (bytes.size < 2048) return@use null
                FileOutputStream(diskFile).use { it.write(bytes) }
                cacheDir.listFiles()?.sortedBy { it.lastModified() }?.let { files ->
                    if (files.size > 40) files.take(files.size - 40).forEach { it.delete() }
                }
                decodeSampled(diskFile.absolutePath, 1920, 1080)?.also { memoryCache.put(url, it) }
            }
        }.getOrNull()
    }

    private fun decodeSampled(path: String, reqW: Int, reqH: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while ((bounds.outHeight / 2) / sample >= reqH && (bounds.outWidth / 2) / sample >= reqW) sample *= 2
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565 })
    } catch (_: OutOfMemoryError) {
        memoryCache.evictAll()
        null
    } catch (_: Exception) { null }

    fun getAnyCachedWallpaperBitmap(context: Context): Bitmap? {
        val latest = File(context.cacheDir, "screensaver_wallpapers").listFiles()?.filter { it.isFile && it.length() > 4096 }?.maxByOrNull { it.lastModified() }
        return latest?.let { decodeSampled(it.absolutePath, 1920, 1080) }
            ?: runCatching { BitmapFactory.decodeResource(context.resources, R.drawable.dream_default_backdrop) }.getOrNull()
    }

    fun loadCachedDreamState(context: Context): TvDreamIntelligence? {
        val settings = getSettings(context)
        val file = File(context.cacheDir, STATE_CACHE_FILE)
        if (!HermesTvDreamLiveHelper.isCacheFresh(file)) return null
        return runCatching {
            val json = JSONObject(file.readText())
            if (json.has("is_auto") || json.has("energy") || json.has("ambient_snapshot")) {
                HermesTvDreamSnapshotParser.parseAmbientSnapshot(json, settings)
            } else if (json.optBoolean("ok", false)) parseHubJson(json, settings) else null
        }.getOrNull()
    }

    fun fetchLiveDreamState(context: Context): TvDreamIntelligence {
        val settings = getSettings(context)
        val german = context.resources.configuration.locales[0]?.language == "de"
        val dbfBoard = fetchLiveDbfBoard(context)
        // 1. Primary: HA Integration SSoT ambient_snapshot endpoint
        if (settings.haUrl.startsWith("http") && settings.haToken.isNotBlank()) {
            runCatching {
                val dev = URLEncoder.encode(settings.deviceId, StandardCharsets.UTF_8.name())
                val req = Request.Builder()
                    .url("${settings.haUrl}/api/smarthome_launcher/ambient_snapshot?device_id=$dev")
                    .header("Authorization", "Bearer ${settings.haToken}")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val raw = resp.body?.string() ?: "{}"
                        val json = JSONObject(raw)
                        runCatching { File(context.cacheDir, STATE_CACHE_FILE).writeText(raw) }
                        return enrichWithDbf(HermesTvDreamSnapshotParser.parseAmbientSnapshot(json, settings), dbfBoard, german)
                    }
                }
            }.onFailure { FaserfLogger.d("DreamConfig", "HA ambient_snapshot unavailable: ${it.message}") }
        }
        // 2. Fallback: Hermes Hub /api/v1/tv/screensaver
        if (settings.hermesUrl.startsWith("http")) {
            runCatching {
                val url = "${settings.hermesUrl}/api/v1/tv/screensaver?source=${settings.wallpaperSource}&subreddits=${settings.subreddits}"
                val req = Request.Builder().url(url).header("X-Device-Id", settings.deviceId).apply {
                    if (settings.hermesToken.isNotBlank()) header("Authorization", "Bearer ${settings.hermesToken}")
                }.build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val raw = resp.body?.string() ?: "{}"
                        val json = JSONObject(raw)
                        if (json.optBoolean("ok", false)) {
                            runCatching { File(context.cacheDir, STATE_CACHE_FILE).writeText(raw) }
                            return enrichWithDbf(parseHubJson(json, settings), dbfBoard, german)
                        }
                    }
                }
            }.onFailure { FaserfLogger.d("DreamConfig", "Hermes screensaver fetch unavailable: ${it.message}") }
        }
        val walls = mutableListOf<TvDreamWallpaper>()
        if (settings.customUrl.startsWith("http")) walls.add(TvDreamWallpaper(settings.customUrl, "Custom Backdrop", "Custom"))
        if (settings.wallpaperSource in listOf("all", "bing")) walls.addAll(fetchBingDirect())
        if (walls.isEmpty() || settings.wallpaperSource in listOf("all", "unsplash")) walls.addAll(FALLBACK_WALLPAPERS)
        var rawHaStates: org.json.JSONArray? = null
        var hiddenHaIds: Set<String> = emptySet()
        val haInsights = if (settings.haUrl.startsWith("http") && settings.haToken.isNotBlank()) {
            runCatching {
                val req = Request.Builder().url("${settings.haUrl}/api/states").header("Authorization", "Bearer ${settings.haToken}").build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use emptyList()
                    val arr = org.json.JSONArray(resp.body?.string().orEmpty()).also { rawHaStates = it }
                    hiddenHaIds = de.faserf.common.HaHiddenEntitiesClient.fetchHiddenEntityIds(httpClient, settings.haUrl, settings.haToken)
                    val baseCards = de.faserf.common.SmartContextParser.buildDreamInsights(arr, hiddenHaIds).map { item ->
                        val icon = when (item.badge) {
                            "WEATHER" -> "☁️"
                            "LIGHTS ON" -> "💡"
                            "HOME ALERT" -> "⚠️"
                            else -> if (item.badge.contains("MYDEALZ")) "🔥" else "✨"
                        }
                        TvDreamInsightCard(item.badge, icon, item.title, item.detail, item.accentHex)
                    }
                    val hasWeather = baseCards.any { it.category.contains("WEATHER", ignoreCase = true) }
                    val hasAlert = baseCards.any { it.category.contains("ALERT", ignoreCase = true) }
                    val existingKeys = baseCards.map { "${it.category.lowercase()}:${it.title.lowercase()}" }.toMutableSet()
                    val integrationCards = LiveIntegrationFormatter.buildProactiveInsights(arr, german).mapNotNull { snap ->
                        val rawId = snap.id.removePrefix("insight_")
                        if (rawId == "weather" && hasWeather) return@mapNotNull null
                        if (rawId == "aegis_bot" && hasAlert && snap.health == LiveIntegrationHealth.OK) return@mapNotNull null
                        val category = "${snap.title.uppercase()} · ${snap.badge}"
                        val dedupeKey = "${snap.title.lowercase()}:${snap.headline.lowercase()}"
                        if (!existingKeys.add(dedupeKey)) return@mapNotNull null
                        val icon = when (rawId) {
                            "finance_hub" -> "💰"
                            "openwrt" -> "📶"
                            "shield_dns" -> "🛡️"
                            "aegis_bot" -> "🤖"
                            "paperless_ngx" -> "📄"
                            "tailscale" -> "🔐"
                            "weather" -> "☁️"
                            "calendar" -> "📅"
                            else -> "✨"
                        }
                        val accentHex = when (snap.health) {
                            LiveIntegrationHealth.OK -> "#34D399"
                            LiveIntegrationHealth.WARN -> "#FBBF24"
                            LiveIntegrationHealth.ERROR -> "#F87171"
                            LiveIntegrationHealth.OFFLINE -> "#94A3B8"
                        }
                        val subtitle = listOf(snap.subtitle, snap.metrics.firstOrNull().orEmpty())
                            .filter(String::isNotBlank)
                            .joinToString(" · ")
                        TvDreamInsightCard(category, icon, snap.headline, subtitle, accentHex)
                    }
                    (baseCards + integrationCards).take(MAX_TOTAL_HA_INSIGHTS)
                }
            }.getOrDefault(emptyList())
        } else emptyList()
        val insights = haInsights
        val base = TvDreamIntelligence(
            insights = insights,
            kpis = emptyList(),
            wallpapers = walls.distinctBy { it.url },
            isFallback = haInsights.isEmpty() && dbfBoard == null,
        )
        return HermesTvDreamAutonomousEnricher.enrichWithAutonomousFeeds(context, enrichWithDbf(base, dbfBoard, german), settings, german, rawHaStates, hiddenHaIds)
    }

    private fun fetchLiveDbfBoard(context: Context): DbfLiveSnapshot? {
        val eco = EcosystemConfigStore.get(context).current
        val baseUrl = eco.dbfBaseUrl.trim().trimEnd('/')
        if (baseUrl.isBlank()) return null
        val entry = TransitLocationResolver.parseStationConfigs(eco.dbfFavoriteStations, eco.dbfWalkTimeMinutes)
            .firstOrNull() ?: return null
        return runCatching {
            val board = kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(8_000L) {
                de.faserf.transit.DbfTransitClient(
                    baseUrlProvider = { baseUrl },
                    defaultDataSourceProvider = { eco.dbfDataSource.ifBlank { "auto" } },
                ).fetchDepartures(entry.name, limit = 8).getOrNull()
            } }?.takeIf { it.departures.isNotEmpty() } ?: return null
            val legacyBoard = de.faserf.integration.transit.TransitStationBoard(
                station = board.station,
                departures = board.departures.map { d ->
                    de.faserf.integration.transit.TransitDeparture(
                        d.train, d.destination, d.platform, d.scheduledPlatform,
                        d.scheduledDeparture, d.scheduledArrival, d.delayDepartureMinutes,
                        d.delayArrivalMinutes, d.minutesUntilDeparture, d.isCancelled,
                        d.via, d.messages, d.occupancy,
                    )
                },
                fetchedAtMs = board.fetchedAtMs,
            )
            DbfLiveSnapshot(board = legacyBoard, walkMinutes = entry.walkMinutes)
        }.onFailure { FaserfLogger.d("DreamConfig", "DBF live fetch unavailable: ${it.message}") }.getOrNull()
    }

    private fun enrichWithDbf(
        base: TvDreamIntelligence,
        dbfSnapshot: DbfLiveSnapshot?,
        german: Boolean,
    ): TvDreamIntelligence {
        val dbfBoard = dbfSnapshot?.board ?: return base
        if (dbfBoard.departures.isEmpty()) return base
        val ticker = TransitDepartureFormatter.formatBoardTicker(dbfBoard, maxItems = 2, german = german)
        val groups = TransitLocationResolver.groupByDirection(dbfBoard.departures, german)
        val directionSummary = groups.take(2).joinToString(" · ") { group ->
            val firstDep = group.departures.firstOrNull()
            val line = firstDep?.train?.trim().orEmpty().takeIf(String::isNotEmpty)?.let { "$it " }.orEmpty()
            val eta = firstDep?.minutesUntilDeparture?.takeIf { it >= 0 }?.let { " in ${it}m" }.orEmpty()
            "$line· ${group.directionLabel}$eta"
        }
        val featured = dbfBoard.departures.firstOrNull {
            it.severity == TransitSeverity.CANCELLED || it.severity == TransitSeverity.MAJOR_DELAY
        } ?: dbfBoard.departures.firstOrNull {
            it.severity == TransitSeverity.MINOR_DELAY || it.platformChanged
        } ?: dbfBoard.departures.first()
        val summary = TransitDepartureFormatter.formatDeparture(featured, TransitDensity.SCREENSAVER_CARD, german)
        val walkAdvice = TransitLocationResolver.computeWalkAdvice(featured, dbfSnapshot.walkMinutes, german)
        val subtitle = listOf(summary.subtitle, walkAdvice.label)
            .filter(String::isNotBlank)
            .joinToString(" · ")
        val accentHex = when (summary.severity) {
            TransitSeverity.ON_TIME -> "#34D399"
            TransitSeverity.MINOR_DELAY -> "#FBBF24"
            TransitSeverity.MAJOR_DELAY, TransitSeverity.CANCELLED -> "#FA233B"
        }
        val icon = if (summary.severity == TransitSeverity.CANCELLED || summary.severity == TransitSeverity.MAJOR_DELAY) "⚠️" else "🚆"
        val category = if (german) "ÖPNV · ${dbfBoard.station}" else "TRANSIT · ${dbfBoard.station}"
        val card = TvDreamInsightCard(category, icon, summary.headline, subtitle, accentHex)
        val commute = directionSummary.ifBlank { ticker }.ifBlank { base.commuteStatus }
        return base.copy(
            commuteStatus = commute,
            insights = listOf(card) + base.insights,
            isFallback = false,
        )
    }

    private fun parseHubJson(json: JSONObject, settings: TvDreamSettings): TvDreamIntelligence {
        val wallpapers = mutableListOf<TvDreamWallpaper>()
        if (settings.customUrl.startsWith("http")) wallpapers.add(TvDreamWallpaper(settings.customUrl, "Custom Backdrop", "Custom"))
        json.optJSONArray("wallpapers")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val u = o.optString("url")
                if (u.startsWith("http")) wallpapers.add(TvDreamWallpaper(u, o.optString("title", "Ambient Backdrop"), o.optString("source", "Hermes Hub"), o.optString("author", "")))
            }
        }
        if (wallpapers.isEmpty()) wallpapers.addAll(FALLBACK_WALLPAPERS)
        val weather = json.optJSONObject("weather") ?: JSONObject()
        val sh = json.optJSONObject("smarthome") ?: JSONObject()
        val briefing = json.optJSONObject("ai_briefing") ?: JSONObject()
        val fleet = json.optJSONObject("fleet") ?: JSONObject()
        val hourly = buildList {
            weather.optJSONArray("hourly_forecast")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val h = arr.optJSONObject(i) ?: continue
                    add(TvDreamHourlyForecast(h.optString("time"), h.optString("icon", "🌤"), h.optString("temp")))
                }
            }
        }
        val insights = buildList {
            json.optJSONArray("insights")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val cat = o.optString("category", "INSIGHT")
                    if (!settings.showSmartHome && cat.contains("SMART HOME", true)) continue
                    if (!settings.showAgents && cat.contains("SWARM", true)) continue
                    if (!settings.showMedia && cat.contains("PLAYING", true)) continue
                    add(TvDreamInsightCard(cat, o.optString("icon", "✨"), o.optString("title"), o.optString("subtitle"), o.optString("accent", "#06B6D4")))
                }
            }
        }
        val kpis = buildList { json.optJSONArray("kpis")?.let { arr -> for (i in 0 until arr.length()) add(arr.optString(i)) } }
        val (liveCards, liveKpis) = HermesTvDreamLiveHelper.extractLiveCardsAndKpis(json)
        val mergedInsights = (liveCards + insights).distinctBy { "${it.category}:${it.title}" }
        val mergedKpis = (liveKpis + kpis).distinct()
        val media = buildList { sh.optJSONArray("media_playing")?.let { arr -> for (i in 0 until arr.length()) add(arr.optString(i)) } }
        publishHaMediaFromHub(json.optJSONArray("ha_media_sessions"), settings)
        return TvDreamIntelligence(
            weatherFormatted = weather.optString("formatted"), weatherSubtitle = weather.optString("subtitle"),
            location = weather.optString("location"), warning = HermesTvDreamLiveHelper.formatHaWarning(weather),
            hourlyForecast = hourly, commuteStatus = json.optString("commute"), mediaPlaying = media,
            aiGreeting = briefing.optString("greeting").trim(), aiNarrative = briefing.optString("narrative").trim(),
            activeAgents = fleet.optInt("paseo_running", json.optInt("active_agents", 0)),
            insights = mergedInsights, kpis = mergedKpis, wallpapers = wallpapers,
        )
    }

    private fun publishHaMediaFromHub(arr: JSONArray?, settings: TvDreamSettings) {
        val bus = de.faserf.common.NowPlayingDreamBus
        val src = de.faserf.wallpaperstyle.MediaWallpaperSource.HA_REMOTE_MEDIA
        if (!settings.dynamicMediaIncludeHaPlayers) { bus.clearSource(src); return }
        if (arr == null || arr.length() == 0) { bus.markSourceStopped(src); return }
        var picked: JSONObject? = null
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (item.optString("state") == "playing") { picked = item; break }
            if (picked == null) picked = item
        }
        val active = picked ?: return
        val title = active.optString("title").trim()
        val artist = active.optString("artist").trim()
        if (title.isBlank() && artist.isBlank()) return
        val rawPic = active.optString("artwork_url").trim()
        val fullPic = when {
            rawPic.startsWith("http") -> rawPic
            rawPic.startsWith("/") && settings.haUrl.startsWith("http") -> "${settings.haUrl}$rawPic"
            else -> ""
        }
        val isPlaying = active.optString("state") == "playing"
        val status = if (isPlaying) de.faserf.wallpaperstyle.MediaPlaybackStatus.PLAYING else de.faserf.wallpaperstyle.MediaPlaybackStatus.PAUSED
        bus.updateSource(
            src,
            de.faserf.common.DreamNowPlayingSnapshot(
                title = title, artist = artist.ifBlank { active.optString("app_name") },
                album = active.optString("album"), artworkUrl = fullPic, backdropUrl = fullPic,
                isPlaying = isPlaying, source = src, playbackStatus = status,
            ),
        )
    }

    private fun fetchBingDirect(): List<TvDreamWallpaper> = runCatching {
        val req = Request.Builder().url("https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=6").build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val images = JSONObject(resp.body?.string() ?: "{}").optJSONArray("images") ?: return emptyList()
            buildList {
                for (i in 0 until images.length()) {
                    val img = images.optJSONObject(i) ?: continue
                    val rel = img.optString("url")
                    if (rel.isBlank()) continue
                    val full = if (rel.startsWith("/")) "https://www.bing.com$rel" else rel
                    add(TvDreamWallpaper(full, img.optString("title", "Bing Daily 4K").take(80), "Bing Daily 4K", "Microsoft Bing"))
                }
            }
        }
    }.getOrDefault(emptyList())
}
