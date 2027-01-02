package app.flick.tv.home

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.MusicRecItem
import de.faserf.common.SmartFeedAction
import de.faserf.common.SmartFeedCard
import de.faserf.common.SmartFeedEngine
import de.faserf.common.SmartMusicRecommendationEngine
import de.faserf.common.TuningConfig
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.NativePlayerUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

private const val FEED_CACHE_PREFS = "faserf_smart_feed_cache"
private const val KEY_HA_CARDS_JSON = "ha_cards_json_v2"
private const val KEY_AI_MUSIC_CARD_JSON = "ai_music_card_json_v1"
private const val KEY_LAST_FETCH_AT_MS = "last_fetch_at_ms_v1"
internal const val SMART_FEED_TTL_MS = 5 * 60 * 1000L

internal fun computeSmartFeedDelayMs(
    lastFetchAtMs: Long,
    nowMs: Long,
    hasCachedCards: Boolean,
    ttlMs: Long = SMART_FEED_TTL_MS,
    minDelayMs: Long = 2_500L,
): Long {
    if (!hasCachedCards || lastFetchAtMs <= 0L) return minDelayMs
    val ageMs = nowMs - lastFetchAtMs
    return if (ageMs in 0L until ttlMs) (ttlMs - ageMs).coerceAtLeast(minDelayMs) else minDelayMs
}

/**
 * Remembers the live Smart Feed list with instant warm-start from SharedPreferences
 * and refreshes HA/Hermes/OmniRoute cards every 5 minutes without UI pop-in.
 */
