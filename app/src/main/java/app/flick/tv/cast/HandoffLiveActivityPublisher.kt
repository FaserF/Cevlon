// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.content.Context
import app.flick.tv.BuildConfig
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.media.CinemaPlaybackBroadcastReceiver
import app.flick.tv.media.buildUnifiedNowPlayingEnvelope
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.designsystem.media.MediaControlKind
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.NowPlayingSource
import de.faserf.hamqtt.CrossDeviceSynergyBus
import de.faserf.hamqtt.LauncherNotificationListenerService
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Publishes throttled local playback live activities (Cinema, Music, Video, and 3rd-party
 * Android `MediaSession` apps like Jellyfin, SmartTube, Netflix, Spotify) to:
 * 1. `CrossDeviceSynergyBus` (direct LAN MQTT — works even without `cevlon-hub` redeploy)
 * 2. `ServerHandoffClient.postLiveActivity` (`POST /api/v1/handoff/live-activities` + WS)
 */
class HandoffLiveActivityPublisher(
    private val configProvider: () -> FaserfRuntimeConfig,
    private val isTvDevice: Boolean,
    private val localEnvelopeFlow: Flow<NowPlayingEnvelope>,
    private val synergyBusProvider: () -> CrossDeviceSynergyBus? = { null },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val postLiveActivityFn: suspend (JSONObject) -> Boolean = { false },
    private val mqttOverridePublisher: (
        deviceId: String,
        deviceName: String,
        isTv: Boolean,
        mediaState: String,
        mediaTitle: String,
        mediaArtist: String,
        mediaPackage: String,
        mediaArtworkUrl: String,
        isMusic: Boolean,
    ) -> Boolean = CrossDeviceSynergyBus::publishLocalPeerStateOverride,
) {
    constructor(
        configStore: EcosystemConfigStore,
        serverClient: ServerHandoffClient,
        isTvDevice: Boolean,
        localEnvelopeFlow: Flow<NowPlayingEnvelope>,
        synergyBusProvider: () -> CrossDeviceSynergyBus? = { null },
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    ) : this(
        configProvider = { configStore.current },
        isTvDevice = isTvDevice,
        localEnvelopeFlow = localEnvelopeFlow,
        synergyBusProvider = synergyBusProvider,
        scope = scope,
        postLiveActivityFn = serverClient::postLiveActivity,
    )
    private var job: Job? = null
    private var lastSignature: String = ""
    private var lastPostMs: Long = 0L

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            localEnvelopeFlow.collectLatest { env ->
                val emittedAtMs = System.currentTimeMillis()
                publishEnvelope(env)
                while (env.isActive && env.isPlaying) {
                    delay(HEARTBEAT_INTERVAL_MS)
                    val elapsed = (System.currentTimeMillis() - emittedAtMs).coerceAtLeast(0L)
                    val projected = if (env.durationMs > 0L) (env.positionMs + elapsed).coerceAtMost(env.durationMs) else env.positionMs + elapsed
                    publishEnvelope(env.copy(positionMs = projected), forceHeartbeat = true)
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    internal suspend fun publishEnvelope(env: NowPlayingEnvelope, forceHeartbeat: Boolean = false) {
        val now = System.currentTimeMillis()
        val localOnly = env.source != NowPlayingSource.REMOTE_DEVICE
        if (!localOnly) return
        val sig = "${env.source}|${env.isActive}|${env.isPlaying}|${env.title}|${env.packageName}|${env.positionMs / 5000L}"
        if (!forceHeartbeat && sig == lastSignature && now - lastPostMs < MIN_UPDATE_GAP_MS) return
        lastSignature = sig
        lastPostMs = now

        val cfg = configProvider()
        val mediaState = if (!env.isActive) "idle" else if (env.isPlaying) "playing" else "paused"
        val isMusic = env.controlKind == MediaControlKind.MUSIC || env.controlKind == MediaControlKind.PODCAST
        val fallbackModel = runCatching { android.os.Build.MODEL.orEmpty().trim() }.getOrDefault("")
            .takeIf { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
        val resolvedName = cfg.deviceName.trim()
            .takeIf { it.isNotBlank() && !it.equals("Device", ignoreCase = true) }
            ?: fallbackModel
            ?: if (isTvDevice) "Android TV" else "Phone"

        val resolvedDeviceId = cfg.deviceId.trim().ifBlank { if (isTvDevice) "android_tv" else "android_phone" }
        runCatching {
            mqttOverridePublisher(
                resolvedDeviceId,
                resolvedName,
                isTvDevice,
                mediaState,
                if (env.isActive) env.title else "",
                if (env.isActive) env.subtitle else "",
                if (env.isActive) env.packageName else "",
                if (env.isActive) env.artworkUrl else "",
                isMusic,
            )
        }
        runCatching { synergyBusProvider()?.publishLocalPeerState() }

        val hubUrl = cfg.mediaHubUrl.ifBlank { cfg.hermesHubUrl }.trim()
        val hubToken = cfg.mediaHubToken.ifBlank { cfg.hermesToken }.trim()
        if (hubUrl.isBlank() || hubToken.isBlank()) return
        val kindStr = when (env.controlKind) {
            MediaControlKind.MUSIC -> "music_audio"
            MediaControlKind.VIDEO_YT -> "video_youtube"
            MediaControlKind.MOVIE_SERIES -> "video_cinema"
            MediaControlKind.PODCAST -> "music_audio"
            MediaControlKind.LIVE_TV -> "live_tv"
            MediaControlKind.TV_REMOTE_GENERIC -> "virtual_app"
        }
        val payload = JSONObject()
            .put("activity_id", "media:$resolvedDeviceId")
            .put("source_device_id", resolvedDeviceId)
            .put("device_id", resolvedDeviceId)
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
            .put("state", mediaState)
            .put("updated_ts_ms", now)
        runCatching { postLiveActivityFn(payload) }
            .onFailure { FaserfLogger.d(TAG, "postLiveActivity skipped: ${it.message}") }
    }

    companion object {
        private const val TAG = "LiveActivityPub"
        private const val MIN_UPDATE_GAP_MS = 1_500L
        private const val HEARTBEAT_INTERVAL_MS = 5_000L
        private val cinemaReceiverRegistered = AtomicBoolean(false)
        private val startedPublishers = WeakHashMap<FaserfEcosystemHost, HandoffLiveActivityPublisher>()

        @OptIn(ExperimentalCoroutinesApi::class)
        fun ensureStarted(
            context: Context,
            ecosystem: FaserfEcosystemHost,
            scope: CoroutineScope,
        ): HandoffLiveActivityPublisher = synchronized(startedPublishers) {
            startedPublishers[ecosystem]?.let { return it }
            val appCtx = context.applicationContext
            if (cinemaReceiverRegistered.compareAndSet(false, true)) {
                runCatching { CinemaPlaybackBroadcastReceiver.register(appCtx) }
                    .onFailure {
                        cinemaReceiverRegistered.set(false)
                        FaserfLogger.d(TAG, "Cinema receiver register skipped: ${it.message}")
                    }
            }
            val isTv = BuildConfig.TV_ONLY || DeviceModeHelper.isTvHardware(appCtx)
            val musicFlow = ecosystem.isPlaybackInitialized.flatMapLatest { init ->
                if (init) ecosystem.playbackController.uiState else flowOf(null)
            }
            val videoFlow = ecosystem.isVideoHubInitialized.flatMapLatest { init ->
                if (init) ecosystem.videoHubController.uiState else flowOf(null)
            }
            val localEnvelopeFlow = combine(
                musicFlow,
                videoFlow,
                CinemaPlaybackBroadcastReceiver.state,
                LauncherNotificationListenerService.media,
            ) { musicUi, videoUi, cinema, systemMedia ->
                buildUnifiedNowPlayingEnvelope(musicUi, videoUi, cinema, systemMedia)
            }
            scope.launch(Dispatchers.IO) {
                runCatching { LauncherNotificationListenerService.refreshMediaSession(appCtx) }
            }
            HandoffLiveActivityPublisher(
                configStore = ecosystem.configStore,
                serverClient = ecosystem.universalHandoff.serverClient,
                isTvDevice = isTv,
                localEnvelopeFlow = localEnvelopeFlow,
                scope = scope,
            ).also { pub ->
                startedPublishers[ecosystem] = pub
                pub.start()
            }
        }
    }
}
