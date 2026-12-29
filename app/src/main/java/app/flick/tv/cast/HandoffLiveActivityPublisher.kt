// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.designsystem.media.MediaControlKind
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.NowPlayingSource
import de.faserf.hamqtt.CrossDeviceSynergyBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Publishes throttled local playback live activities (Cinema, Music, Video, and 3rd-party
 * Android `MediaSession` apps like Jellyfin, SmartTube, Netflix, Spotify) to:
 * 1. `CrossDeviceSynergyBus` (direct LAN MQTT — works even without `cevlon-hub` redeploy)
 * 2. `ServerHandoffClient.postLiveActivity` (`POST /api/v1/handoff/live-activities` + WS)
 */
class HandoffLiveActivityPublisher(
    private val configStore: EcosystemConfigStore,
    private val serverClient: ServerHandoffClient,
    private val isTvDevice: Boolean,
    private val localEnvelopeFlow: Flow<NowPlayingEnvelope>,
    private val synergyBusProvider: () -> CrossDeviceSynergyBus? = { null },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var lastSignature: String = ""
    private var lastPostMs: Long = 0L

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            localEnvelopeFlow.collectLatest { env ->
                publishEnvelope(env)
                while (env.isActive && env.isPlaying) {
                    delay(HEARTBEAT_INTERVAL_MS)
                    publishEnvelope(env, forceHeartbeat = true)
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun publishEnvelope(env: NowPlayingEnvelope, forceHeartbeat: Boolean = false) {
        val now = System.currentTimeMillis()
        val localOnly = env.source != NowPlayingSource.REMOTE_DEVICE
        if (!localOnly) return
        val sig = "${env.source}|${env.isActive}|${env.isPlaying}|${env.title}|${env.packageName}|${env.positionMs / 5000L}"
        if (!forceHeartbeat && sig == lastSignature && now - lastPostMs < MIN_UPDATE_GAP_MS) return
        lastSignature = sig
        lastPostMs = now

        runCatching { synergyBusProvider()?.publishLocalPeerState() }

        val cfg = configStore.current
        if (cfg.deviceId.isBlank() || cfg.mediaHubUrl.isBlank() || cfg.mediaHubToken.isBlank()) return
        val kindStr = when (env.controlKind) {
            MediaControlKind.MUSIC -> "music_audio"
            MediaControlKind.VIDEO_YT -> "video_youtube"
            MediaControlKind.MOVIE_SERIES -> "video_cinema"
            MediaControlKind.PODCAST -> "music_audio"
            MediaControlKind.LIVE_TV -> "live_tv"
            MediaControlKind.TV_REMOTE_GENERIC -> "virtual_app"
        }
        val fallbackModel = android.os.Build.MODEL.orEmpty().trim()
            .takeIf { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
        val resolvedName = cfg.deviceName.trim()
            .takeIf { it.isNotBlank() && !it.equals("Device", ignoreCase = true) }
            ?: fallbackModel
            ?: if (isTvDevice) "Android TV" else "Phone"
        val payload = JSONObject()
            .put("activity_id", "media:${cfg.deviceId}")
            .put("source_device_id", cfg.deviceId)
            .put("device_id", cfg.deviceId)
            .put("device_name", resolvedName)
            .put("device_type", if (isTvDevice) "tv" else "phone")
            .put("kind", kindStr)
            .put("app_id", env.packageName.ifBlank { "de.fabiseitz.launcher" })
            .put("app_label", env.appLabel)
            .put("title", env.title)
            .put("subtitle", env.subtitle)
            .put("item_id", env.mediaId)
            .put("stream_url", env.streamUrl)
            .put("artwork_url", env.artworkUrl)
            .put("position_ms", env.positionMs.coerceAtLeast(0L))
            .put("duration_ms", env.durationMs.coerceAtLeast(0L))
            .put("is_playing", env.isActive && env.isPlaying)
            .put("active", env.isActive)
            .put("state", if (!env.isActive) "idle" else if (env.isPlaying) "playing" else "paused")
            .put("updated_ts_ms", now)
        runCatching { serverClient.postLiveActivity(payload) }
            .onFailure { FaserfLogger.d(TAG, "postLiveActivity skipped: ${it.message}") }
    }

    companion object {
        private const val TAG = "LiveActivityPub"
        private const val MIN_UPDATE_GAP_MS = 1_500L
        private const val HEARTBEAT_INTERVAL_MS = 5_000L
    }
}
