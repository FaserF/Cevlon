// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import de.faserf.mediacore.engine.HapticPulseFrame
import de.faserf.mediacore.engine.SignalPathEvaluator
import de.faserf.mediacore.engine.SignalPathInput
import de.faserf.mediacore.engine.SignalPathReport
import de.faserf.mediacore.engine.UsbBitPerfectPolicy
import de.faserf.mediacore.engine.UsbMixerCandidate
import java.util.concurrent.atomic.AtomicLong

/** Snapshot of probed audio hardware output device (USB DAC, Bluetooth, or Speaker). */
data class ProbedAudioOutput(
    val name: String,
    val isUsb: Boolean,
    val sampleRateHz: Int,
    val bitPerfectSupported: Boolean,
)

/**
 * Phone-only musical haptics driver and cross-device USB DAC / Signal Path prober.
 * Haptic pulses are strictly disabled on Android TV (`isTv == true`).
 */
class UsbDacAndHapticsBridge(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val isTv = appContext.packageManager.hasSystemFeature("android.software.leanback")
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val lastPulseMs = AtomicLong(0L)

    private val vibrator: Vibrator? by lazy {
        if (isTv) return@lazy null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    fun probeActiveOutput(): ProbedAudioOutput {
        val am = audioManager ?: return ProbedAudioOutput("System Output", false, 48_000, false)
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        val usb = UsbBitPerfectPolicy.selectUsbOutputDevice(
            routedDevices = emptyList<AudioDeviceInfo>(),
            allOutputDevices = outputs,
            deviceTypeOf = { it.type },
        )
        if (usb != null) {
            val rate = usb.sampleRates.maxOrNull() ?: 48_000
            val bp = if (Build.VERSION.SDK_INT >= UsbBitPerfectPolicy.API_BIT_PERFECT_MIXER) {
                runCatching {
                    val attrs = am.getSupportedMixerAttributes(usb.formatAttributes())
                    val candidates = attrs.map {
                        UsbMixerCandidate(
                            encoding = it.format.encoding,
                            sampleRateHz = it.format.sampleRate,
                            channelCount = it.format.channelCount,
                            bitPerfect = it.mixerBehavior == android.media.AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT,
                        )
                    }
                    UsbBitPerfectPolicy.selectBitPerfectProfileIndex(candidates, candidates.firstOrNull()?.encoding ?: 0, rate, 2) >= 0
                }.getOrDefault(false)
            } else {
                false
            }
            return ProbedAudioOutput(
                name = usb.productName?.toString()?.ifBlank { "USB DAC" } ?: "USB DAC",
                isUsb = true,
                sampleRateHz = rate,
                bitPerfectSupported = bp,
            )
        }
        val active = outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET }
            ?: outputs.firstOrNull()
        val label = when (active?.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> active.productName?.toString()?.ifBlank { "Bluetooth A2DP" } ?: "Bluetooth A2DP"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired Headphones"
            AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_HDMI_EARC -> "HDMI Audio"
            else -> "Speaker"
        }
        return ProbedAudioOutput(label, false, active?.sampleRates?.maxOrNull() ?: 48_000, false)
    }

    fun evaluateSignalPath(
        sourceCodec: String,
        sourceSampleRateHz: Int,
        sourceBitDepth: Int,
        sourceChannels: Int,
        hasActiveEq: Boolean,
        hasActiveReplayGain: Boolean,
        hasActiveOtherDsp: Boolean,
        playbackSpeed: Float,
        bitPerfectRequested: Boolean,
    ): SignalPathReport {
        val output = probeActiveOutput()
        val codecUpper = sourceCodec.uppercase()
        val lossless = codecUpper.contains("FLAC") || codecUpper.contains("ALAC") ||
            codecUpper.contains("WAV") || codecUpper.contains("PCM") || codecUpper.contains("AIFF")
        return SignalPathEvaluator.evaluate(
            SignalPathInput(
                sourceCodec = codecUpper.ifBlank { "AAC" },
                sourceSampleRateHz = if (sourceSampleRateHz > 0) sourceSampleRateHz else 44_100,
                sourceBitDepth = if (sourceBitDepth > 0) sourceBitDepth else 16,
                sourceChannels = if (sourceChannels > 0) sourceChannels else 2,
                isLosslessSource = lossless,
                outputSampleRateHz = output.sampleRateHz,
                outputBitDepth = if (output.isUsb) 24 else 16,
                outputDeviceName = output.name,
                isUsbDevice = output.isUsb,
                bitPerfectMixerActive = output.isUsb && output.bitPerfectSupported && bitPerfectRequested && !hasActiveEq && !hasActiveReplayGain && !hasActiveOtherDsp,
                bitPerfectRequested = bitPerfectRequested,
                hasActiveEq = hasActiveEq,
                hasActiveReplayGain = hasActiveReplayGain,
                hasActiveOtherDsp = hasActiveOtherDsp,
                playbackSpeed = playbackSpeed,
                floatPipelineActive = hasActiveEq || hasActiveReplayGain || hasActiveOtherDsp,
            ),
        )
    }

    fun emitHapticPulse(frame: HapticPulseFrame) {
        if (isTv) return
        val vib = vibrator ?: return
        if (!vib.hasVibrator() || !frame.isKick) return
        val now = System.currentTimeMillis()
        if (now - lastPulseMs.get() < 160L) return
        lastPulseMs.set(now)
        val amp = (frame.bassEnergy * 180f).toInt().coerceIn(30, 190)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createOneShot(22L, amp))
            }
        }
    }

    private fun AudioDeviceInfo.formatAttributes(): AudioDeviceInfo = this
}
