// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.launcherux

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.view.Surface
import de.faserf.common.FaserfLogger
import de.faserf.tvremote.cast.ScreenAudioCastController
import de.faserf.tvremote.transport.TvTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service running `MediaProjection` H.264 encoding + Android 10+
 * `AudioPlaybackCapture` PCM streaming over dual-path transport:
 * - Path A: Companion `:8765/ws/cast` (preferred low-latency WebSocket binary frames)
 * - Path B: Direct ADB stream fallback when Companion WS is unavailable.
 */
class PhoneScreenAudioCaptureService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var projection: MediaProjection? = null
    private var virtualDisplay: android.hardware.display.VirtualDisplay? = null
    private var inputSurface: Surface? = null
    private var projectionCallback: MediaProjection.Callback? = null
    private var encoder: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var videoJob: Job? = null
    private var audioJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture()
            stopSelf()
            return START_NOT_STICKY
        }
        ensureNotificationChannel()
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notif, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }
        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        val captureAudio = intent?.getBooleanExtra(EXTRA_ENABLE_AUDIO, true) ?: true
        if (resultCode != 0 && data != null) {
            startCapture(resultCode, data, captureAudio)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopCapture()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startCapture(resultCode: Int, data: Intent, enableAudio: Boolean) {
        stopCapture()
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager ?: return
        val mp = mgr.getMediaProjection(resultCode, data) ?: return
        projection = mp
        val cb = object : MediaProjection.Callback() {
            override fun onStop() {
                stopCapture()
                stopSelf()
            }
        }
        projectionCallback = cb
        mp.registerCallback(cb, android.os.Handler(android.os.Looper.getMainLooper()))
        val transport = activeTransportProvider?.invoke()
        val controller = activeControllerProvider?.invoke()

        runCatching {
            val width = 1280
            val height = 720
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, 30)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            }
            val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface: Surface = codec.createInputSurface()
            inputSurface = surface
            codec.start()
            encoder = codec

            virtualDisplay = mp.createVirtualDisplay(
                "SmartHomeCast",
                width,
                height,
                resources.displayMetrics.densityDpi,
                0,
                surface,
                null,
                null,
            )

            videoJob = serviceScope.launch {
                val info = MediaCodec.BufferInfo()
                try {
                    while (isActive) {
                        val idx = codec.dequeueOutputBuffer(info, 10_000L)
                        if (idx >= 0) {
                            val outBuf = codec.getOutputBuffer(idx)
                            if (outBuf != null && info.size > 0 && transport != null && controller != null) {
                                val chunk = ByteArray(info.size)
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                outBuf.get(chunk)
                                val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                                controller.pushEncodedVideoFrame(transport, chunk, info.presentationTimeUs, isKey)
                            }
                            codec.releaseOutputBuffer(idx, false)
                        }
                    }
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    FaserfLogger.w(TAG, "Video encoder loop stopped: ${err.message}")
                }
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Video capture setup failed: ${err.message}")
        }

        if (enableAudio && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val config = AudioPlaybackCaptureConfiguration.Builder(mp)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .build()
                val sampleRate = 48_000
                val minBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(8192)
                val record = AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(config)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                            .build(),
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .build()
                record.startRecording()
                audioRecord = record
                audioJob = serviceScope.launch {
                    val pcmBuf = ByteArray(minBuf)
                    try {
                        while (isActive) {
                            val read = record.read(pcmBuf, 0, pcmBuf.size)
                            if (read > 0 && transport != null && controller != null) {
                                controller.pushCapturedAudioPcm(
                                    transport,
                                    pcmBuf.copyOf(read),
                                    System.nanoTime() / 1_000L,
                                )
                            }
                        }
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (err: Exception) {
                        FaserfLogger.w(TAG, "Audio capture loop stopped: ${err.message}")
                    }
                }
            }.onFailure { err ->
                FaserfLogger.w(TAG, "Audio capture unavailable: ${err.message}")
            }
        }
    }

    private fun stopCapture() {
        videoJob?.cancel()
        audioJob?.cancel()
        videoJob = null
        audioJob = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { audioRecord?.stop(); audioRecord?.release() }
        audioRecord = null
        runCatching { encoder?.stop(); encoder?.release() }
        encoder = null
        runCatching { inputSurface?.release() }
        inputSurface = null
        val mp = projection
        val cb = projectionCallback
        projection = null
        projectionCallback = null
        if (mp != null && cb != null) runCatching { mp.unregisterCallback(cb) }
        runCatching { mp?.stop() }
    }

    private fun ensureNotificationChannel() {
        val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
        de.faserf.notify.android.FaserfNotificationChannelRegistry.ensureChannel(this, CHANNEL_ID, isGerman = isDe)
    }

    private fun buildNotification(): Notification {
        val iconRes = resources.getIdentifier("ic_stat_media", "drawable", packageName)
            .takeIf { it != 0 } ?: android.R.drawable.stat_sys_upload
        val openIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("faserf-app://tv_remote")).apply {
            setPackage(packageName)
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openPi = android.app.PendingIntent.getActivity(
            this, NOTIFICATION_ID, openIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val stopPi = android.app.PendingIntent.getService(
            this, NOTIFICATION_ID + 1,
            android.content.Intent(this, PhoneScreenAudioCaptureService::class.java).setAction(ACTION_STOP),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle(if (isDe) "Übertragung auf TV" else "Casting to TV")
                .setContentText(if (isDe) "Bildschirm & Audio werden übertragen" else "Streaming screen & audio to connected TV")
                .setSmallIcon(iconRes)
                .setContentIntent(openPi)
                .setOngoing(true)
                .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, if (isDe) "Stopp" else "Stop", stopPi).build())
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle(if (isDe) "Übertragung auf TV" else "Casting to TV")
                .setSmallIcon(iconRes)
                .setContentIntent(openPi)
                .build()
        }
    }

    companion object {
        private const val TAG = "PhoneCastService"
        private const val CHANNEL_ID = de.faserf.notify.android.FaserfNotificationChannelRegistry.CH_MEDIA_CAST
        private const val NOTIFICATION_ID = 48640
        const val ACTION_STOP = "de.faserf.launcherux.CAST_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_ENABLE_AUDIO = "enable_audio"

        @Volatile var activeTransportProvider: (() -> TvTransport?)? = null
        @Volatile var activeControllerProvider: (() -> ScreenAudioCastController?)? = null
    }
}