@Composable
internal fun rememberSmartFeedCards(
    ecoCfg: FaserfRuntimeConfig,
    tuning: TuningConfig,
    isPhoneMode: Boolean,
    installedPackages: Set<String>,
    playbackController: FaserfPlaybackController? = null,
): List<SmartFeedCard> {
    val context = LocalContext.current
    val playerBadgeFlow = remember(playbackController) {
        playbackController?.uiState?.let { flow ->
            kotlinx.coroutines.flow.flow {
                var lastKey: String? = null
                flow.collect { ui ->
                    val key = "${ui.track?.id}|${ui.track?.title}|${ui.track?.artist}|${ui.track?.artworkUrl}|${ui.isPlaying}|${ui.codecBadge}"
                    if (key != lastKey) {
                        lastKey = key
                        emit(ui)
                    }
                }
            }
        }
    }
    val playerUi = playerBadgeFlow?.collectAsStateWithLifecycle(initialValue = null)?.value
    var haCards by remember { mutableStateOf<List<SmartFeedCard>>(emptyList()) }
    var aiMusicCard by remember { mutableStateOf<SmartFeedCard?>(null) }
    var hermesHubCard by remember { mutableStateOf<SmartFeedCard?>(null) }
    var lastFetchAtMs by remember { mutableStateOf(0L) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val inboxItems by de.faserf.common.notify.LauncherNotificationHub.inbox.items.collectAsStateWithLifecycle()
    val heroExcludedTitles by de.faserf.common.notify.LauncherNotificationHub.activeHeroExcludedTitles.collectAsStateWithLifecycle()

    LaunchedEffect(context) {
        val (cachedHa, cachedMusic, cachedAt) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            Triple(loadCachedHaCards(context), loadCachedAiMusicCard(context), loadLastFetchAtMs(context))
        }
        if (haCards.isEmpty() && cachedHa.isNotEmpty()) haCards = cachedHa
        if (aiMusicCard == null && cachedMusic != null) aiMusicCard = cachedMusic
        if (lastFetchAtMs == 0L && cachedAt > 0L) lastFetchAtMs = cachedAt
    }

    LaunchedEffect(
        lifecycleOwner,
        ecoCfg.haUrl,
        ecoCfg.haToken,
        ecoCfg.hermesHubEnabled,
        ecoCfg.hermesHubUrl,
        ecoCfg.omniRouteUrl,
        ecoCfg.omniRouteApiKey,
        ecoCfg.omniRouteModel,
        ecoCfg.mediaHubUrl,
        ecoCfg.mediaHubToken,
        ecoCfg.mediaHubNativeEnabled,
        ecoCfg.mediaHubTabEnabled,
        isPhoneMode,
    ) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val initialDelay = computeSmartFeedDelayMs(
                lastFetchAtMs = lastFetchAtMs.takeIf { it > 0L } ?: loadLastFetchAtMs(context),
                nowMs = System.currentTimeMillis(),
                hasCachedCards = haCards.isNotEmpty() || aiMusicCard != null,
            )
            delay(initialDelay)
            while (true) {
                app.flick.tv.platform.TvIdlePowerController.awaitActive()
                app.flick.tv.platform.TvLowRamInteractionGuard.awaitIdleWindow(context, 3_000L)
                val freshHa = SmartFeedEngine.fetchHaBriefingCards(ecoCfg, isPhone = isPhoneMode)
                if (freshHa != haCards && (freshHa.isNotEmpty() || !ecoCfg.haConfigured)) {
                    haCards = freshHa
                    saveCachedHaCards(context, freshHa)
                }
                val musicEnabled = ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubTabEnabled
                val freshMusic = if (musicEnabled) {
                    try {
                        SmartMusicRecommendationEngine.fetchRecommendations(ecoCfg)
                            ?.let { buildAiMusicPickCard(ecoCfg, it.hero) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                } else {
                    null
                }
                if (freshMusic != aiMusicCard && (freshMusic != null || !musicEnabled)) {
                    aiMusicCard = freshMusic
                    saveCachedAiMusicCard(context, freshMusic)
                }
                val freshHub = SmartFeedEngine.fetchHermesHubTip(ecoCfg, isPhoneMode)
                if (freshHub != hermesHubCard) hermesHubCard = freshHub
                val nowMs = System.currentTimeMillis()
                lastFetchAtMs = nowMs
                saveLastFetchAtMs(context, nowMs)
                delay(SMART_FEED_TTL_MS)
            }
        }
    }

    return remember(ecoCfg, tuning.ambilightEnabled, tuning.ambilightSegmentEntities, tuning.ambilightWholeEntities, isPhoneMode, installedPackages, haCards, aiMusicCard, hermesHubCard, inboxItems, heroExcludedTitles) {
        val hubClusterCards = de.faserf.common.notify.LauncherNotificationHub.toSmartChannelHubCards(ecoCfg, excludedTitles = heroExcludedTitles)
        val unifiedInboxCards = de.faserf.common.notify.LauncherNotificationHub.toSmartFeedCards(ecoCfg, excludedTitles = heroExcludedTitles)
        val base = SmartFeedEngine.buildLocalFeed(
            cfg = ecoCfg,
            isPhone = isPhoneMode,
            installedPackages = installedPackages,
            ambilightConfigured = tuning.segmentEntityList().isNotEmpty() || tuning.wholeEntityList().isNotEmpty(),
            ambilightEnabled = tuning.ambilightEnabled,
        )
        val extras = buildList {
            addAll(hubClusterCards)
            addAll(unifiedInboxCards)
            addAll(haCards)
            aiMusicCard?.takeIf { ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubTabEnabled }?.let(::add)
            hermesHubCard?.let(::add)
        }
        (extras + base)
            .filterNot { c ->
                de.faserf.notify.feed.SmartChannelNotificationAggregator.isGenericFillerCard(c.id, c.title, c.subtitle)
            }
            .filterNot { c -> c.title.trim().lowercase() in heroExcludedTitles }
            .distinctBy { it.id }
            .groupBy { c ->
                val badgeKey = c.badge.substringBefore('·').trim().lowercase()
                val titleKey = c.title.trim().lowercase()
                "$badgeKey|$titleKey"
            }
            .values
            .map { group -> group.maxByOrNull { it.quickActions.size } ?: group.first() }
    }
}

private fun buildAiMusicPickCard(
    ecoCfg: FaserfRuntimeConfig,
    hero: MusicRecItem?,
): SmartFeedCard? {
    if (!ecoCfg.mediaHubNativeEnabled || !ecoCfg.mediaHubTabEnabled) return null
    val item = hero ?: return null
    val title = item.title.trim().ifBlank { return null }
    val subtitle = listOf(item.artist.trim(), item.reason.trim())
        .filter { it.isNotBlank() }
        .joinToString(" • ")
        .ifBlank { item.mood.trim().ifBlank { "Curated for right now" } }
    return SmartFeedCard(
        id = "ai_music_pick",
        badge = "AI MUSIC PICK",
        title = title,
        subtitle = subtitle,
        actionType = "tab_music",
        target = item.mood,
        accentHex = "#22D3EE",
        imageUrl = item.artworkUrl,
        iconKey = "music",
    )
}

