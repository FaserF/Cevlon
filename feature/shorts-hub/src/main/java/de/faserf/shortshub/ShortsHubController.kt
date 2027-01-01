// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub

import de.faserf.common.FaserfLogger
import de.faserf.notify.EscalationPreset
import de.faserf.notify.EscalationTier
import de.faserf.notify.escalation.EscalationEngine
import de.faserf.pwaengine.EmergencyMediaService
import de.faserf.pwaengine.PwaSessionBridge
import de.faserf.shorts.OnDeviceShortVectorEngine
import de.faserf.shorts.ShortEngagementEvent
import de.faserf.shorts.ShortFeedFilter
import de.faserf.shorts.ShortFeedRanker
import de.faserf.shorts.ShortItem
import de.faserf.shorts.ShortProvider
import de.faserf.shorts.ShortUrlParser
import de.faserf.shorts.ShortsFeedConfig
import de.faserf.shorts.ShortsProviderMode
import de.faserf.shorts.ShortsRemoteVectorClient
import de.faserf.shortshub.providers.EncryptedProviderSessionVault
import de.faserf.shortshub.providers.InstagramReelsAdapter
import de.faserf.shortshub.providers.ShortsVaultPwaSessionBridge
import de.faserf.shortshub.providers.TikTokShortsAdapter
import de.faserf.shortshub.providers.YouTubeShortsAdapter
import de.faserf.videoengine.VideoComment
import de.faserf.videoengine.auth.LocalVideoLibraryStore
import de.faserf.videoengine.innertube.InnerTubeClient
import de.faserf.wellbeing.CommitmentLockEvaluator
import de.faserf.wellbeing.PolicyChangeResult
import de.faserf.wellbeing.WellbeingEngine
import de.faserf.wellbeing.WellbeingGateDecision
import de.faserf.wellbeing.WellbeingPolicy
import de.faserf.wellbeing.WellbeingPreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Central orchestrator for the Phone & Android TV Shorts Virtual App.
 * Connects zero-login native YouTube Shorts, hybrid Instagram Reels & TikTok adapters,
 * on-device 256-dim vector personalization, configurable mix weighting, Emergency Web PWA
 * fallback, optional cross-platform PG18 `pgvector` hub sync, and Wellbeing gates.
 */
