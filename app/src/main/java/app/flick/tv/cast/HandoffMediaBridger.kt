// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.handoff.LiveActivityRecord
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.designsystem.media.MediaControlKind
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.NowPlayingSource
import de.faserf.designsystem.media.TargetDeviceKind
import java.net.URLEncoder

enum class HandoffDirection {
    PUSH,
    PULL,
}

data class ProactiveHandoffSuggestion(
    val id: String,
    val targetId: String,
    val targetName: String,
    val direction: HandoffDirection,
    val chipLabel: String,
    val payload: UniversalHandoffPayload,
    val sessionFingerprint: String,
)

/**
 * Pure helper mapping ANY local/remote [NowPlayingEnvelope] (including 3rd-party TV apps
 * like SmartTube, YouTube, Jellyfin, Netflix, Spotify) into a [UniversalHandoffPayload]
 * and computing proactive cross-device handoff suggestions.
 */
object HandoffMediaBridger {
    fun buildPayloadFromEnvelope(
        env: NowPlayingEnvelope,
        sourceDeviceId: String = "",
        sourceDeviceName: String = "",
    ): UniversalHandoffPayload {
        val pkg = env.packageName.lowercase()
        val kind = when {
            pkg.startsWith("org.smarttube") || pkg.startsWith("com.google.android.youtube") && !pkg.contains("music") ->
                HandoffContentKind.VIDEO_YOUTUBE
            pkg.startsWith("com.edde746.") ||
                isSceneReleaseFilename(env.title) ||
                pkg.startsWith("com.plexapp") ||
                pkg.startsWith("tv.emby") ||
                pkg.startsWith("org.xbmc.kodi") ||
                env.source == NowPlayingSource.CINEMA ||
                env.controlKind == MediaControlKind.MOVIE_SERIES ||
                pkg.startsWith("org.jellyfin") ->
                HandoffContentKind.CINEMA_VIDEO
            pkg.startsWith("com.spotify") || pkg.contains("youtube.music") || pkg.contains("tvmusic") ->
                HandoffContentKind.MUSIC_AUDIO
            env.source == NowPlayingSource.VIDEO || env.controlKind == MediaControlKind.VIDEO_YT ->
                HandoffContentKind.VIDEO_YOUTUBE
            else -> HandoffContentKind.MUSIC_AUDIO
        }
        val cleanSubtitle = env.subtitle
            .split(" · ")
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.equals(env.appLabel, ignoreCase = true) }
            .joinToString(" · ")
        val query = if (isSceneReleaseFilename(env.title) && cleanSubtitle.isNotBlank()) {
            cleanSubtitle
        } else {
            listOf(env.title, cleanSubtitle.substringBefore(" · "))
                .filter { it.isNotBlank() }
                .joinToString(" ")
                .trim()
        }
        val resolvedVideoId = env.mediaId.takeIf { kind == HandoffContentKind.VIDEO_YOUTUBE && it.isNotBlank() }
        val resolvedWebUrl = env.streamUrl.takeIf { it.startsWith("http") }
            ?: if (kind == HandoffContentKind.VIDEO_YOUTUBE && resolvedVideoId != null) {
                "https://www.youtube.com/watch?v=$resolvedVideoId"
            } else if (kind == HandoffContentKind.VIDEO_YOUTUBE && query.isNotBlank()) {
                val enc = runCatching { URLEncoder.encode(query, "UTF-8") }.getOrDefault(query)
                "https://www.youtube.com/results?search_query=$enc"
            } else {
                null
            }
        return UniversalHandoffPayload(
            kind = kind,
            title = env.title.ifBlank { env.appLabel.ifBlank { "Media" } },
            subtitle = env.subtitle,
            streamUrl = env.streamUrl,
            itemId = env.mediaId.ifBlank { null },
            videoId = resolvedVideoId,
            artworkUrl = env.artworkUrl,
            positionMs = env.positionMs.coerceAtLeast(0L),
            durationMs = env.durationMs.coerceAtLeast(0L),
            isPlaying = env.isPlaying,
            webUrl = resolvedWebUrl,
            pullFromDeviceId = sourceDeviceId.ifBlank { null },
            pauseSourceOnSuccess = true,
        )
    }

    private val SCENE_RELEASE_REGEX = Regex(
        pattern = """(?i)(\b(480p|720p|1080p|2160p|4k|bluray|bdrip|brrip|web-?dl|webrip|hdtv|x264|x265|hevc|av1|aac|opus|flac|dts|remux)\b)""",
    )

    internal fun isSceneReleaseFilename(raw: String): Boolean {
        val text = raw.trim()
        if (text.length < 16) return false
        val dotCount = text.count { it == '.' }
        return dotCount >= 3 && SCENE_RELEASE_REGEX.containsMatchIn(text)
    }

    /**
     * Resolves a human-readable bridge strategy when pulling a 3rd-party app session into Cevlon.
     */
    fun resolveThirdPartyBridgeQuery(payload: UniversalHandoffPayload): String {
        val cleanSubtitle = payload.subtitle
            .split(" · ")
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.equals("Jellyfin", ignoreCase = true) }
            .joinToString(" · ")
        if (isSceneReleaseFilename(payload.title) && cleanSubtitle.isNotBlank()) {
            return cleanSubtitle.substringBefore(" · ")
        }
        return listOf(payload.title, cleanSubtitle.substringBefore(" · "))
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .trim()
    }

    fun computeProactiveSuggestion(
        localEnv: NowPlayingEnvelope,
        remoteEnv: NowPlayingEnvelope?,
        targets: List<HandoffTarget>,
        liveActivities: List<LiveActivityRecord>,
        localDeviceId: String,
        localDeviceName: String,
        isTvLocal: Boolean,
        dismissedIds: Set<String>,
    ): ProactiveHandoffSuggestion? {
        if (!isTvLocal && localEnv.isActive && localEnv.isPlaying) {
            val tvTarget = targets.firstOrNull {
                it.id != localDeviceId && (it.category.name.contains("TV") || it.name.contains("TV", ignoreCase = true))
            }
            if (tvTarget != null) {
                val id = "push:${localEnv.sessionFingerprint}:${tvTarget.id}"
                if (id !in dismissedIds) {
                    val shortName = tvTarget.name.ifBlank { "TV" }.take(18)
                    return ProactiveHandoffSuggestion(
                        id = id,
                        targetId = tvTarget.id,
                        targetName = tvTarget.name,
                        direction = HandoffDirection.PUSH,
                        chipLabel = "→ $shortName",
                        payload = buildPayloadFromEnvelope(localEnv, localDeviceId, localDeviceName),
                        sessionFingerprint = localEnv.sessionFingerprint,
                    )
                }
            }
        }
        val activeRemote = remoteEnv?.takeIf { it.isActive && it.isPlaying && it.targetDeviceKind != TargetDeviceKind.LOCAL }
        if (activeRemote != null && !localEnv.isPlaying) {
            val id = "pull:${activeRemote.targetDeviceId}:${activeRemote.sessionFingerprint}"
            if (id !in dismissedIds) {
                val shortLocal = if (isTvLocal) "TV" else "hier"
                return ProactiveHandoffSuggestion(
                    id = id,
                    targetId = activeRemote.targetDeviceId,
                    targetName = activeRemote.targetDeviceName.ifBlank { "Remote" },
                    direction = HandoffDirection.PULL,
                    chipLabel = "Auf $shortLocal übernehmen",
                    payload = buildPayloadFromEnvelope(activeRemote, activeRemote.targetDeviceId, activeRemote.targetDeviceName),
                    sessionFingerprint = activeRemote.sessionFingerprint,
                )
            }
        }
        val otherLive = liveActivities.firstOrNull { it.deviceId != localDeviceId && it.title.isNotBlank() && it.isPlaying }
        if (otherLive != null && !localEnv.isPlaying) {
            val id = "pull:${otherLive.deviceId}:${otherLive.title}"
            if (id !in dismissedIds) {
                return ProactiveHandoffSuggestion(
                    id = id,
                    targetId = otherLive.deviceId,
                    targetName = otherLive.deviceName.ifBlank { otherLive.deviceId },
                    direction = HandoffDirection.PULL,
                    chipLabel = "Von ${otherLive.deviceName.take(12)} übernehmen",
                    payload = otherLive.payload ?: UniversalHandoffPayload(
                        kind = otherLive.kind,
                        title = otherLive.title,
                        subtitle = otherLive.subtitle,
                        artworkUrl = otherLive.artworkUrl.orEmpty(),
                        positionMs = otherLive.positionMs,
                        durationMs = otherLive.durationMs,
                        isPlaying = true,
                        pullFromDeviceId = otherLive.deviceId,
                        pauseSourceOnSuccess = true,
                    ),
                    sessionFingerprint = "${otherLive.deviceId}:${otherLive.title}",
                )
            }
        }
        return null
    }
}
