// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import de.faserf.common.DreamNowPlayingSnapshot
import de.faserf.common.NowPlayingDreamBus
import de.faserf.wallpaperstyle.MediaPlaybackStatus
import de.faserf.wallpaperstyle.MediaSessionCandidate
import de.faserf.wallpaperstyle.MediaSessionRetentionConfig
import de.faserf.wallpaperstyle.MediaSessionRetentionPolicy
import de.faserf.wallpaperstyle.MediaWallpaperSource
import de.faserf.wallpaperstyle.RetainedMediaSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Sticky platform `MediaSession` tracker backed by centralized [MediaSessionRetentionPolicy].
 * Keeps paused sessions for 15 min and stopped/destroyed sessions for 5 min with explicit dismiss.
 */
internal object MediaSessionTracker {
    @Volatile
    private var trackedController: MediaController? = null

    @Volatile
    private var retainedSession: RetainedMediaSession? = null

    @Volatile
    private var retainedArtworkBitmap: Bitmap? = null

    @Volatile
    private var dismissedFingerprint: String? = null

    private val retentionConfig = MediaSessionRetentionConfig()

    private val _media = MutableStateFlow(ActiveMediaSnapshot())
    val media: StateFlow<ActiveMediaSnapshot> = _media.asStateFlow()

    private val sessionCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            trackedController?.let(::publishFromController)
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            trackedController?.let(::publishFromController)
        }

        override fun onSessionDestroyed() {
            trackedController = null
            applyRetentionTransition(incoming = null, incomingBitmap = null)
        }
    }

    private fun controllerToCandidate(ctrl: MediaController, nowMs: Long): Pair<MediaSessionCandidate, Bitmap?> {
        val pb = ctrl.playbackState
        val md = ctrl.metadata
        val status = when (pb?.state) {
            PlaybackState.STATE_PLAYING -> MediaPlaybackStatus.PLAYING
            PlaybackState.STATE_BUFFERING -> if ((pb.playbackSpeed) > 0f) MediaPlaybackStatus.PLAYING else MediaPlaybackStatus.PAUSED
            PlaybackState.STATE_PAUSED -> MediaPlaybackStatus.PAUSED
            PlaybackState.STATE_STOPPED -> MediaPlaybackStatus.STOPPED
            else -> MediaPlaybackStatus.IDLE
        }
        val artUri = md?.getString(MediaMetadata.METADATA_KEY_ART_URI)
            ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
            ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
            ?: ""
        val artBmp = md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val actions = pb?.actions ?: 0L
        val candidate = MediaSessionCandidate(
            packageName = ctrl.packageName.orEmpty(),
            title = md?.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).orEmpty(),
            artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE).orEmpty(),
            album = md?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
            artworkUrl = artUri,
            positionMs = pb?.position ?: 0L,
            durationMs = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
            state = status,
            canSkipPrev = actions == 0L || (actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L,
            canSkipNext = actions == 0L || (actions and PlaybackState.ACTION_SKIP_TO_NEXT) != 0L,
            updatedAtMs = nowMs,
            sessionAlive = true,
            hasArtworkBitmap = artBmp != null,
        )
        return candidate to artBmp
    }

    private fun applyRetentionTransition(incoming: MediaSessionCandidate?, incomingBitmap: Bitmap?) {
        val nowMs = System.currentTimeMillis()
        if (MediaSessionRetentionPolicy.shouldClearDismissal(dismissedFingerprint, incoming)) {
            dismissedFingerprint = null
        }
        val next = MediaSessionRetentionPolicy.reconcile(
            previous = retainedSession,
            incoming = incoming,
            dismissedFingerprint = dismissedFingerprint,
            nowMs = nowMs,
            config = retentionConfig,
        )
        retainedSession = next
        if (next == null) {
            retainedArtworkBitmap = null
            _media.value = ActiveMediaSnapshot(state = "idle")
            NowPlayingDreamBus.markSourceStopped(MediaWallpaperSource.LOCAL_MEDIA_SESSION)
            return
        }
        val c = next.candidate
        val effectiveBmp = if (incomingBitmap != null && !incomingBitmap.isRecycled) {
            retainedArtworkBitmap = incomingBitmap
            incomingBitmap
        } else {
            retainedArtworkBitmap?.takeIf { !it.isRecycled }
        }
        val mappedState = when (c.state) {
            MediaPlaybackStatus.PLAYING -> "playing"
            MediaPlaybackStatus.PAUSED -> "paused"
            MediaPlaybackStatus.STOPPED -> "stopped"
            MediaPlaybackStatus.IDLE -> "idle"
        }
        val isHub = c.packageName.contains("mediahub", ignoreCase = true) ||
            c.packageName.contains("de.fabiseitz.launcher", ignoreCase = true)
        val snap = ActiveMediaSnapshot(
            state = mappedState,
            title = c.title,
            artist = c.artist,
            album = c.album,
            packageName = c.packageName,
            artworkUri = c.artworkUrl,
            artworkBitmap = effectiveBmp,
            durationMs = c.durationMs,
            positionMs = c.positionMs,
            canSkipNext = c.canSkipNext,
            canSkipPrev = c.canSkipPrev,
            mediaHubActive = isHub,
            isRetained = next.isRetained,
            isResumableFromRetention = next.isResumableFromRetention,
            updatedAtMs = c.updatedAtMs,
            sessionFingerprint = next.sessionFingerprint,
        )
        _media.value = snap
        if (!isHub) {
            if (effectiveBmp != null && snap.title.isNotBlank()) {
                NowPlayingDreamBus.latestSessionArtworkBitmap =
                    NowPlayingDreamBus.sessionBitmapKey(snap.packageName, snap.title, snap.artist) to effectiveBmp
            }
            if (snap.isActive && snap.title.isNotBlank()) {
                NowPlayingDreamBus.updateSource(
                    MediaWallpaperSource.LOCAL_MEDIA_SESSION,
                    DreamNowPlayingSnapshot(
                        title = snap.title,
                        artist = snap.artist,
                        album = snap.album,
                        artworkUrl = snap.artworkUri,
                        positionMs = snap.positionMs,
                        durationMs = snap.durationMs,
                        isPlaying = snap.state == "playing",
                        source = MediaWallpaperSource.LOCAL_MEDIA_SESSION,
                        packageName = snap.packageName,
                        playbackStatus = c.state,
                    ),
                )
            } else {
                NowPlayingDreamBus.markSourceStopped(MediaWallpaperSource.LOCAL_MEDIA_SESSION)
            }
        }
    }

    private fun publishFromController(active: MediaController) {
        val (candidate, artBmp) = controllerToCandidate(active, System.currentTimeMillis())
        if (MediaSessionExclusionPolicy.shouldExclude(
                packageName = candidate.packageName,
                title = candidate.title,
                artist = candidate.artist,
                album = candidate.album,
            )
        ) {
            applyRetentionTransition(incoming = null, incomingBitmap = null)
            return
        }
        applyRetentionTransition(candidate, artBmp)
    }

    fun updateFromControllers(controllers: List<MediaController>): MediaController? {
        val nowMs = System.currentTimeMillis()
        val eligible = controllers
            .map { ctrl -> ctrl to controllerToCandidate(ctrl, nowMs) }
            .filterNot { (_, pair) ->
                val c = pair.first
                MediaSessionExclusionPolicy.shouldExclude(
                    packageName = c.packageName,
                    title = c.title,
                    artist = c.artist,
                    album = c.album,
                )
            }
        if (eligible.isEmpty()) {
            trackedController?.let { runCatching { it.unregisterCallback(sessionCallback) } }
            trackedController = null
            applyRetentionTransition(incoming = null, incomingBitmap = null)
            return null
        }
        val preferredIdx = MediaSessionRetentionPolicy.selectPreferredIndex(eligible.map { it.second.first })
        val (active, pair) = eligible.getOrNull(preferredIdx) ?: eligible.first()
        if (trackedController?.sessionToken != active.sessionToken) {
            trackedController?.let { runCatching { it.unregisterCallback(sessionCallback) } }
            trackedController = active
            runCatching { active.registerCallback(sessionCallback) }
        }
        applyRetentionTransition(pair.first, pair.second)
        return active
    }

    fun dismissCurrentMedia() {
        val currentFp = retainedSession?.sessionFingerprint?.takeIf { it.isNotBlank() }
            ?: _media.value.sessionFingerprint.takeIf { it.isNotBlank() }
        dismissedFingerprint = currentFp
        retainedSession = null
        retainedArtworkBitmap = null
        _media.value = ActiveMediaSnapshot(state = "idle")
        NowPlayingDreamBus.markSourceStopped(MediaWallpaperSource.LOCAL_MEDIA_SESSION)
    }

    fun refreshMediaSession(context: Context): MediaController? {
        val msm = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return null
        val cn = ComponentName(context, LauncherNotificationListenerService::class.java)
        val controllers = runCatching { msm.getActiveSessions(cn) }.getOrDefault(emptyList())
        return updateFromControllers(controllers)
    }

    fun openActiveApp(context: Context): Boolean {
        val pkg = _media.value.packageName
        if (pkg.isBlank() || pkg == context.packageName) return false
        val pm = context.packageManager
        val intent = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    fun sendTransportCommand(context: Context, command: String, seekMs: Long = 0L): Boolean {
        val ctrl = refreshMediaSession(context)
        val lower = command.lowercase()
        if (ctrl == null) {
            return if (lower == "play" || lower == "play_pause") openActiveApp(context) else false
        }
        val tc = ctrl.transportControls
        return when (lower) {
            "play" -> { tc.play(); true }
            "pause" -> { tc.pause(); true }
            "stop" -> { tc.stop(); true }
            "next" -> { tc.skipToNext(); true }
            "previous", "prev" -> { tc.skipToPrevious(); true }
            "play_pause" -> {
                val pbState = ctrl.playbackState?.state
                if (pbState == PlaybackState.STATE_PLAYING || pbState == PlaybackState.STATE_BUFFERING) tc.pause() else tc.play()
                true
            }
            "seek" -> { tc.seekTo(seekMs); true }
            else -> false
        }
    }

    fun seekByDelta(context: Context, deltaMs: Long): Boolean {
        val ctrl = refreshMediaSession(context) ?: return false
        val pb = ctrl.playbackState ?: return false
        val target = (pb.position + deltaMs).coerceAtLeast(0L)
        return runCatching {
            ctrl.transportControls.seekTo(target)
            true
        }.getOrDefault(false)
    }

    fun setPlaybackSpeed(context: Context, speed: Float): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return false
        val ctrl = refreshMediaSession(context) ?: return false
        return runCatching {
            ctrl.transportControls.setPlaybackSpeed(speed.coerceIn(0.5f, 3.0f))
            true
        }.getOrDefault(false)
    }
}