class ShortsHubController(
    storageDir: File,
    private val innerTube: InnerTubeClient,
    private val sessionVault: EncryptedProviderSessionVault,
    private val hasYouTubeVaultAuth: () -> Boolean,
    private val localVideoLibrary: LocalVideoLibraryStore? = null,
    private val hermesUrlProvider: () -> String = { "" },
    private val hermesTokenProvider: () -> String = { "" },
    private val mediaHubUrlProvider: () -> String = { "" },
    private val mediaHubTokenProvider: () -> String = { "" },
    private val nowMsProvider: () -> Long = { System.currentTimeMillis() },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val vectorEngine = OnDeviceShortVectorEngine()
    val wellbeingEngine = WellbeingEngine()
    private val ranker = ShortFeedRanker(vectorEngine)
    private val remoteClient = ShortsRemoteVectorClient()
    private val coordinator = ShortsSyncAndMixCoordinator(
        storageDir = storageDir,
        scope = scope,
        vectorEngine = vectorEngine,
        remoteClient = remoteClient,
        hermesUrlProvider = hermesUrlProvider,
        hermesTokenProvider = hermesTokenProvider,
        nowMsProvider = nowMsProvider,
    )

    val pwaSessionBridge: PwaSessionBridge = ShortsVaultPwaSessionBridge(sessionVault)

    private val _uiState = MutableStateFlow(ShortsHubUiState())
    val uiState: StateFlow<ShortsHubUiState> = _uiState.asStateFlow()

    val youtubeAdapter = YouTubeShortsAdapter(
        innerTube = innerTube,
        hasVideoVaultAuth = hasYouTubeVaultAuth,
        modeProvider = { _uiState.value.feedConfig.modeFor(ShortProvider.YOUTUBE) },
    )
    val instagramAdapter = InstagramReelsAdapter(
        sessionVault = sessionVault,
        remoteClient = remoteClient,
        mediaHubUrlProvider = mediaHubUrlProvider,
        mediaHubTokenProvider = mediaHubTokenProvider,
        modeProvider = { _uiState.value.feedConfig.modeFor(ShortProvider.INSTAGRAM) },
    )
    val tiktokAdapter = TikTokShortsAdapter(
        sessionVault = sessionVault,
        remoteClient = remoteClient,
        mediaHubUrlProvider = mediaHubUrlProvider,
        mediaHubTokenProvider = mediaHubTokenProvider,
        modeProvider = { _uiState.value.feedConfig.modeFor(ShortProvider.TIKTOK) },
    )

    private val rawPool = ConcurrentHashMap<String, ShortItem>()
    private val seenKeys = ConcurrentHashMap.newKeySet<String>()
    private val loadFeedMutex = Mutex()
    @Volatile private var nextYtCursor = ""
    @Volatile private var currentItemStartedMs = 0L
    @Volatile private var pinnedDeepLinkKey: String? = null
    @Volatile private var activePauseCallback: (() -> Unit)? = null

    init {
        storageDir.mkdirs()
        loadPersistedState()
    }

    fun registerActivePauseCallback(callback: (() -> Unit)?) { activePauseCallback = callback }
    fun pauseActivePlayback() { activePauseCallback?.invoke() }
    fun openEmergencyPwa(service: EmergencyMediaService) { pauseActivePlayback(); _uiState.update { it.copy(emergencyPwaService = service) } }
    fun closeEmergencyPwa() { _uiState.update { it.copy(emergencyPwaService = null, providerStatuses = buildStatuses(it.settings)) } }

    fun evaluateEntryGate() {
        val now = nowMsProvider(); val s = _uiState.value
        val (effectivePolicy, resolvedUsage) = CommitmentLockEvaluator.resolvePendingIfMature(s.policy, s.usage, now)
        val rolled = wellbeingEngine.rolloverDayIfNeeded(resolvedUsage, now)
        val decision = wellbeingEngine.evaluateEntry(effectivePolicy, rolled, now, startDelayCompleted = s.startDelayCompleted)
        _uiState.update { it.copy(policy = effectivePolicy, usage = rolled, gateDecision = decision, providerStatuses = buildStatuses(it.settings)) }
        if (effectivePolicy != s.policy || rolled != s.usage) coordinator.persistWellbeing(effectivePolicy, rolled)
    }

    fun completeStartDelay() { _uiState.update { it.copy(startDelayCompleted = true) }; evaluateEntryGate() }

    fun dismissMicroBreakOrBatch() {
        val resetEsc = EscalationEngine.initial(EscalationPreset.SHORTS_AGGRESSIVE)
        _uiState.update {
            val nextUsage = wellbeingEngine.resetBatchCounter(it.usage)
            coordinator.persistWellbeing(it.policy, nextUsage)
            it.copy(usage = nextUsage, escalationSpec = resetEsc, gateDecision = WellbeingGateDecision.Allowed(dopamineSaturation = wellbeingEngine.calculateDopamineSaturation(it.policy, nextUsage.sessionWatchedSec)))
        }
    }

    fun grantWellbeingExtension() {
        val now = nowMsProvider()
        _uiState.update {
            val nextEsc = EscalationEngine.snooze(it.escalationSpec)
            val nextUsage = if (nextEsc.tier == EscalationTier.CRITICAL_OVERLAY) it.usage else wellbeingEngine.grantExtension(it.policy, it.usage, now)
            it.copy(
                usage = nextUsage,
                escalationSpec = nextEsc,
                gateDecision = wellbeingEngine.evaluateEntry(it.policy, nextUsage, now, startDelayCompleted = true),
                statusBanner = if (nextEsc.tier == EscalationTier.CRITICAL_OVERLAY) "Snooze cap reached — hold to dismiss break required" else it.statusBanner,
            )
        }
        persistAndSyncWellbeing()
    }

    fun onWatchTick(deltaSec: Long = 1L) {
        val now = nowMsProvider()
        _uiState.update { s ->
            if (s.gateDecision !is WellbeingGateDecision.Allowed) return@update s
            val nextUsage = wellbeingEngine.recordWatchTick(s.policy, s.usage, deltaSec, now)
            val nextGate = wellbeingEngine.evaluateEntry(s.policy, nextUsage, now, startDelayCompleted = true)
            s.copy(usage = nextUsage, gateDecision = nextGate, escalationSpec = if (nextGate !is WellbeingGateDecision.Allowed) EscalationEngine.escalate(s.escalationSpec) else s.escalationSpec)
        }
        _uiState.value.let { if (it.usage.watchedSecToday % 10L == 0L) coordinator.persistWellbeing(it.policy, it.usage) }
    }

    fun applyPreset(preset: WellbeingPreset) { requestPolicyChange(preset.toPolicy()) }

    fun requestPolicyChange(proposed: WellbeingPolicy): PolicyChangeResult {
        val result = CommitmentLockEvaluator.evaluateChange(_uiState.value.policy, proposed, nowMsProvider())
        when (result) {
            is PolicyChangeResult.AppliedImmediately -> {
                _uiState.update { it.copy(policy = result.policy, usage = it.usage.copy(pendingPolicyChange = null), statusBanner = "Wellbeing updated") }
                evaluateEntryGate()
            }
            is PolicyChangeResult.DeferredByCommitmentLock -> {
                _uiState.update { it.copy(usage = it.usage.copy(pendingPolicyChange = result.pending), statusBanner = "Commitment Lock active — change scheduled") }
            }
        }
        persistAndSyncWellbeing()
        return result
    }

    fun cancelPendingPolicyChange() {
        _uiState.update { it.copy(usage = it.usage.copy(pendingPolicyChange = null), statusBanner = "Scheduled change cancelled") }
        coordinator.persistWellbeing(_uiState.value.policy, _uiState.value.usage)
    }

    fun updateSettings(transform: (ShortsSettings) -> ShortsSettings) {
        _uiState.update { s ->
            val next = transform(s.settings)
            coordinator.persistSettings(next)
            s.copy(settings = next, providerStatuses = buildStatuses(next))
        }
    }

    fun updateFeedConfig(transform: (ShortsFeedConfig) -> ShortsFeedConfig) {
        _uiState.update { s ->
            val next = transform(s.feedConfig)
            coordinator.persistFeedConfig(next)
            coordinator.syncLibraryAsync(s.settings.pgVectorSyncEnabled, s.likedIds, s.savedIds, s.subscribedCreators, next)
            s.copy(feedConfig = next)
        }
        _uiState.update { it.copy(providerStatuses = buildStatuses(it.settings)) }
        rerankFeed()
    }

    fun completeOnboarding(selectedTopics: List<String>, importLocalYouTubeSeed: Boolean) {
        vectorEngine.applyOnboardingInterests(selectedTopics)
        if (importLocalYouTubeSeed) seedFromLocalVideoLibrary()
        updateSettings { it.copy(onboardingCompleted = true, localVideoSeedEnabled = importLocalYouTubeSeed) }
        refreshInspection()
        coordinator.persistVector()
        scope.launch { loadFeed(reset = true) }
    }

    fun seedFromLocalVideoLibrary() {
        val store = localVideoLibrary ?: return
        runCatching {
            val snap = store.snapshot()
            vectorEngine.seedFromLocalVideoLibrary(
                snap.subscribedChannels.map { it.channelName.ifBlank { it.title } },
                snap.watchHistory.take(30).map { it.title },
            )
            refreshInspection()
            coordinator.persistVector()
        }.onFailure { FaserfLogger.w(TAG, "Local seed import failed: ${it.message}", it) }
    }

    fun setFilter(filter: ShortFeedFilter) {
        _uiState.update { it.copy(filter = filter, activeIndex = 0) }
        rerankFeed()
        if (_uiState.value.feed.size < 3) scope.launch { loadFeed(reset = false) }
    }

    suspend fun loadFeed(reset: Boolean = false) {
        if (!loadFeedMutex.tryLock()) return
        try {
            _uiState.update { it.copy(isLoadingFeed = true, errorMessage = "") }
            if (reset) nextYtCursor = ""
            val cfg = _uiState.value.feedConfig
            val anonSetting = _uiState.value.settings.anonymousYouTubeMode
            val seeds = (cfg.topicSeeds + vectorEngine.topSeedTopics(limit = 4)).distinct().take(6)

            val ytEnabled = cfg.isNativeFeedEnabled(ShortProvider.YOUTUBE)
            val ytAnon = anonSetting || cfg.modeFor(ShortProvider.YOUTUBE) == ShortsProviderMode.PUBLIC_NO_LOGIN
            val ytResult = if (ytEnabled) runCatchingNonCancel { youtubeAdapter.fetchFeed(seeds, nextYtCursor, ytAnon) } else Result.success(emptyList<ShortItem>() to "")
            val (ytItems, ytNext) = ytResult.getOrDefault(emptyList<ShortItem>() to "")

            val igDeferred = scope.async {
                if (!cfg.isNativeFeedEnabled(ShortProvider.INSTAGRAM)) emptyList()
                else runCatchingNonCancel { instagramAdapter.fetchFeed(seeds, "", anonSetting || cfg.modeFor(ShortProvider.INSTAGRAM) == ShortsProviderMode.PUBLIC_NO_LOGIN).first }.getOrDefault(emptyList())
            }
            val ttDeferred = scope.async {
                if (!cfg.isNativeFeedEnabled(ShortProvider.TIKTOK)) emptyList()
                else runCatchingNonCancel { tiktokAdapter.fetchFeed(seeds, "", anonSetting || cfg.modeFor(ShortProvider.TIKTOK) == ShortsProviderMode.PUBLIC_NO_LOGIN).first }.getOrDefault(emptyList())
            }
            nextYtCursor = ytNext
            val igItems = igDeferred.await()
            val ttItems = ttDeferred.await()
            ytItems.forEach { rawPool[it.itemKey] = it }
            igItems.forEach { rawPool[it.itemKey] = it }
            ttItems.forEach { rawPool[it.itemKey] = it }

            val anyEnabled = ShortProvider.entries.any { cfg.isNativeFeedEnabled(it) }
            val suggestPwa = if (anyEnabled && ytItems.isEmpty() && igItems.isEmpty() && ttItems.isEmpty() && rawPool.isEmpty()) {
                coordinator.recordNativeFailure()
            } else if (ytItems.isNotEmpty() || igItems.isNotEmpty() || ttItems.isNotEmpty()) {
                coordinator.recordNativeSuccess()
            } else {
                coordinator.shouldSuggestEmergencyPwa()
            }
            rerankFeed()
            _uiState.update { it.copy(providerStatuses = buildStatuses(it.settings), suggestEmergencyPwa = suggestPwa) }
            val first = _uiState.value.feed.firstOrNull()
            if (first != null && !first.isPlayableNatively) resolveItemStream(first)
        } finally {
            _uiState.update { it.copy(isLoadingFeed = false) }
            loadFeedMutex.unlock()
        }
    }

    suspend fun openByUrlOrId(rawUrlOrId: String, providerHint: String? = null) {
        val parsed = ShortUrlParser.parse(rawUrlOrId)
        val targetProvider = parsed?.provider ?: ShortProvider.fromId(providerHint) ?: ShortProvider.YOUTUBE
        _uiState.update { it.copy(isResolvingDeepLink = true, errorMessage = "") }
        try {
            val resolved = resolveProviderItem(targetProvider, rawUrlOrId) ?: return
            rawPool[resolved.itemKey] = resolved
            pinnedDeepLinkKey = resolved.itemKey
            _uiState.update { s ->
                val rest = s.feed.filterNot { it.itemKey == resolved.itemKey }
                s.copy(feed = listOf(resolved) + rest, activeIndex = 0, deepLinkNonce = s.deepLinkNonce + 1, providerStatuses = buildStatuses(s.settings))
            }
            if (_uiState.value.feed.size < 3) scope.launch { loadFeed(reset = false) }
        } finally {
            _uiState.update { it.copy(isResolvingDeepLink = false) }
        }
    }

    suspend fun resolveItemStream(item: ShortItem): ShortItem? {
        if (item.isPlayableNatively && item.streamUrl.isNotBlank()) return item
        val target = if (item.provider == ShortProvider.YOUTUBE) item.externalId else item.canonicalUrl
        val resolved = resolveProviderItem(item.provider, target)
        if (resolved == null) {
            val suggest = coordinator.recordNativeFailure()
            _uiState.update { it.copy(suggestEmergencyPwa = suggest) }
            return null
        }
        if (resolved.isPlayableNatively) {
            _uiState.update { it.copy(suggestEmergencyPwa = coordinator.recordNativeSuccess()) }
        }
        rawPool[resolved.itemKey] = resolved
        _uiState.update { s -> s.copy(feed = s.feed.map { if (it.itemKey == resolved.itemKey) resolved else it }) }
        return resolved
    }

    private suspend fun resolveProviderItem(provider: ShortProvider, raw: String): ShortItem? {
        val anon = _uiState.value.settings.anonymousYouTubeMode ||
            _uiState.value.feedConfig.modeFor(provider) == ShortsProviderMode.PUBLIC_NO_LOGIN
        return when (provider) {
            ShortProvider.YOUTUBE -> youtubeAdapter.resolveByUrlOrId(raw, anon)
            ShortProvider.INSTAGRAM -> instagramAdapter.resolveByUrlOrId(raw, anon)
            ShortProvider.TIKTOK -> tiktokAdapter.resolveByUrlOrId(raw, anon)
        }
    }

    fun onPageChanged(newIndex: Int, previousWatchMs: Long) {
        val s = _uiState.value
        val prevItem = s.feed.getOrNull(s.activeIndex)
        val now = nowMsProvider()
        if (prevItem != null && prevItem.itemKey != s.feed.getOrNull(newIndex)?.itemKey) {
            if (pinnedDeepLinkKey == prevItem.itemKey) pinnedDeepLinkKey = null
            val watchedMs = previousWatchMs.takeIf { it > 0L } ?: (if (currentItemStartedMs > 0L) now - currentItemStartedMs else 0L)
            recordSignal(ShortEngagementEvent(item = prevItem, watchDurationMs = watchedMs, timestampMs = now))
            seenKeys += prevItem.itemKey
            val nextUsage = wellbeingEngine.recordItemCompleted(s.policy, s.usage, now)
            val gate = wellbeingEngine.evaluateItemTransition(s.policy, nextUsage, now)
            _uiState.update { it.copy(usage = nextUsage, gateDecision = gate, historyItems = (listOf(prevItem) + it.historyItems.filterNot { h -> h.itemKey == prevItem.itemKey }).take(100)) }
            coordinator.persistWellbeing(s.policy, nextUsage)
            persistAndSyncLibrary()
        }
        currentItemStartedMs = now
        _uiState.update { it.copy(activeIndex = newIndex.coerceIn(0, (it.feed.size - 1).coerceAtLeast(0))) }
        _uiState.value.feed.getOrNull(newIndex)?.let { cur -> scope.launch { resolveItemStream(cur) } }
        _uiState.value.feed.getOrNull(newIndex + 1)?.let { nxt -> scope.launch { resolveItemStream(nxt) } }
        if (newIndex >= _uiState.value.feed.size - 4) scope.launch { loadFeed(reset = false) }
    }

    suspend fun search(query: String) {
        val clean = query.trim()
        _uiState.update { it.copy(searchQuery = clean, isSearching = clean.isNotBlank()) }
        if (clean.isEmpty()) {
            _uiState.update { it.copy(discoverResults = emptyList(), isSearching = false) }
            return
        }
        val anon = _uiState.value.settings.anonymousYouTubeMode
        val hits = buildList {
            ShortUrlParser.parse(clean)?.let { parsed -> resolveProviderItem(parsed.provider, clean)?.let(::add) }
            addAll(runCatchingNonCancel { youtubeAdapter.search(clean, anonymousMode = anon).first }.getOrDefault(emptyList()))
        }.distinctBy { it.itemKey }
        hits.forEach { rawPool[it.itemKey] = it }
        _uiState.update { it.copy(discoverResults = hits, isSearching = false) }
    }

    fun toggleLike(item: ShortItem) {
        val wasLiked = item.itemKey in _uiState.value.likedIds
        _uiState.update { s -> s.copy(likedIds = if (wasLiked) s.likedIds - item.itemKey else s.likedIds + item.itemKey, dislikedIds = s.dislikedIds - item.itemKey) }
        if (!wasLiked) recordSignal(ShortEngagementEvent(item = item, liked = true, timestampMs = nowMsProvider()))
        persistAndSyncLibrary()
    }

    fun toggleDislike(item: ShortItem) {
        val was = item.itemKey in _uiState.value.dislikedIds
        _uiState.update { s -> s.copy(dislikedIds = if (was) s.dislikedIds - item.itemKey else s.dislikedIds + item.itemKey, likedIds = s.likedIds - item.itemKey) }
        if (!was) recordSignal(ShortEngagementEvent(item = item, disliked = true, timestampMs = nowMsProvider()))
        persistAndSyncLibrary()
    }

    fun toggleSave(item: ShortItem) {
        val was = item.itemKey in _uiState.value.savedIds
        _uiState.update { s ->
            val nextSaved = if (was) s.savedIds - item.itemKey else s.savedIds + item.itemKey
            val nextList = if (was) s.savedItems.filterNot { it.itemKey == item.itemKey } else listOf(item) + s.savedItems.filterNot { it.itemKey == item.itemKey }
            s.copy(savedIds = nextSaved, savedItems = nextList)
        }
        if (!was) recordSignal(ShortEngagementEvent(item = item, saved = true, timestampMs = nowMsProvider()))
        persistAndSyncLibrary()
    }

    fun toggleSubscribe(creatorId: String) {
        if (creatorId.isBlank()) return
        _uiState.update { s -> s.copy(subscribedCreators = if (creatorId in s.subscribedCreators) s.subscribedCreators - creatorId else s.subscribedCreators + creatorId) }
        persistAndSyncLibrary()
    }

    fun markLessLikeThis(item: ShortItem) {
        recordSignal(ShortEngagementEvent(item = item, lessLikeThis = true, timestampMs = nowMsProvider()))
        _uiState.update { s -> s.copy(feed = s.feed.filterNot { it.itemKey == item.itemKey }, statusBanner = "Showing less like this") }
    }

    fun blockTopic(item: ShortItem, topic: String) {
        recordSignal(ShortEngagementEvent(item = item, blockedTopic = topic, timestampMs = nowMsProvider()))
        rerankFeed()
    }

    fun blockCreator(item: ShortItem) {
        recordSignal(ShortEngagementEvent(item = item, blockedCreator = true, timestampMs = nowMsProvider()))
        updateFeedConfig { it.copy(blockedCreators = it.blockedCreators + item.creatorId.trim().lowercase()) }
    }

    fun boostTopic(topic: String) { vectorEngine.boostTopic(topic); refreshInspection(); coordinator.persistVector() }
    fun muteTopic(topic: String, block: Boolean = false) { vectorEngine.muteTopic(topic, block); refreshInspection(); coordinator.persistVector(); rerankFeed() }
    fun unblockTopic(topic: String) { vectorEngine.unblockTopic(topic); refreshInspection(); coordinator.persistVector() }
    fun resetVectorProfile() {
        vectorEngine.resetProfile()
        refreshInspection()
        coordinator.persistVector()
        updateFeedConfig { it.copy(resetEpochMs = nowMsProvider()) }
    }
    fun clearHistory() { _uiState.update { it.copy(historyItems = emptyList()) }; persistAndSyncLibrary() }
    fun saveProviderCookies(provider: ShortProvider, cookieHeader: String) { sessionVault.saveCookies(provider, cookieHeader); _uiState.update { it.copy(providerStatuses = buildStatuses(it.settings)) } }
    fun logoutProvider(provider: ShortProvider) { sessionVault.clearProvider(provider); _uiState.update { it.copy(providerStatuses = buildStatuses(it.settings)) } }

    fun loadComments(item: ShortItem) {
        if (item.provider != ShortProvider.YOUTUBE || item.commentsContinuation.isBlank()) {
            _uiState.update { it.copy(commentsOpenForItemKey = item.itemKey, comments = emptyList(), isLoadingComments = false) }
            return
        }
        _uiState.update { it.copy(commentsOpenForItemKey = item.itemKey, isLoadingComments = true) }
        scope.launch {
            val (list, _) = runCatchingNonCancel { innerTube.fetchComments(item.commentsContinuation) }.getOrDefault(emptyList<VideoComment>() to "")
            _uiState.update { it.copy(comments = list, isLoadingComments = false) }
        }
    }

    private suspend inline fun <T> runCatchingNonCancel(block: () -> T): Result<T> = try { Result.success(block()) } catch (ce: kotlinx.coroutines.CancellationException) { throw ce } catch (t: Throwable) { Result.failure(t) }

    fun closeComments() { _uiState.update { it.copy(commentsOpenForItemKey = null) } }
    fun clearBanner() { _uiState.update { it.copy(statusBanner = "") } }

    fun recordSignal(event: ShortEngagementEvent) {
        vectorEngine.recordEngagement(event)
        refreshInspection()
        coordinator.persistVector()
        val delta = if (event.lessLikeThis) -1.4f else if (event.liked || event.saved) 1.0f else if (event.watchDurationMs < 2000L) -0.65f else 0.4f
        coordinator.sendEngagementSignalAsync(_uiState.value.settings.pgVectorSyncEnabled, event, delta)
    }

    internal fun rerankFeed() {
        val ranked = ranker.rank(rawPool.values.toList(), filter = _uiState.value.filter, seenItemKeys = seenKeys, limit = 60)
        val mixed = coordinator.applyMix(ranked, _uiState.value.feedConfig, _uiState.value.filter, limit = 40)
        val pinnedKey = pinnedDeepLinkKey
        val pinnedItem = if (pinnedKey != null && _uiState.value.activeIndex == 0) rawPool[pinnedKey] else null
        val finalFeed = if (pinnedItem != null) listOf(pinnedItem) + mixed.filterNot { it.itemKey == pinnedItem.itemKey } else mixed
        _uiState.update { it.copy(feed = finalFeed) }
    }

    private fun refreshInspection() { _uiState.update { it.copy(inspection = vectorEngine.inspectProfile()) } }

    private fun buildStatuses(settings: ShortsSettings) = mapOf(
        ShortProvider.YOUTUBE to youtubeAdapter.status(settings.anonymousYouTubeMode),
        ShortProvider.INSTAGRAM to instagramAdapter.status(settings.anonymousYouTubeMode),
        ShortProvider.TIKTOK to tiktokAdapter.status(settings.anonymousYouTubeMode),
    )

    private fun persistAndSyncWellbeing() {
        val s = _uiState.value
        coordinator.persistWellbeing(s.policy, s.usage)
        coordinator.syncWellbeingAsync(s.settings.pgVectorSyncEnabled, s.policy, s.usage)
    }

    private fun persistAndSyncLibrary() {
        val s = _uiState.value
        coordinator.persistLibrary(s.likedIds, s.savedIds, s.subscribedCreators)
        coordinator.syncLibraryAsync(s.settings.pgVectorSyncEnabled, s.likedIds, s.savedIds, s.subscribedCreators, s.feedConfig)
    }

    private fun loadPersistedState() {
        val snap = coordinator.loadAll()
        _uiState.update {
            it.copy(
                policy = snap.policy, usage = wellbeingEngine.rolloverDayIfNeeded(snap.usage, nowMsProvider()),
                settings = snap.settings, feedConfig = snap.feedConfig,
                likedIds = snap.likedIds, savedIds = snap.savedIds, subscribedCreators = snap.subscribedCreators,
                inspection = vectorEngine.inspectProfile(),
            )
        }
        _uiState.update { it.copy(providerStatuses = buildStatuses(it.settings)) }
        evaluateEntryGate()
    }

    companion object { private const val TAG = "ShortsHubController" }
}
