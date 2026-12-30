// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import android.app.Activity
import android.app.AppOpsManager
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Process
import android.util.Rational
import androidx.core.content.ContextCompat

/**
 * Full Android Picture-in-Picture controller with dynamic aspect ratio, `sourceRectHint`,
 * RW/PlayPause/FF `RemoteAction`s, `OPSTR_PICTURE_IN_PICTURE` check, `seamlessResizeEnabled = false`,
 * and API 31+ proactive `setPictureInPictureParams`.
 */
internal class CinemaPictureInPicture(
    private val activity: Activity,
    private val onTogglePlayPause: () -> Unit,
    private val onSeekByMs: (Long) -> Unit,
    private val seekBackwardMs: () -> Long,
    private val seekForwardMs: () -> Long,
) {
    private var receiverRegistered = false
    private var lastVideoWidth = 16
    private var lastVideoHeight = 9
    private var lastSourceRect: Rect? = null
    private var lastPaused = false
    private var lastCanAutoEnter = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_TOGGLE_PLAY -> onTogglePlayPause()
                ACTION_REWIND -> onSeekByMs(-seekBackwardMs())
                ACTION_FORWARD -> onSeekByMs(seekForwardMs())
            }
        }
    }

    fun register() {
        if (receiverRegistered || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val filter = IntentFilter().apply {
            addAction(ACTION_TOGGLE_PLAY)
            addAction(ACTION_REWIND)
            addAction(ACTION_FORWARD)
        }
        ContextCompat.registerReceiver(activity, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
    }

    fun unregister() {
        if (!receiverRegistered) return
        runCatching { activity.unregisterReceiver(receiver) }
        receiverRegistered = false
    }

    fun isPipAllowed(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val appOps = activity.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return true
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_PICTURE_IN_PICTURE, Process.myUid(), activity.packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_PICTURE_IN_PICTURE, Process.myUid(), activity.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED || mode == AppOpsManager.MODE_DEFAULT
    }

    fun updateVideoGeometry(width: Int, height: Int, sourceRect: Rect? = null) {
        if (width > 0 && height > 0) {
            lastVideoWidth = width
            lastVideoHeight = height
        }
        if (sourceRect != null && !sourceRect.isEmpty) {
            lastSourceRect = sourceRect
        }
        pushParamsIfApi31()
    }

    fun updatePlaybackState(isPaused: Boolean, autoEnterAllowed: Boolean) {
        if (lastPaused == isPaused && lastCanAutoEnter == autoEnterAllowed) return
        lastPaused = isPaused
        lastCanAutoEnter = autoEnterAllowed
        pushParamsIfApi31()
    }

    fun enterPip(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !isPipAllowed()) return false
        return runCatching { activity.enterPictureInPictureMode(buildParams()) }.getOrDefault(false)
    }

    private fun pushParamsIfApi31() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        runCatching { activity.setPictureInPictureParams(buildParams()) }
    }

    private fun buildParams(): PictureInPictureParams {
        val ratio = clampAspectRatio(lastVideoWidth, lastVideoHeight)
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(ratio)
            .setActions(buildRemoteActions(lastPaused))
        lastSourceRect?.let { builder.setSourceRectHint(it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(lastCanAutoEnter)
            builder.setSeamlessResizeEnabled(false)
        }
        return builder.build()
    }

    private fun buildRemoteActions(isPaused: Boolean): List<RemoteAction> {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        fun pi(action: String, code: Int) = PendingIntent.getBroadcast(
            activity, code, Intent(action).setPackage(activity.packageName), flags,
        )
        return listOf(
            RemoteAction(
                Icon.createWithResource(activity, android.R.drawable.ic_media_rew),
                "Rewind",
                "Rewind",
                pi(ACTION_REWIND, 1),
            ),
            RemoteAction(
                Icon.createWithResource(
                    activity,
                    if (isPaused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause,
                ),
                if (isPaused) "Play" else "Pause",
                if (isPaused) "Play" else "Pause",
                pi(ACTION_TOGGLE_PLAY, 2),
            ),
            RemoteAction(
                Icon.createWithResource(activity, android.R.drawable.ic_media_ff),
                "Forward",
                "Forward",
                pi(ACTION_FORWARD, 3),
            ),
        )
    }

    companion object {
        private const val ACTION_TOGGLE_PLAY = "de.faserf.cinema.action.PIP_TOGGLE_PLAY"
        private const val ACTION_REWIND = "de.faserf.cinema.action.PIP_REWIND"
        private const val ACTION_FORWARD = "de.faserf.cinema.action.PIP_FORWARD"

        data class AspectPair(val numerator: Int, val denominator: Int)

        /** Pure JVM-testable aspect clamping to Android's supported PiP window range `[100/239, 239/100]`. */
        fun clampAspectPair(width: Int, height: Int): AspectPair {
            if (width <= 0 || height <= 0) return AspectPair(16, 9)
            val ratio = width.toDouble() / height.toDouble()
            return when {
                ratio < 0.42 -> AspectPair(100, 239)
                ratio > 2.38 -> AspectPair(239, 100)
                else -> AspectPair(width, height)
            }
        }

        /** Clamps aspect ratio to Android's supported PiP window range `[100/239, 239/100]`. */
        fun clampAspectRatio(width: Int, height: Int): Rational {
            val pair = clampAspectPair(width, height)
            return Rational(pair.numerator, pair.denominator)
        }
    }
}
