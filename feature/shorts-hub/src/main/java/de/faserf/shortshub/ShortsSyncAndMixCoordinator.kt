// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub

import de.faserf.pwaengine.NativeFailureTracker
import de.faserf.shorts.CrossPlatformTasteSignal
import de.faserf.shorts.OnDeviceShortVectorEngine
import de.faserf.shorts.ShortEngagementEvent
import de.faserf.shorts.ShortFeedFilter
import de.faserf.shorts.ShortItem
import de.faserf.shorts.ShortsFeedConfig
import de.faserf.shorts.ShortsLibrarySyncPayload
import de.faserf.shorts.ShortsMixPlanner
import de.faserf.shorts.ShortsRemoteVectorClient
import de.faserf.wellbeing.WellbeingJsonCodec
import de.faserf.wellbeing.WellbeingPolicy
import de.faserf.wellbeing.WellbeingUsageSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Snapshot loaded from local Shorts persistence files at startup. */
internal data class PersistedShortsSnapshot(
    val policy: WellbeingPolicy,
    val usage: WellbeingUsageSnapshot,
    val settings: ShortsSettings,
    val feedConfig: ShortsFeedConfig,
    val likedIds: Set<String>,
    val savedIds: Set<String>,
    val subscribedCreators: Set<String>,
)

/**
 * Coordinates atomic UTF-8 persistence, [ShortsMixPlanner] weighting, [NativeFailureTracker]
 * hybrid PWA fallback suggestions, and optional cross-platform `pgvector` hub synchronization.
 */
