// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Exact zero-padding PCM bit-depth widener (`16-bit -> 24-bit packed LE`, `32-bit int`, or `float32`)
 * for USB DACs that advertise Android 14+ bit-perfect mixers only at wider bit depths.
 */
class PcmBitDepthWidenerAudioProcessor : BaseAudioProcessor() {
    @Volatile
    var targetEncoding: Int = C.ENCODING_INVALID

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val target = targetEncoding
        val supportedTarget = target == C.ENCODING_PCM_24BIT || target == C.ENCODING_PCM_32BIT || target == C.ENCODING_PCM_FLOAT
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || !supportedTarget) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        return AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, target)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val outEnc = outputAudioFormat.encoding
        val samples = inputBuffer.remaining() / 2
        if (samples <= 0) return
        val outBytes = when (outEnc) {
            C.ENCODING_PCM_24BIT -> samples * 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> samples * 4
            else -> return
        }
        val out = replaceOutputBuffer(outBytes).order(ByteOrder.LITTLE_ENDIAN)
        val inBuf = inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        when (outEnc) {
            C.ENCODING_PCM_24BIT -> repeat(samples) {
                val s = inBuf.short.toInt()
                out.put(0) // Exact zero-padded LSB
                out.put((s and 0xFF).toByte())
                out.put(((s ushr 8) and 0xFF).toByte())
            }
            C.ENCODING_PCM_32BIT -> repeat(samples) {
                out.putInt(inBuf.short.toInt() shl 16)
            }
            C.ENCODING_PCM_FLOAT -> repeat(samples) {
                out.putFloat(inBuf.short / 32768.0f)
            }
        }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }

    companion object {
        /** Pure helper exposed for bit-exact unit testing. */
        fun widen16To24PackedLe(sample16: Short): ByteArray {
            val s = sample16.toInt()
            return byteArrayOf(0, (s and 0xFF).toByte(), ((s ushr 8) and 0xFF).toByte())
        }

        fun widen16To32Int(sample16: Short): Int = sample16.toInt() shl 16
    }
}
