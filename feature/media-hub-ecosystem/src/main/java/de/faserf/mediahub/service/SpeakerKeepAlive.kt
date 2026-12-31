// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Keeps Bluetooth/USB audio sinks awake between tracks using a silent, low-power
 * 48 kHz mono PCM-16 `AudioTrack` without requesting audio focus.
 */
object SpeakerKeepAlive {
    private const val SAMPLE_RATE_HZ = 48_000
    private const val LINGER_MS = 15_000L
    private const val RETRY_BACKOFF_MS = 10_000L

    private val handler = Handler(Looper.getMainLooper())
    private var track: AudioTrack? = null
    private var active = false
    private var lastAttemptMs = 0L

    private val stopRunnable = Runnable { releaseInternal() }

    fun set(playingOnDevice: Boolean) {
        handler.post {
            active = playingOnDevice
            handler.removeCallbacks(stopRunnable)
            if (playingOnDevice) {
                ensureRunning()
            } else {
                handler.postDelayed(stopRunnable, LINGER_MS)
            }
        }
    }

    fun stopImmediately() {
        handler.post {
            active = false
            handler.removeCallbacks(stopRunnable)
            releaseInternal()
        }
    }

    private fun ensureRunning() {
        if (track?.playState == AudioTrack.PLAYSTATE_PLAYING) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastAttemptMs < RETRY_BACKOFF_MS) return
        lastAttemptMs = now
        releaseInternal()
        runCatching {
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(4096)
            val silence = ByteArray(minBuf)
            val builder = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE_HZ)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STATIC)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_POWER_SAVING)
            }
            val created = builder.build()
            created.write(silence, 0, silence.size)
            created.setLoopPoints(0, silence.size / 2, -1)
            created.play()
            track = created
        }.onFailure {
            releaseInternal()
        }
    }

    private fun releaseInternal() {
        val current = track ?: return
        track = null
        runCatching {
            if (current.playState == AudioTrack.PLAYSTATE_PLAYING) current.stop()
        }
        runCatching { current.release() }
    }
}
