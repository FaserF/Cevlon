package de.faserf.cinema.engine.mpv

import android.content.Context
import android.os.Build
import com.edde746.mpv.GlCapabilities
import com.edde746.mpv.GpuVoPolicy
import com.edde746.mpv.MediaCodecQuery
import com.edde746.mpv.MpvPlayer

/**
 * Controls video output (`mediacodec` plane vs `gpu` / `gpu-next`), HDR-to-SDR tone mapping,
 * Dolby Vision Profile 5/7/8 routing, cheap GL render tier, SW decode fallback, and shaders.
 */
internal class MpvVoController(
    private val context: Context,
    @Volatile var userConfig: MpvUserConfig,
    private val hdrToSdr: HdrToSdr,
    private val dolbyVisionOutputAllowed: Boolean,
    private val log: EngineLog,
) {
    private val reasons = linkedSetOf<String>()
    private var hdrOutput: Boolean = true
    private var hdrSeen: Boolean = false
    private var ambientOverrodeKeepAspect: Boolean = false
    private var cheapRenderApplied: Boolean = false
    private var dolbyVisionConversion: DolbyVisionConversion = DolbyVisionConversion.AUTO
    private var userShaders: List<String> = emptyList()
    private var ambientShader: String? = null
    private var activeVo: String? = null
    private var dvCandidates: List<GpuVoPolicy.DvDecoderCandidate> = emptyList()
    private var bigOceanAv1: Boolean = false
    private var hardwareAvcHigh10: Boolean = true
    private var hardwareHevcMain10: Boolean = true
    private var hardwareAv1: Boolean = true
    private var textureNorm16: Boolean = true

    fun initializeCapabilities() {
        dvCandidates = runCatching { MediaCodecQuery.dvDecoderCandidates }.getOrDefault(emptyList())
        bigOceanAv1 = runCatching { MediaCodecQuery.bigOceanAv1 }.getOrDefault(false)
        hardwareAvcHigh10 = runCatching { MediaCodecQuery.hardwareAvcHigh10 }.getOrDefault(true)
        hardwareHevcMain10 = runCatching { MediaCodecQuery.hardwareHevcMain10 }.getOrDefault(true)
        hardwareAv1 = runCatching { MediaCodecQuery.hardwareAv1 }.getOrDefault(true)
        textureNorm16 = runCatching { GlCapabilities.textureNorm16 }.getOrDefault(true)
    }

    fun isHdrOutputEnabled(): Boolean = hdrOutput

    fun setHdrOutput(enabled: Boolean): Boolean {
        val changed = hdrOutput != enabled
        hdrOutput = enabled
        return changed
    }

    fun setDolbyVisionConversion(conversion: DolbyVisionConversion) {
        dolbyVisionConversion = conversion
    }

    fun setUserShaders(paths: List<String>) {
        userShaders = paths.filter(String::isNotBlank)
        updateShaderReason()
    }

    fun setAmbientShader(path: String?) {
        ambientShader = path?.takeIf(String::isNotBlank)
        updateShaderReason()
    }

    fun resetForNewFile() {
        hdrSeen = false
        reasons.remove(GpuVoPolicy.REASON_FORMAT_REJECTED)
        reasons.remove(GpuVoPolicy.REASON_SW_DECODE)
        reasons.remove(GpuVoPolicy.REASON_CODEC_SW_DECODE)
        reasons.remove(GpuVoPolicy.REASON_HDR_ASPECTS)
        reasons.remove(GpuVoPolicy.REASON_TONE_MAP)
        reasons.remove(GpuVoPolicy.REASON_DV_RESHAPE)
        reasons.remove(GpuVoPolicy.REASON_HW_DECODE_FAILURE)
        updateShaderReason()
    }

    fun markFormatRejected() {
        reasons += GpuVoPolicy.REASON_FORMAT_REJECTED
    }

    fun markHardwareDecodeFailure(player: MpvPlayer) {
        reasons += GpuVoPolicy.REASON_HW_DECODE_FAILURE
        if (!userConfig.overrides("hwdec")) {
            player.setProperty("hwdec", "no")
        }
        log.w(TAG, "Hardware decode stalled/failed; falling back to software decode")
    }

    fun applyPreOpenCodecRouting(player: MpvPlayer, codec: String?, codecProfile: String?) {
        val needsSw = GpuVoPolicy.needsSoftwareDecode(
            codec = codec,
            codecProfile = codecProfile,
            hardwareHigh10 = hardwareAvcHigh10,
            hardwareHevcMain10 = hardwareHevcMain10,
            hardwareAv1 = hardwareAv1,
        )
        if (needsSw) {
            reasons += GpuVoPolicy.REASON_CODEC_SW_DECODE
            if (!userConfig.overrides("hwdec")) {
                player.setProperty("hwdec", "no")
            }
            log.i(TAG, "Pre-routing $codec ($codecProfile) to software decode")
        } else {
            reasons.remove(GpuVoPolicy.REASON_CODEC_SW_DECODE)
        }
    }

    fun applyShaderChain(player: MpvPlayer) {
        if (userConfig.overrides("glsl-shaders")) return
        val combined = buildList {
            addAll(userShaders)
            ambientShader?.let(::add)
        }
        player.setProperty("glsl-shaders", combined.joinToString(":"))
        if (!userConfig.overrides("keepaspect")) {
            if (ambientShader != null) {
                player.setProperty("keepaspect", "no")
                ambientOverrodeKeepAspect = true
            } else if (ambientOverrodeKeepAspect) {
                player.setProperty("keepaspect", "yes")
                ambientOverrodeKeepAspect = false
            }
        }
    }

    fun applyDolbyVisionDecoderOptions(
        player: MpvPlayer,
        doviProfile: Int?,
        engineDecoderOptions: MutableMap<String, String>,
        hwdecCurrent: String? = null,
    ) {
        val displaySupportsDv = DisplayHdr.supportsDolbyVision(context)
        val routing = GpuVoPolicy.dvRouting(
            conversionMode = dolbyVisionConversion.engineValue,
            displaySupportsDv = displaySupportsDv,
            dvOutputAllowed = dolbyVisionOutputAllowed,
        )
        val nativeP5 = GpuVoPolicy.nativeDvDecoder(dvCandidates, 5) != null
        val dvOptions = GpuVoPolicy.dvDecoderOptions(
            conversionMode = routing.conversionMode,
            displaySupportsDv = routing.displaySupportsDv,
            doviProfile = doviProfile,
            nativeP5Decoder = nativeP5,
        )
        engineDecoderOptions["dolby_vision"] = if (dvOptions.dolbyVision) "1" else "0"
        engineDecoderOptions["dv_p7_mode"] = dvOptions.p7Mode
        player.setProperty(MpvUserConfig.DECODER_OPTIONS, userConfig.decoderOptions(engineDecoderOptions))

        val swNeedsReshape = GpuVoPolicy.softwareDecodeNeedsDvReshaping(doviProfile, routing.conversionMode, hwdecCurrent)
        val needsSw = GpuVoPolicy.needsSoftwareRender(hwdecCurrent)
        if (swNeedsReshape || GpuVoPolicy.needsDvReshaping(doviProfile, routing.conversionMode, nativeP5, softwareDecode = needsSw)) {
            reasons += GpuVoPolicy.REASON_DV_RESHAPE
        } else {
            reasons.remove(GpuVoPolicy.REASON_DV_RESHAPE)
        }
    }

    fun updateToneMappingReason(gamma: String?, dolbyVisionDecoder: Boolean, hwdecCurrent: String? = null) {
        if (GpuVoPolicy.isHdrTransfer(gamma)) hdrSeen = true
        if (GpuVoPolicy.hardwareDroppedHdr(hdrSeen, gamma, hwdecCurrent)) {
            reasons += GpuVoPolicy.REASON_HDR_ASPECTS
            if (!userConfig.overrides("hwdec")) {
                log.w(TAG, "Hardware decoder dropped HDR metadata (gamma=$gamma); flagging GL fallback")
            }
        }
        val displayTypes = DisplayHdr.hdrTypes(context)
        val needsMap = GpuVoPolicy.needsToneMapping(
            gamma = gamma,
            displayHdrTypes = displayTypes,
            dolbyVisionDecoder = dolbyVisionDecoder,
            hdrOutput = hdrOutput,
            conversionMode = hdrToSdr.mpv,
            sdkInt = Build.VERSION.SDK_INT,
        )
        if (needsMap) reasons += GpuVoPolicy.REASON_TONE_MAP else reasons.remove(GpuVoPolicy.REASON_TONE_MAP)
    }

    fun applyVoTarget(player: MpvPlayer, currentCodec: String?, currentHwdec: String?) {
        if (userConfig.overrides("vo")) return
        val target = GpuVoPolicy.targetFor(reasons) ?: "mediacodec"
        if (target == activeVo) return
        val parked = GpuVoPolicy.needsParkedRebuild(currentCodec, currentHwdec, bigOceanAv1)
        val savedVid = if (parked) player.getString("vid") else null
        if (parked && savedVid != null && savedVid != "no") {
            player.setProperty("vid", "no")
        }
        try {
            player.setProperty("vo", target)
            activeVo = target
            applyCheapRenderTierIfNeeded(player, glVoActive = target == "gpu" || target == "gpu-next")
            log.i(TAG, "Switched video output to '$target' (reasons=$reasons)")
        } finally {
            if (parked && savedVid != null && savedVid != "no") {
                player.setProperty("vid", savedVid)
            }
        }
    }

    private fun applyCheapRenderTierIfNeeded(player: MpvPlayer, glVoActive: Boolean) {
        if (cheapRenderApplied || !GpuVoPolicy.needsCheapRenderTier(glVoActive, textureNorm16)) return
        GpuVoPolicy.CHEAP_RENDER_OPTIONS.forEach { (key, value) ->
            if (!userConfig.overrides(key)) {
                val current = runCatching { player.getString(key) }.getOrNull()
                if (current == null || GpuVoPolicy.isDefaultRenderOption(key, current)) {
                    player.setProperty(key, value)
                }
            }
        }
        cheapRenderApplied = true
        log.i(TAG, "Applied cheap GLES render tier (no GL_EXT_texture_norm16)")
    }

    fun surfaceHints(): SurfaceHints = SurfaceHints(sdr = !hdrOutput)

    private fun updateShaderReason() {
        if (userShaders.isNotEmpty() || ambientShader != null || userConfig.shaderPaths().isNotEmpty()) {
            reasons += GpuVoPolicy.REASON_SHADERS
        } else {
            reasons.remove(GpuVoPolicy.REASON_SHADERS)
        }
    }

    private companion object {
        const val TAG = "MpvVoController"
    }
}
