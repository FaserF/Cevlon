// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import de.faserf.mediacore.engine.UsbBitPerfectPolicy

/** Outcome of attempting to activate or clear Android 14+ bit-perfect USB DAC mixer mode. */
data class BitPerfectMixerState(
    val active: Boolean = false,
    val deviceName: String? = null,
    val encoding: Int = C.ENCODING_INVALID,
    val sampleRateHz: Int = 0,
    val widenerTargetEncoding: Int = C.ENCODING_INVALID,
)

/**
 * Negotiates `AudioManager.setPreferredMixerAttributes(..., MIXER_BEHAVIOR_BIT_PERFECT)` (API 34+)
 * and `ExoPlayer.setPreferredAudioDevice(usb)` when bit-perfect playback is requested with no DSP.
 */
class UsbBitPerfectMixerController(
    context: Context,
) {
    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var activeDevice: AudioDeviceInfo? = null
    private var activeAttrs: AudioAttributes? = null

    var state: BitPerfectMixerState = BitPerfectMixerState()
        private set

    fun configureForTrack(
        players: List<ExoPlayer>,
        requested: Boolean,
        dspBypassed: Boolean,
        sourceEncoding: Int,
        sampleRateHz: Int,
        channelCount: Int,
    ): BitPerfectMixerState {
        val am = audioManager ?: return clear(players)
        if (!requested || !dspBypassed || sampleRateHz <= 0 || channelCount <= 0) {
            return clear(players)
        }
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        val usb = UsbBitPerfectPolicy.selectUsbOutputDevice(
            routedDevices = emptyList(),
            allOutputDevices = outputs,
            deviceTypeOf = { it.type },
        ) ?: return clear(players)

        players.forEach { it.setPreferredAudioDevice(usb) }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            state = BitPerfectMixerState(
                active = false,
                deviceName = usb.productName?.toString()?.ifBlank { "USB DAC" } ?: "USB DAC",
                sampleRateHz = sampleRateHz,
            )
            return state
        }

        val mediaAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        val supported = runCatching { am.getSupportedMixerAttributes(usb) }.getOrDefault(emptyList())
        val match = selectBestBitPerfectMixer(supported, sourceEncoding, sampleRateHz, channelCount)
        if (match == null) {
            clearPreferredMixer(am)
            state = BitPerfectMixerState(
                active = false,
                deviceName = usb.productName?.toString()?.ifBlank { "USB DAC" } ?: "USB DAC",
                sampleRateHz = sampleRateHz,
            )
            return state
        }
        val applied = runCatching { am.setPreferredMixerAttributes(mediaAttrs, usb, match) }.getOrDefault(false)
        if (applied) {
            activeDevice = usb
            activeAttrs = mediaAttrs
            val widener = if (sourceEncoding == C.ENCODING_PCM_16BIT && match.format.encoding != AudioFormat.ENCODING_PCM_16BIT) {
                toMedia3PcmEncoding(match.format.encoding)
            } else {
                C.ENCODING_INVALID
            }
            state = BitPerfectMixerState(
                active = true,
                deviceName = usb.productName?.toString()?.ifBlank { "USB DAC" } ?: "USB DAC",
                encoding = match.format.encoding,
                sampleRateHz = match.format.sampleRate,
                widenerTargetEncoding = widener,
            )
        } else {
            state = BitPerfectMixerState(active = false, deviceName = usb.productName?.toString(), sampleRateHz = sampleRateHz)
        }
        return state
    }

    fun clear(players: List<ExoPlayer>): BitPerfectMixerState {
        audioManager?.let(::clearPreferredMixer)
        players.forEach { runCatching { it.setPreferredAudioDevice(null) } }
        state = BitPerfectMixerState()
        return state
    }

    private fun clearPreferredMixer(am: AudioManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val dev = activeDevice
            val attrs = activeAttrs
            if (dev != null && attrs != null) {
                runCatching { am.clearPreferredMixerAttributes(attrs, dev) }
            }
        }
        activeDevice = null
        activeAttrs = null
    }

    private fun selectBestBitPerfectMixer(
        candidates: List<AudioMixerAttributes>,
        sourceEncoding: Int,
        sampleRateHz: Int,
        channelCount: Int,
    ): AudioMixerAttributes? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        val bitPerfect = candidates.filter { it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT }
        val exact = bitPerfect.firstOrNull {
            it.format.sampleRate == sampleRateHz &&
                it.format.channelCount == channelCount &&
                it.format.encoding == sourceEncoding
        }
        if (exact != null) return exact
        return bitPerfect.firstOrNull {
            it.format.sampleRate == sampleRateHz &&
                it.format.channelCount == channelCount &&
                it.format.encoding in setOf(
                    AudioFormat.ENCODING_PCM_24BIT_PACKED,
                    AudioFormat.ENCODING_PCM_32BIT,
                    AudioFormat.ENCODING_PCM_FLOAT,
                )
        }
    }

    companion object {
        /** Maps Android [AudioFormat] encoding constants to Media3 [C] PCM encoding constants. */
        fun toMedia3PcmEncoding(androidEncoding: Int): Int = when (androidEncoding) {
            AudioFormat.ENCODING_PCM_16BIT -> C.ENCODING_PCM_16BIT
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> C.ENCODING_PCM_24BIT
            AudioFormat.ENCODING_PCM_32BIT -> C.ENCODING_PCM_32BIT
            AudioFormat.ENCODING_PCM_FLOAT -> C.ENCODING_PCM_FLOAT
            else -> C.ENCODING_INVALID
        }
    }
}