internal class ShortsSyncAndMixCoordinator(
    storageDir: File,
    private val scope: CoroutineScope,
    private val vectorEngine: OnDeviceShortVectorEngine,
    private val remoteClient: ShortsRemoteVectorClient,
    private val hermesUrlProvider: () -> String,
    private val hermesTokenProvider: () -> String,
    private val nowMsProvider: () -> Long,
) {
    private val vectorFile = File(storageDir, "shorts_vector_profile_v1.json")
    private val wellbeingFile = File(storageDir, "shorts_wellbeing_v1.json")
    private val libraryFile = File(storageDir, "shorts_library_v1.json")
    private val settingsFile = File(storageDir, "shorts_settings_v1.json")
    private val feedConfigFile = File(storageDir, "shorts_feed_config_v1.json")

    private val failureTracker = NativeFailureTracker(suggestThreshold = 2)

    fun recordNativeFailure(): Boolean {
        failureTracker.recordFailure()
        return failureTracker.shouldSuggestEmergencyPwa()
    }

    fun recordNativeSuccess(): Boolean {
        failureTracker.recordSuccess()
        return failureTracker.shouldSuggestEmergencyPwa()
    }

    fun shouldSuggestEmergencyPwa(): Boolean = failureTracker.shouldSuggestEmergencyPwa()

    fun applyMix(
        ranked: List<ShortItem>,
        feedConfig: ShortsFeedConfig,
        filter: ShortFeedFilter,
        limit: Int = 40,
    ): List<ShortItem> = ShortsMixPlanner.filterAndInterleave(
        items = ranked,
        config = feedConfig,
        filter = filter,
        limit = limit,
    )

    fun loadAll(): PersistedShortsSnapshot {
        runCatching {
            if (vectorFile.exists()) vectorEngine.loadFromJson(vectorFile.readText(Charsets.UTF_8))
        }
        val wbObj = readJson(wellbeingFile)
        val policy = wbObj?.optString("policy")?.takeIf { it.isNotBlank() }?.let(WellbeingJsonCodec::decodePolicy) ?: WellbeingPolicy()
        val usage = wbObj?.optString("usage")?.takeIf { it.isNotBlank() }?.let(WellbeingJsonCodec::decodeUsage) ?: WellbeingUsageSnapshot()
        val stObj = readJson(settingsFile)
        val settings = if (stObj != null) {
            ShortsSettings(
                anonymousYouTubeMode = stObj.optBoolean("anonymousYouTubeMode", false),
                semanticEmbeddingsEnabled = stObj.optBoolean("semanticEmbeddingsEnabled", false),
                pgVectorSyncEnabled = stObj.optBoolean("pgVectorSyncEnabled", false),
                localVideoSeedEnabled = stObj.optBoolean("localVideoSeedEnabled", true),
                sponsorBlockEnabled = stObj.optBoolean("sponsorBlockEnabled", true),
                onboardingCompleted = stObj.optBoolean("onboardingCompleted", false),
                mutedByDefault = stObj.optBoolean("mutedByDefault", false),
            )
        } else {
            ShortsSettings()
        }
        val feedConfig = runCatching {
            if (feedConfigFile.exists()) ShortsFeedConfig.fromJson(feedConfigFile.readText(Charsets.UTF_8)) else ShortsFeedConfig()
        }.getOrDefault(ShortsFeedConfig())
        val libObj = readJson(libraryFile)
        return PersistedShortsSnapshot(
            policy = policy,
            usage = usage,
            settings = settings,
            feedConfig = feedConfig,
            likedIds = libObj?.optJSONArray("liked").toStringSet(),
            savedIds = libObj?.optJSONArray("saved").toStringSet(),
            subscribedCreators = libObj?.optJSONArray("subs").toStringSet(),
        )
    }

    fun persistVector() {
        writeTextAtomic(vectorFile, vectorEngine.toJson())
    }

    fun persistWellbeing(policy: WellbeingPolicy, usage: WellbeingUsageSnapshot) {
        val body = JSONObject()
            .put("policy", WellbeingJsonCodec.encodePolicy(policy))
            .put("usage", WellbeingJsonCodec.encodeUsage(usage))
            .toString()
        writeTextAtomic(wellbeingFile, body)
    }

    fun persistSettings(st: ShortsSettings) {
        val body = JSONObject()
            .put("anonymousYouTubeMode", st.anonymousYouTubeMode)
            .put("semanticEmbeddingsEnabled", st.semanticEmbeddingsEnabled)
            .put("pgVectorSyncEnabled", st.pgVectorSyncEnabled)
            .put("localVideoSeedEnabled", st.localVideoSeedEnabled)
            .put("sponsorBlockEnabled", st.sponsorBlockEnabled)
            .put("onboardingCompleted", st.onboardingCompleted)
            .put("mutedByDefault", st.mutedByDefault)
            .toString()
        writeTextAtomic(settingsFile, body)
    }

    fun persistFeedConfig(config: ShortsFeedConfig) {
        writeTextAtomic(feedConfigFile, config.toJson())
    }

    fun persistLibrary(likedIds: Set<String>, savedIds: Set<String>, subscribedCreators: Set<String>) {
        val body = JSONObject()
            .put("liked", JSONArray(likedIds.toList()))
            .put("saved", JSONArray(savedIds.toList()))
            .put("subs", JSONArray(subscribedCreators.toList()))
            .toString()
        writeTextAtomic(libraryFile, body)
    }

    fun syncWellbeingAsync(enabled: Boolean, policy: WellbeingPolicy, usage: WellbeingUsageSnapshot) {
        val base = hermesUrlProvider().trim()
        if (!enabled || base.isEmpty()) return
        scope.launch {
            remoteClient.syncWellbeingState(
                hubBaseUrl = base,
                token = hermesTokenProvider(),
                profileId = "default",
                policyJson = WellbeingJsonCodec.encodePolicy(policy),
                usageJson = WellbeingJsonCodec.encodeUsage(usage),
            )
        }
    }

    fun syncLibraryAsync(
        enabled: Boolean,
        likedIds: Set<String>,
        savedIds: Set<String>,
        subscribedCreators: Set<String>,
        feedConfig: ShortsFeedConfig,
    ) {
        val base = hermesUrlProvider().trim()
        if (!enabled || base.isEmpty()) return
        scope.launch {
            remoteClient.syncLibraryAndClocks(
                hubBaseUrl = base,
                token = hermesTokenProvider(),
                profileId = "default",
                payload = ShortsLibrarySyncPayload(
                    likedIds = likedIds,
                    savedIds = savedIds,
                    subscribedCreators = subscribedCreators,
                    feedConfigJson = feedConfig.toJson(),
                    updatedAtMs = nowMsProvider(),
                ),
            )
        }
    }

    fun sendEngagementSignalAsync(enabled: Boolean, event: ShortEngagementEvent, delta: Float) {
        val base = hermesUrlProvider().trim()
        if (!enabled || base.isEmpty()) return
        val token = hermesTokenProvider()
        scope.launch {
            remoteClient.sendSignal(base, token, "default", event, delta)
            remoteClient.sendCrossPlatformTasteSignal(
                hubBaseUrl = base,
                token = token,
                profileId = "default",
                signal = CrossPlatformTasteSignal(
                    domain = "shorts",
                    itemKey = event.item.itemKey,
                    title = event.item.title,
                    tags = event.item.hashtags,
                    weight = delta,
                    creatorId = event.item.creatorId,
                ),
            )
        }
    }

    private fun readJson(file: File): JSONObject? =
        runCatching { if (file.exists()) JSONObject(file.readText(Charsets.UTF_8)) else null }.getOrNull()

    private fun writeTextAtomic(file: File, text: String) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private fun JSONArray?.toStringSet(): Set<String> =
        if (this == null) emptySet() else (0 until length()).mapNotNull { optString(it).takeIf(String::isNotBlank) }.toSet()
}
