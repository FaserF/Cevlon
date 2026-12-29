// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import app.flick.tv.BuildConfig
import de.faserf.common.FaserfLogger
import de.faserf.mediacore.engine.KaraokeMode
import de.faserf.mediacore.engine.NoOpOnnxAudioSeparation
import de.faserf.mediacore.engine.OnnxAudioSeparationCapability
import de.faserf.mediacore.engine.StemMixLevels
import de.faserf.mediahub.controller.OnnxAudioSeparationProvider
import de.faserf.pixelai.InferenceBudget
import de.faserf.pixelai.TensorG5HardwareProfile
import java.io.File
import java.nio.FloatBuffer

/**
 * `fullFleet` smartphone ONNX stem-separation capability binding with Tensor G5
 * [TensorG5HardwareProfile] thermal-aware inference budgeting.
 * Loads `models/stem_separator.onnx` into a real [OrtSession] when installed and falls
 * back honestly to [FourStemDspSeparator] whenever the model is absent, `tvOnly` is enabled,
 * thermal headroom is exhausted, or ONNX inference fails.
 */
class FullFleetOnnxAudioSeparation(
    private val appContext: Context? = null,
) : OnnxAudioSeparationCapability {
    private val sessionLock = Any()
    @Volatile
    private var cachedSession: OrtSession? = null
    @Volatile
    private var cachedModelModifiedMs: Long = -1L
    @Volatile
    private var cachedInputName: String? = null

    private val runtimePresent: Boolean by lazy {
        if (BuildConfig.TV_ONLY) false
        else runCatching { Class.forName("ai.onnxruntime.OrtEnvironment"); true }.getOrDefault(false)
    }

    private fun modelFile(): File? = appContext?.let { File(it.filesDir, MODEL_REL_PATH) }

    private fun hasOnnxModel(): Boolean {
        val file = modelFile() ?: return false
        return file.isFile && file.length() > 0L
    }

    fun currentBudget(): InferenceBudget {
        val ctx = appContext ?: return InferenceBudget.THROTTLED_BATCH
        return runCatching { TensorG5HardwareProfile.probe(ctx).budget }
            .getOrDefault(InferenceBudget.THROTTLED_BATCH)
    }

    override val isAvailable: Boolean
        get() = !BuildConfig.TV_ONLY &&
            runtimePresent &&
            hasOnnxModel() &&
            currentBudget() != InferenceBudget.CLOUD_OR_HEURISTIC_ONLY

    override val modelVersion: String
        get() = when {
            BuildConfig.TV_ONLY || currentBudget() == InferenceBudget.CLOUD_OR_HEURISTIC_ONLY -> "mid-side-fallback"
            !runtimePresent || !hasOnnxModel() -> "dsp-4stem-biquad"
            currentBudget() == InferenceBudget.FULL_NPU_CONCURRENT -> "onnx-stem-v1-tensor-g5"
            else -> "onnx-stem-v1-throttled"
        }

    override fun supportedModes(): Set<KaraokeMode> =
        if (isAvailable) {
            setOf(KaraokeMode.OFF, KaraokeMode.MID_SIDE_DSP, KaraokeMode.ONNX_STUDIO_FULL_FLEET)
        } else {
            setOf(KaraokeMode.OFF, KaraokeMode.MID_SIDE_DSP)
        }

    override fun separateInterleavedStereo(
        pcm: FloatArray,
        sampleRateHz: Int,
        mix: StemMixLevels,
    ): FloatArray {
        val frames = pcm.size / 2
        if (frames > 0 && isAvailable) {
            val onnxOut = runCatching { runOnnxSession(pcm, frames, mix) }
                .onFailure { err -> FaserfLogger.w(TAG, "ONNX stem inference failed, falling back to 4-stem DSP", err) }
                .getOrNull()
            if (onnxOut != null) return onnxOut
        }
        return FourStemDspSeparator.separate(pcm, sampleRateHz, mix)
    }

    private fun runOnnxSession(
        pcm: FloatArray,
        frames: Int,
        mix: StemMixLevels,
    ): FloatArray? {
        val planar = FloatArray(2 * frames)
        for (i in 0 until frames) {
            planar[i] = pcm[i * 2]
            planar[frames + i] = pcm[i * 2 + 1]
        }
        val shape = longArrayOf(1L, 2L, frames.toLong())
        val gains = floatArrayOf(mix.vocalsGain, mix.drumsGain, mix.bassGain, mix.otherGain)

        synchronized(sessionLock) {
            val (env, session) = ensureSessionLocked() ?: return null
            val inputName = cachedInputName ?: session.inputNames.firstOrNull() ?: return null
            return OnnxTensor.createTensor(env, FloatBuffer.wrap(planar), shape).use { inputTensor ->
                session.run(mapOf(inputName to inputTensor)).use { result ->
                    mixOnnxOutputs(result, frames, gains, pcm.size)
                }
            }
        }
    }

    private fun ensureSessionLocked(): Pair<OrtEnvironment, OrtSession>? {
        val file = modelFile()?.takeIf { it.isFile && it.length() > 0L } ?: return null
        val env = OrtEnvironment.getEnvironment()
        val mod = file.lastModified()
        val existing = cachedSession
        if (existing != null && cachedModelModifiedMs == mod) {
            return env to existing
        }
        closeSessionLocked()
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(
                if (currentBudget() == InferenceBudget.FULL_NPU_CONCURRENT) 4 else 2,
            )
        }
        return try {
            val created = env.createSession(file.absolutePath, opts)
            cachedSession = created
            cachedModelModifiedMs = mod
            cachedInputName = created.inputNames.firstOrNull()
            env to created
        } finally {
            runCatching { opts.close() }
        }
    }

    private fun mixOnnxOutputs(
        result: OrtSession.Result,
        frames: Int,
        gains: FloatArray,
        outLength: Int,
    ): FloatArray? {
        val out = FloatArray(outLength)
        val firstTensor = result.get(0) as? OnnxTensor ?: return null
        val infoShape = firstTensor.info.shape
        if (result.size() >= 4) {
            for (stem in 0 until 4) {
                val tensor = result.get(stem) as? OnnxTensor ?: return null
                val buf = tensor.floatBuffer ?: return null
                if (buf.remaining() < 2 * frames) return null
                val g = gains[stem].coerceIn(0f, 2f)
                for (i in 0 until frames) {
                    val lIdx = i * 2
                    out[lIdx] += buf.get(i) * g
                    out[lIdx + 1] += buf.get(frames + i) * g
                }
            }
        } else {
            val expectedMin = 4 * 2 * frames
            val buf = firstTensor.floatBuffer ?: return null
            if (buf.remaining() < expectedMin || (infoShape.size !in 3..4)) return null
            val stemStride = 2 * frames
            for (stem in 0 until 4) {
                val base = stem * stemStride
                val g = gains[stem].coerceIn(0f, 2f)
                for (i in 0 until frames) {
                    val lIdx = i * 2
                    out[lIdx] += buf.get(base + i) * g
                    out[lIdx + 1] += buf.get(base + frames + i) * g
                }
            }
        }
        for (i in out.indices) {
            out[i] = out[i].coerceIn(-1f, 1f)
        }
        return out
    }

    fun closeSession() {
        synchronized(sessionLock) {
            closeSessionLocked()
        }
    }

    private fun closeSessionLocked() {
        runCatching { cachedSession?.close() }
            .onFailure { FaserfLogger.d(TAG, "ONNX session close skipped: ${it.message}") }
        cachedSession = null
        cachedInputName = null
        cachedModelModifiedMs = -1L
    }

    companion object {
        private const val TAG = "FullFleetOnnxAudio"
        const val MODEL_REL_PATH = "models/stem_separator.onnx"
    }
}

object OnnxAudioSeparationBinding {
    @Volatile
    private var lastBinding: FullFleetOnnxAudioSeparation? = null

    fun register() {
        register(null)
    }

    fun register(context: Context?) {
        lastBinding?.closeSession()
        if (BuildConfig.TV_ONLY || !BuildConfig.FULL_FLEET) {
            lastBinding = null
            OnnxAudioSeparationProvider.install(NoOpOnnxAudioSeparation)
        } else {
            val binding = FullFleetOnnxAudioSeparation(context?.applicationContext)
            lastBinding = binding
            OnnxAudioSeparationProvider.install(binding)
        }
    }

    fun currentBudget(): InferenceBudget =
        lastBinding?.currentBudget() ?: InferenceBudget.CLOUD_OR_HEURISTIC_ONLY
}
