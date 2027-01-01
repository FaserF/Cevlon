// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import de.faserf.common.FaserfLogger
import de.faserf.mediacore.engine.FaserfMediaSessionController
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground Media3 [MediaSessionService] keeping video audio alive in background playback,
 * exposing system media notification & lock-screen controls, and supporting Auto-PiP handoff.
 */
@OptIn(UnstableApi::class)
class VideoPlaybackService : MediaSessionService() {

    private var ownedPlayer: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var standbyController: FaserfMediaSessionController? = null
    private var standbyListenerPlayer: Player? = null
    private val standbyPlayerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            standbyController?.notifyPlaybackState(isPlaying)
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureFallbackNotificationChannel()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelId(FALLBACK_CHANNEL_ID)
                .setNotificationId(FALLBACK_NOTIFICATION_ID)
                .build(),
        )
        if (pendingForegroundStart.compareAndSet(true, false)) {
            // Satisfy Android O+ startForegroundService() contract immediately even if
            // stopService() races before onStartCommand() or player setup is slow.
            promoteToForegroundSafely()
        }
        val player = externalPlayerRef?.get() ?: buildDefaultPlayer().also { ownedPlayer = it }
        val session = MediaSession.Builder(this, player)
            .setId(SESSION_ID)
            .build()
        mediaSession = session
        addSession(session)
        activeSessionRef = WeakReference(session)
        standbyController = FaserfMediaSessionController(
            context = this,
            onPausePlayback = {
                mediaSession?.player?.pause()
                FaserfLogger.i(TAG, "Paused VideoPlaybackService on TV standby/HDMI disconnect")
            },
            onSuspendPolling = {},
        ).also { it.start() }
        attachStandbyListener(player)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val startedForeground = intent?.getBooleanExtra(EXTRA_STARTED_FOREGROUND, false) == true
        val consumedPendingForeground = pendingForegroundStart.getAndSet(false)
        if (shouldPromoteInOnStartCommand(startedForeground || consumedPendingForeground, Build.VERSION.SDK_INT)) {
            // Android requires startForeground() promptly after startForegroundService(),
            // even before Media3 posts its asynchronous MediaNotification or when stopping immediately.
            promoteToForegroundSafely()
        }
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            null -> {
                val currentPlayer = mediaSession?.player
                val hasActiveMedia = externalPlayerRef?.get() != null ||
                    (currentPlayer != null && runCatching { currentPlayer.mediaItemCount > 0 }.getOrDefault(false))
                if (!hasActiveMedia) {
                    stopForegroundAndSelf()
                    return START_NOT_STICKY
                }
            }
            ACTION_STOP -> {
                mediaSession?.player?.pause()
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
            ACTION_SYNC_PLAYER -> {
                val external = externalPlayerRef?.get()
                if (external != null && mediaSession?.player !== external) {
                    rebindSessionPlayer(external)
                } else if (external == null && !backgroundAudioEnabled) {
                    stopForegroundAndSelf()
                    return START_NOT_STICKY
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        val keepAlive = player != null && shouldKeepAliveOnTaskRemoved(
            backgroundAudioEnabled = backgroundAudioEnabled,
            playWhenReady = player.playWhenReady,
            mediaItemCount = player.mediaItemCount,
            playbackState = player.playbackState,
        )
        if (!keepAlive) {
            player?.pause()
            stopForegroundAndSelf()
        }
    }

    override fun onDestroy() {
        pendingForegroundStart.set(false)
        standbyListenerPlayer?.removeListener(standbyPlayerListener)
        standbyListenerPlayer = null
        standbyController?.stop()
        standbyController = null
        activeSessionRef = null
        mediaSession?.let { session ->
            runCatching { removeSession(session) }
            session.release()
        }
        mediaSession = null
        ownedPlayer?.release()
        ownedPlayer = null
        super.onDestroy()
    }

    private fun attachStandbyListener(player: Player) {
        standbyListenerPlayer?.removeListener(standbyPlayerListener)
        standbyListenerPlayer = player
        player.addListener(standbyPlayerListener)
        standbyController?.notifyPlaybackState(player.isPlaying)
    }

    private fun rebindSessionPlayer(player: Player) {
        runCatching {
            mediaSession?.let { old ->
                runCatching { removeSession(old) }
                old.release()
            }
            if (ownedPlayer != null && ownedPlayer !== player) {
                runCatching { ownedPlayer?.release() }
                ownedPlayer = null
            }
            val session = MediaSession.Builder(this, player)
                .setId(SESSION_ID)
                .build()
            mediaSession = session
            addSession(session)
            activeSessionRef = WeakReference(session)
            attachStandbyListener(player)
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed rebinding MediaSession player: ${err.message}", err)
        }
    }

    private fun ensureFallbackNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(FALLBACK_CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            FALLBACK_CHANNEL_ID,
            "Video Playback",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildFallbackNotification(): Notification {
        ensureFallbackNotificationChannel()
        val activePlayer = mediaSession?.player ?: externalPlayerRef?.get()
        val title = runCatching { activePlayer?.mediaMetadata?.title?.toString() }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: "Video Playback"
        val artist = runCatching { activePlayer?.mediaMetadata?.artist?.toString() }
            .getOrNull()
            .orEmpty()
        return NotificationCompat.Builder(this, FALLBACK_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .apply { if (artist.isNotBlank()) setContentText(artist) }
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .build()
    }

    private fun promoteToForegroundSafely(): Boolean =
        runCatching {
            val notification = buildFallbackNotification()
            val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            }
            ServiceCompat.startForeground(
                this,
                FALLBACK_NOTIFICATION_ID,
                notification,
                serviceType,
            )
            true
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Unable to promote VideoPlaybackService to foreground: ${err.message}", err)
        }.getOrDefault(false)

    private fun stopForegroundAndSelf() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun buildDefaultPlayer(): ExoPlayer {
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        return ExoPlayer.Builder(this)
            .setAudioAttributes(attrs, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    internal enum class ServiceStartMode {
        NONE,
        NORMAL,
        FOREGROUND_FALLBACK,
    }

    companion object {
        private const val TAG = "VideoPlaybackService"
        private const val SESSION_ID = "faserf_video_hub_session"
        private const val FALLBACK_CHANNEL_ID = "faserf_video_playback"
        // Matches Media3 DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID so its
        // full media controls notification atomically replaces this placeholder in place.
        private const val FALLBACK_NOTIFICATION_ID = DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID
        const val ACTION_SYNC_PLAYER = "de.faserf.videohub.action.SYNC_PLAYER"
        const val ACTION_STOP = "de.faserf.videohub.action.STOP_PLAYBACK"
        const val EXTRA_STARTED_FOREGROUND = "de.faserf.videohub.extra.STARTED_FOREGROUND"

        private val pendingForegroundStart = AtomicBoolean(false)

        @Volatile
        var backgroundAudioEnabled: Boolean = true

        @Volatile
        private var externalPlayerRef: WeakReference<Player>? = null

        @Volatile
        private var activeSessionRef: WeakReference<MediaSession>? = null

        internal fun isPlaybackStateActive(playWhenReady: Boolean, playbackState: Int): Boolean =
            playWhenReady && playbackState != Player.STATE_IDLE && playbackState != Player.STATE_ENDED

        internal fun shouldStartAsForeground(
            hasMedia: Boolean,
            isPlaying: Boolean,
            playWhenReady: Boolean,
            allowBackgroundAudio: Boolean,
        ): Boolean = allowBackgroundAudio && (hasMedia || isPlaying || playWhenReady)

        internal fun resolveStartMode(
            allowBackgroundAudio: Boolean,
            hasPlayer: Boolean,
            isActivelyPlaying: Boolean,
            normalStartRejectedByBackgroundRestriction: Boolean,
            sdkInt: Int,
        ): ServiceStartMode {
            if (!allowBackgroundAudio || !hasPlayer) return ServiceStartMode.NONE
            if (!normalStartRejectedByBackgroundRestriction) return ServiceStartMode.NORMAL
            return if (isActivelyPlaying && sdkInt >= Build.VERSION_CODES.O) {
                ServiceStartMode.FOREGROUND_FALLBACK
            } else {
                ServiceStartMode.NONE
            }
        }

        internal fun shouldPromoteInOnStartCommand(startedForeground: Boolean, sdkInt: Int): Boolean =
            startedForeground && sdkInt >= Build.VERSION_CODES.O

        internal fun shouldKeepAliveOnTaskRemoved(
            backgroundAudioEnabled: Boolean,
            playWhenReady: Boolean,
            mediaItemCount: Int,
            playbackState: Int,
        ): Boolean = backgroundAudioEnabled &&
            playWhenReady &&
            mediaItemCount > 0 &&
            playbackState != Player.STATE_ENDED

        fun attachPlayer(context: Context, player: Player?, allowBackgroundAudio: Boolean) {
            backgroundAudioEnabled = allowBackgroundAudio
            externalPlayerRef = player?.let(::WeakReference)
            if (player != null && allowBackgroundAudio) {
                val activePlayback = runCatching {
                    player.isPlaying || isPlaybackStateActive(player.playWhenReady, player.playbackState)
                }.getOrDefault(false)
                startServiceSafe(context, ACTION_SYNC_PLAYER, allowForegroundFallback = activePlayback)
            }
        }

        fun detachPlayer(context: Context, player: Player?, releasing: Boolean = false) {
            val current = externalPlayerRef?.get()
            val ownsPlayer = current === player
            if (ownsPlayer) {
                externalPlayerRef = null
            }
            if ((releasing && ownsPlayer) || (!backgroundAudioEnabled && (ownsPlayer || current == null))) {
                stopServiceSafe(context)
            }
        }

        fun updateMediaMetadata(player: Player?, title: String, channelName: String, artworkUri: String = "") {
            if (player == null || player.mediaItemCount == 0) return
            runCatching {
                val meta = MediaMetadata.Builder()
                    .setTitle(title.ifBlank { "Video" })
                    .setArtist(channelName)
                    .apply {
                        if (artworkUri.isNotBlank()) {
                            setArtworkUri(android.net.Uri.parse(artworkUri))
                        }
                    }
                    .build()
                val current = player.currentMediaItem ?: MediaItem.EMPTY
                player.replaceMediaItem(
                    player.currentMediaItemIndex,
                    current.buildUpon().setMediaMetadata(meta).build(),
                )
            }.onFailure { err ->
                FaserfLogger.d(TAG, "Metadata update skipped: ${err.message}")
            }
        }

        fun stopServiceSafe(context: Context) {
            runCatching {
                context.applicationContext.stopService(Intent(context.applicationContext, VideoPlaybackService::class.java))
            }.onFailure { err ->
                FaserfLogger.d(TAG, "Stop service skipped: ${err.message}")
            }
        }

        fun hasActivePlayer(): Boolean = (activeSessionRef?.get()?.player ?: externalPlayerRef?.get()) != null

        fun isActivelyPlaying(): Boolean {
            val p = activeSessionRef?.get()?.player ?: externalPlayerRef?.get() ?: return false
            return runCatching { p.isPlaying || isPlaybackStateActive(p.playWhenReady, p.playbackState) }.getOrDefault(false)
        }

        internal fun isRecognizedMediaCommand(action: String): Boolean = action.lowercase() in setOf(
            "play",
            "pause",
            "play_pause",
            "toggle",
            "toggle_play",
            "stop",
            "seek",
            "seek_delta",
            "playback_speed",
        )

        /** Dispatches a media transport command onto the active Video/Cinema player's application looper. */
        fun dispatchMediaCommand(
            action: String,
            positionMs: Long = 0L,
            deltaMs: Long = 0L,
            speed: Float = 1.0f,
        ): Boolean {
            val normalized = action.lowercase()
            if (!isRecognizedMediaCommand(normalized)) return false
            val player = activeSessionRef?.get()?.player ?: externalPlayerRef?.get() ?: return false
            val run = {
                runCatching {
                    when (normalized) {
                        "play" -> { player.playWhenReady = true; player.play() }
                        "pause" -> player.pause()
                        "play_pause", "toggle", "toggle_play" -> {
                            if (player.isPlaying || player.playWhenReady) player.pause() else player.play()
                        }
                        "stop" -> { player.pause(); player.stop() }
                        "seek" -> player.seekTo(positionMs.coerceAtLeast(0L))
                        "seek_delta" -> player.seekTo((player.currentPosition + deltaMs).coerceAtLeast(0L))
                        "playback_speed" -> player.setPlaybackSpeed(speed.coerceIn(0.25f, 3.0f))
                    }
                }.onFailure { err ->
                    FaserfLogger.w(TAG, "dispatchMediaCommand($normalized) failed: ${err.message}")
                }
            }
            val looper = player.applicationLooper
            if (Looper.myLooper() == looper) run() else Handler(looper).post { run() }
            return true
        }

        private fun startServiceSafe(
            context: Context,
            action: String,
            allowForegroundFallback: Boolean,
        ) {
            val appCtx = context.applicationContext
            val normalMode = resolveStartMode(
                allowBackgroundAudio = backgroundAudioEnabled,
                hasPlayer = externalPlayerRef?.get() != null,
                isActivelyPlaying = allowForegroundFallback,
                normalStartRejectedByBackgroundRestriction = false,
                sdkInt = Build.VERSION.SDK_INT,
            )
            if (normalMode == ServiceStartMode.NONE) return
            val normalIntent = Intent(appCtx, VideoPlaybackService::class.java)
                .setAction(action)
                .putExtra(EXTRA_STARTED_FOREGROUND, false)
            val normalError = runCatching {
                appCtx.startService(normalIntent)
            }.exceptionOrNull() ?: return
            if (normalError !is IllegalStateException) {
                FaserfLogger.w(TAG, "Unable to start VideoPlaybackService: ${normalError.message}", normalError)
                return
            }
            val fallbackMode = resolveStartMode(
                allowBackgroundAudio = backgroundAudioEnabled,
                hasPlayer = externalPlayerRef?.get() != null,
                isActivelyPlaying = allowForegroundFallback,
                normalStartRejectedByBackgroundRestriction = true,
                sdkInt = Build.VERSION.SDK_INT,
            )
            if (fallbackMode != ServiceStartMode.FOREGROUND_FALLBACK || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                FaserfLogger.d(
                    TAG,
                    "Skipped foreground fallback for idle VideoPlaybackService: ${normalError.message}",
                )
                return
            }
            val foregroundIntent = Intent(appCtx, VideoPlaybackService::class.java)
                .setAction(action)
                .putExtra(EXTRA_STARTED_FOREGROUND, true)
            pendingForegroundStart.set(true)
            runCatching {
                appCtx.startForegroundService(foregroundIntent)
            }.onFailure { err ->
                pendingForegroundStart.set(false)
                FaserfLogger.w(
                    TAG,
                    "Unable to start foreground VideoPlaybackService: ${err.message}",
                    err,
                )
            }
        }
    }
}
