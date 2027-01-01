// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import de.faserf.common.FaserfLogger
import de.faserf.mediacore.engine.FaserfMediaSessionController
import java.lang.ref.WeakReference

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
        val player = externalPlayerRef?.get() ?: buildDefaultPlayer().also { ownedPlayer = it }
        mediaSession = MediaSession.Builder(this, player)
            .setId(SESSION_ID)
            .build()
        activeSessionRef = WeakReference(mediaSession)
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
        if (startedForeground) {
            // Android requires startForeground() promptly after startForegroundService(),
            // even before Media3 posts its asynchronous MediaNotification or when stopping immediately.
            promoteToForegroundSafely()
        }
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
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
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        val keepAlive = backgroundAudioEnabled &&
            player != null &&
            player.playWhenReady &&
            player.mediaItemCount > 0 &&
            player.playbackState != Player.STATE_ENDED
        if (!keepAlive) {
            player?.pause()
            stopSelf()
        }
    }

    override fun onDestroy() {
        standbyListenerPlayer?.removeListener(standbyPlayerListener)
        standbyListenerPlayer = null
        standbyController?.stop()
        standbyController = null
        activeSessionRef = null
        mediaSession?.run {
            release()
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
            mediaSession?.release()
            mediaSession = MediaSession.Builder(this, player)
                .setId(SESSION_ID)
                .build()
            activeSessionRef = WeakReference(mediaSession)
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
        val title = runCatching { mediaSession?.player?.mediaMetadata?.title?.toString() }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: "Video Playback"
        val artist = runCatching { mediaSession?.player?.mediaMetadata?.artist?.toString() }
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    FALLBACK_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(FALLBACK_NOTIFICATION_ID, notification)
            }
            true
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Unable to promote VideoPlaybackService to foreground: ${err.message}", err)
        }.getOrDefault(false)

    private fun stopForegroundAndSelf() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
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

    companion object {
        private const val TAG = "VideoPlaybackService"
        private const val SESSION_ID = "faserf_video_hub_session"
        private const val FALLBACK_CHANNEL_ID = "faserf_video_playback"
        // Matches Media3 DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID so its
        // full media controls notification atomically replaces this placeholder in place.
        private const val FALLBACK_NOTIFICATION_ID = 1001
        const val ACTION_SYNC_PLAYER = "de.faserf.videohub.action.SYNC_PLAYER"
        const val ACTION_STOP = "de.faserf.videohub.action.STOP_PLAYBACK"
        const val EXTRA_STARTED_FOREGROUND = "de.faserf.videohub.extra.STARTED_FOREGROUND"

        @Volatile
        var backgroundAudioEnabled: Boolean = true

        @Volatile
        private var externalPlayerRef: WeakReference<Player>? = null

        @Volatile
        private var activeSessionRef: WeakReference<MediaSession>? = null

        internal fun shouldStartAsForeground(
            hasMedia: Boolean,
            isPlaying: Boolean,
            playWhenReady: Boolean,
            allowBackgroundAudio: Boolean,
        ): Boolean = allowBackgroundAudio && (hasMedia || isPlaying || playWhenReady)

        fun attachPlayer(context: Context, player: Player?, allowBackgroundAudio: Boolean) {
            backgroundAudioEnabled = allowBackgroundAudio
            externalPlayerRef = player?.let(::WeakReference)
            if (player != null && allowBackgroundAudio) {
                val foreground = shouldStartAsForeground(
                    hasMedia = runCatching { player.mediaItemCount > 0 }.getOrDefault(false),
                    isPlaying = runCatching { player.isPlaying }.getOrDefault(false),
                    playWhenReady = runCatching { player.playWhenReady }.getOrDefault(false),
                    allowBackgroundAudio = allowBackgroundAudio,
                )
                startServiceSafe(context, ACTION_SYNC_PLAYER, foreground = foreground)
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

        private fun startServiceSafe(context: Context, action: String, foreground: Boolean) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, VideoPlaybackService::class.java)
                .setAction(action)
                .putExtra(EXTRA_STARTED_FOREGROUND, foreground)
            runCatching {
                if (foreground && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appCtx.startForegroundService(intent)
                } else {
                    appCtx.startService(intent)
                }
            }.onFailure { err ->
                FaserfLogger.w(
                    TAG,
                    "Unable to start ${if (foreground) "foreground " else ""}VideoPlaybackService: ${err.message}",
                    err,
                )
            }
        }
    }
}