private fun saveCachedAiMusicCard(context: Context, card: SmartFeedCard?) {
    runCatching {
        val editor = context.getSharedPreferences(FEED_CACHE_PREFS, Context.MODE_PRIVATE).edit()
        if (card == null) editor.remove(KEY_AI_MUSIC_CARD_JSON)
        else editor.putString(KEY_AI_MUSIC_CARD_JSON, cardToJson(card).toString())
        editor.apply()
    }
}

private fun loadCachedAiMusicCard(context: Context): SmartFeedCard? = runCatching {
    val raw = context.getSharedPreferences(FEED_CACHE_PREFS, Context.MODE_PRIVATE)
        .getString(KEY_AI_MUSIC_CARD_JSON, null) ?: return null
    jsonToCard(JSONObject(raw))
}.getOrNull()

private fun saveLastFetchAtMs(context: Context, atMs: Long) {
    runCatching { context.getSharedPreferences(FEED_CACHE_PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_LAST_FETCH_AT_MS, atMs).apply() }
}

private fun loadLastFetchAtMs(context: Context): Long = runCatching {
    context.getSharedPreferences(FEED_CACHE_PREFS, Context.MODE_PRIVATE).getLong(KEY_LAST_FETCH_AT_MS, 0L)
}.getOrDefault(0L)

private fun saveCachedHaCards(context: Context, cards: List<SmartFeedCard>) {
    runCatching {
        val arr = JSONArray()
        cards.forEach { arr.put(cardToJson(it)) }
        context.getSharedPreferences(FEED_CACHE_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HA_CARDS_JSON, arr.toString())
            .apply()
    }
}

private fun loadCachedHaCards(context: Context): List<SmartFeedCard> = runCatching {
    val raw = context.getSharedPreferences(FEED_CACHE_PREFS, Context.MODE_PRIVATE)
        .getString(KEY_HA_CARDS_JSON, null) ?: return emptyList()
    val arr = JSONArray(raw)
    buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            add(jsonToCard(o))
        }
    }
}.getOrDefault(emptyList())

private fun cardToJson(c: SmartFeedCard): JSONObject {
    val qa = JSONArray()
    c.quickActions.forEach { a ->
        qa.put(JSONObject().put("id", a.id).put("label", a.label).put("actionType", a.actionType).put("target", a.target))
    }
    return JSONObject()
        .put("id", c.id)
        .put("badge", c.badge)
        .put("title", c.title)
        .put("subtitle", c.subtitle)
        .put("actionType", c.actionType)
        .put("target", c.target)
        .put("accentHex", c.accentHex)
        .put("qrUrl", c.qrUrl)
        .put("qrCaption", c.qrCaption)
        .put("imageUrl", c.imageUrl)
        .put("iconKey", c.iconKey)
        .put("quickActions", qa)
}

private fun jsonToCard(o: JSONObject): SmartFeedCard {
    val qaArr = o.optJSONArray("quickActions") ?: JSONArray()
    val qa = buildList {
        for (j in 0 until qaArr.length()) {
            val a = qaArr.optJSONObject(j) ?: continue
            add(SmartFeedAction(a.optString("id"), a.optString("label"), a.optString("actionType"), a.optString("target")))
        }
    }
    return SmartFeedCard(
        id = o.optString("id"),
        badge = o.optString("badge"),
        title = o.optString("title"),
        subtitle = o.optString("subtitle"),
        actionType = o.optString("actionType"),
        target = o.optString("target"),
        accentHex = o.optString("accentHex", "#38BDF8"),
        qrUrl = o.optString("qrUrl"),
        qrCaption = o.optString("qrCaption"),
        imageUrl = o.optString("imageUrl"),
        iconKey = o.optString("iconKey"),
        quickActions = qa,
    )
}
