package app.flick.tv.ambilight

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import de.faserf.ambilight.DynamicBrightnessEngine
import de.faserf.ambilight.RoomPresets
import de.faserf.ambilight.SpatialFrameAnalyzer
import de.faserf.ambilight.SpatialLampSpec
import de.faserf.common.DirectPaletteBus
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.TuningConfig
import de.faserf.common.TuningConfigStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Spatial screen-to-HA Ambilight controller:
 * - Drives configured room lamps using `:core:ambilight-core` zones, distances, and dynamic brightness.
 * - Strictly enforces per-lamp min-brightness floors and night/sleep ceilings.
 * - Auto-turns on configured lamps when dark/evening (if enabled) and restores exact pre-session states.
 * - Coordinates with HA via `input_boolean.launcher_ambilight_active` and room Adaptive Lighting switch.
 */
class AmbilightController(
    private val context: Context,
    private val ecosystemStore: EcosystemConfigStore,
    private val tuningStore: TuningConfigStore,
    private val isLauncherForeground: () -> Boolean = { true },
    private val activeEyeCareOverlayArgb: () -> Int = { 0 },
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val haClient = HaLightClient(ecosystemStore)
    private val bleClient = GoveeH6199BleClient(appContext)
    private val musicSync = MusicPaletteSync(haClient)
    private val artworkResolver = MediaArtworkColorResolver(appContext)
    private val budget = BudgetGuard(appContext)
    private val brightnessEngine = DynamicBrightnessEngine()
    private val power = appContext.getSystemService(PowerManager::class.java)
    private val frameChannel = Channel<CapturedFrame>(capacity = Channel.CONFLATED)

    private val snapshots = ConcurrentHashMap<String, LightSnapshot>()
    private val activeLights = ConcurrentHashMap<String, Boolean>()
    private val lastSentRgb = ConcurrentHashMap<String, RgbColor>()
    private val lastSentBrightness = ConcurrentHashMap<String, Int>()
    private val lastSendMsByEntity = ConcurrentHashMap<String, Long>()
    private val smoothedRgbByEntity = ConcurrentHashMap<String, RgbColor>()

    @Volatile private var active = false
    @Volatile private var calibrating = false
    @Volatile private var mode = "off"
    @Volatile private var lastUpdateMs = 0L
    @Volatile private var blackSinceMs = 0L
    @Volatile private var backoffUntilMs = 0L
    @Volatile private var lastStateRefreshMs = 0L
    @Volatile private var lastEnvRefreshMs = 0L
    @Volatile private var lastCaptureLaunchMs = 0L
    @Volatile private var lastLampConfigSignature = ""
    @Volatile private var nightModeActive = false
    @Volatile private var lastError = ""
    private var workerJob: Job? = null
    private var directPaletteJob: Job? = null
    private var statePollJob: Job? = null
    private var calibrationJob: Job? = null
    private val lifecycleMutex = kotlinx.coroutines.sync.Mutex()

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    FaserfLogger.i("Ambilight", "Screen off -> restoring lights")
                    scope.launch { stopAndRestore("standby") }
                }
                Intent.ACTION_SCREEN_ON -> {
                    if (tuningStore.current.ambilightEnabled) scope.launch { startSync() }
                }
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            appContext.registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            appContext.registerReceiver(screenReceiver, filter)
        }
        AmbilightIpcBridge.installMainReceiver(appContext) { frame -> frameChannel.trySend(frame) }
        ScreenCaptureService.onFrame = { frame -> frameChannel.trySend(frame) }
        scope.launch {
            tuningStore.state.collectLatest { cfg ->
                ScreenCaptureService.targetFps = cfg.ambilightCaptureFps
                AmbilightIpcBridge.sendConfig(appContext, targetFps = cfg.ambilightCaptureFps)
                val sig = AmbilightDirectPaletteHandler.lampConfigSignature(cfg)
                if (cfg.ambilightEnabled && (power?.isInteractive != false)) {
                    if (!active && !calibrating) {
                        startSync()
                    } else if (active && !calibrating && sig != lastLampConfigSignature) {
                        FaserfLogger.i("Ambilight", "Lamp config changed — restarting sync")
                        stopAndRestore("config_changed")
                        startSync()
                    } else if (active && !calibrating) {
                        if (cfg.ambilightBleEnabled) bleClient.start(cfg) else bleClient.disconnect()
                    }
                } else if (active && !calibrating) {
                    stopAndRestore("disabled")
                }
            }
        }
    }

    private fun configuredLamps(cfg: TuningConfig): List<SpatialLampSpec> =
        AmbilightDirectPaletteHandler.resolveConfiguredLamps(cfg)

    private fun ensureScreenCaptureRunning() {
        val isPhone = de.faserf.common.DeviceModeHelper.isPhoneMode(appContext, ecosystemStore.current.formFactorOverride)
        val now = SystemClock.elapsedRealtime()
        if (isPhone || !active || calibrating || activeLights.isEmpty() || AmbilightIpcBridge.remoteRunning || ScreenCaptureService.running ||
            AmbilightDirectPaletteHandler.shouldApplyDirectPalette(DirectPaletteBus.state.value, isLauncherForeground()) || now - lastCaptureLaunchMs < CAPTURE_LAUNCH_COOLDOWN_MS) return
        lastCaptureLaunchMs = now
        CapturePermissionActivity.launch(appContext)
    }

    private fun resolveAdaptiveLightingSwitch(cfg: TuningConfig, lamp: SpatialLampSpec? = null): String =
        cfg.ambilightAdaptiveLightingSwitch.ifBlank {
            lamp?.adaptiveLightingSwitch?.takeIf { it.isNotBlank() }
                ?: RoomPresets.defaultAdaptiveLightingSwitch(cfg.ambilightRoomProfile)
        }

    private suspend fun startSync() = lifecycleMutex.withLock { startSyncLocked() }

    private suspend fun startSyncLocked() {
        val cfg = tuningStore.current
        if (!cfg.ambilightEnabled || active) return
        active = true
        try {
            lastLampConfigSignature = AmbilightDirectPaletteHandler.lampConfigSignature(cfg)
            mode = "starting"
            lastError = ""
            snapshots.clear(); activeLights.clear(); lastSentRgb.clear(); lastSentBrightness.clear()
            lastSendMsByEntity.clear(); smoothedRgbByEntity.clear(); brightnessEngine.reset()
            blackSinceMs = 0L; val now = SystemClock.elapsedRealtime()
            lastStateRefreshMs = now; lastEnvRefreshMs = now

            val lamps = configuredLamps(cfg)
            val darkOutside = haClient.isDarkOutside()
            val manualOffLights = haClient.getManualOffLights()
            nightModeActive = haClient.isSleepModeActive()
            haClient.setInputBoolean(HA_AMBI_HELPER, turnOn = true)

            for (lamp in lamps) {
                haClient.getState(lamp.entityId, quiet404 = true)?.let { snap ->
                    snapshots[lamp.entityId] = snap
                    if (snap.isOn) {
                        activeLights[lamp.entityId] = true
                    } else if (cfg.ambilightAutoTurnOnDark && darkOutside && lamp.entityId.lowercase() !in manualOffLights) {
                        val startBri = maxOf(lamp.minBrightnessPct, cfg.ambilightMinBrightness).coerceIn(1, 100)
                        val ok = haClient.setColor(listOf(lamp.entityId), AmbilightDirectPaletteHandler.WARM_START_RGB, 2.0, startBri)
                        if (ok) { activeLights[lamp.entityId] = true; lastSentBrightness[lamp.entityId] = startBri }
                    } else if (lamp.entityId.lowercase() in manualOffLights) {
                        FaserfLogger.i("Ambilight", "Respecting manual-OFF lock for ${lamp.entityId}")
                    }
                }
            }

            val activeIds = activeLights.keys.toList()
            if (activeIds.isEmpty()) mode = "waiting_lights_on" else {
                mode = "capturing"; pauseAdaptiveLighting(cfg, lamps, activeIds, manualControl = true)
            }
            ensureScreenCaptureRunning()
            if (cfg.ambilightBleEnabled) bleClient.start(cfg)
            workerJob?.cancel(); workerJob = scope.launch { processLoop() }
            directPaletteJob?.cancel(); directPaletteJob = scope.launch { collectDirectPalettes() }
            statePollJob?.cancel(); statePollJob = scope.launch {
                while (active) {
                    delay(STATE_REFRESH_INTERVAL_MS)
                    if (!active || calibrating) continue
                    val pollNow = SystemClock.elapsedRealtime()
                    val curCfg = tuningStore.current
                    refreshEnvIfDue(pollNow)
                    refreshTrackedStatesIfDue(pollNow, curCfg, configuredLamps(curCfg))
                    ensureScreenCaptureRunning()
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            active = false; mode = "off"; throw e
        }
    }

    private suspend fun collectDirectPalettes() {
        DirectPaletteBus.state.collectLatest { palette ->
            if (!active || calibrating) return@collectLatest
            if (!AmbilightDirectPaletteHandler.shouldApplyDirectPalette(palette, isLauncherForeground())) {
                ScreenCaptureService.paused = false
                AmbilightIpcBridge.sendConfig(appContext, paused = false)
                ensureScreenCaptureRunning()
                return@collectLatest
            }
            ScreenCaptureService.paused = true
            ScreenCaptureService.slowPollMode = false
            AmbilightIpcBridge.sendConfig(appContext, paused = true, slowPollMode = false)
            mode = "direct_${palette!!.source}"
            val cfg = tuningStore.current
            if (!cfg.ambilightEnabled) return@collectLatest
            if (cfg.ambilightBleEnabled) {
                bleClient.onDirectPalette(palette!!, cfg, AmbilightProfile.resolve(cfg), nightModeActive)
            }
            val haLights = activeLights.filterKeys { !bleClient.isOverridingEntity(it, cfg) }
            if (haLights.isEmpty()) return@collectLatest
            AmbilightDirectPaletteHandler.pushDirectPalette(
                palette, cfg, configuredLamps(cfg), haLights, lastSentRgb, lastSentBrightness,
                lastSendMsByEntity, nightModeActive, budget, haClient, SystemClock.elapsedRealtime(),
                onSuccess = { ts -> lastUpdateMs = ts },
                onFailure = { handleHaFailure() },
            )
        }
    }

    private suspend fun pauseAdaptiveLighting(cfg: TuningConfig, lamps: List<SpatialLampSpec>, entityIds: List<String>, manualControl: Boolean) {
        for ((sw, ids) in entityIds.groupBy { id -> resolveAdaptiveLightingSwitch(cfg, lamps.firstOrNull { it.entityId.equals(id, ignoreCase = true) }) }) {
            if (sw.isNotBlank() && ids.isNotEmpty()) haClient.setAdaptiveLightingManualControl(sw, ids, manualControl)
        }
    }

    private suspend fun processLoop() {
        for (frame in frameChannel) {
            if (!active || calibrating) continue
            val now = SystemClock.elapsedRealtime()
            if (now < backoffUntilMs) continue
            val cfg = tuningStore.current
            if (!cfg.ambilightEnabled) continue

            val lamps = configuredLamps(cfg)
            refreshEnvIfDue(now)
            refreshTrackedStatesIfDue(now, cfg, lamps)
            if (activeLights.isEmpty()) {
                mode = "waiting_lights_on"
                continue
            }

            val profile = AmbilightProfile.resolve(cfg)
            val cleanPixels = ColorMath.stripOverlayTint(frame.pixels, activeEyeCareOverlayArgb())
            val analysis = SpatialFrameAnalyzer.analyze(cleanPixels, frame.width, frame.height)
            if (analysis.isBlackFrame) {
                if (blackSinceMs == 0L) blackSinceMs = now
                if (now - blackSinceMs >= 2_000L) {
                    ScreenCaptureService.slowPollMode = true
                    AmbilightIpcBridge.sendConfig(appContext, slowPollMode = true)
                    val artPalette = artworkResolver.resolvePalette()
                    if (artPalette != null) {
                        mode = "artwork_fallback"
                        pushArtworkFallback(cfg, lamps, profile, artPalette, now, isDrmFallback = false)
                    } else {
                        mode = "drm_bias_fallback"
                        pushArtworkFallback(cfg, lamps, profile, ArtworkPalette.uniform(AmbilightDirectPaletteHandler.WARM_DRM_BIAS_RGB), now, isDrmFallback = true)
                    }
                } else if (cfg.ambilightBleEnabled) bleClient.onBlackFrame(cfg, nightModeActive)
                continue
            }
            if (cfg.ambilightBleEnabled) bleClient.onFrame(if (cleanPixels === frame.pixels) frame else frame.copy(pixels = cleanPixels), cfg, profile, nightModeActive)
            blackSinceMs = 0L
            ScreenCaptureService.slowPollMode = false
            AmbilightIpcBridge.sendConfig(appContext, slowPollMode = false)
            mode = "capturing"

            val targets = SpatialFrameAnalyzer.resolveTargets(
                analysis, lamps, brightnessEngine, cfg.ambilightDynamicBrightness, nightModeActive,
                cfg.ambilightNightMaxBrightness, profile.saturationBoost, cfg.ambilightWarmthBias, profile.smoothing,
            )

            for (target in targets) {
                val id = target.spec.entityId
                if (activeLights[id] != true || bleClient.isOverridingEntity(id, cfg)) continue
                val zp = profile.forZone(target.spec.zone)
                val lastMs = lastSendMsByEntity[id] ?: 0L
                if (now - lastMs < zp.intervalMs) continue

                val rawRgb = RgbColor(target.rgb.r, target.rgb.g, target.rgb.b)
                val smoothFactor = (zp.smoothing + target.spec.distance.smoothingBonus).coerceIn(0f, 0.95f)
                val smoothed = smoothedRgbByEntity[id]?.let { ColorMath.ema(it, rawRgb, smoothFactor) } ?: rawRgb
                smoothedRgbByEntity[id] = smoothed

                val prevRgb = lastSentRgb[id]
                val prevBri = lastSentBrightness[id]
                val colorChanged = prevRgb == null || ColorMath.deltaE76(prevRgb, smoothed) >= zp.deltaE
                val briChanged = cfg.ambilightDynamicBrightness && target.spec.dynamicBrightness &&
                    brightnessEngine.shouldSend(prevBri, target.brightnessPct)

                if ((colorChanged || briChanged) && budget.canConsume(cfg.ambilightDailyBudget, 1)) {
                    val minBri = maxOf(target.spec.minBrightnessPct, cfg.ambilightMinBrightness).coerceIn(1, 100)
                    val rawBri = if (cfg.ambilightDynamicBrightness || prevBri == null) {
                        target.brightnessPct.coerceAtLeast(minBri)
                    } else null
                    val sendBri = rawBri?.let { if (de.faserf.hamqtt.dnd.CevlonDndCoordinator.isActiveForDevice()) (it * 0.55f).toInt().coerceAtLeast(minBri) else it }
                    val ok = haClient.setColor(listOf(id), smoothed, zp.transitionSeconds, sendBri)
                    if (ok) {
                        lastSentRgb[id] = smoothed
                        if (sendBri != null) lastSentBrightness[id] = sendBri
                        lastSendMsByEntity[id] = now
                        lastUpdateMs = System.currentTimeMillis()
                        budget.record(1)
                    } else {
                        handleHaFailure()
                        break
                    }
                }
            }
        }
    }

    private suspend fun pushArtworkFallback(cfg: TuningConfig, lamps: List<SpatialLampSpec>, profile: ResolvedAmbilightProfile, artPalette: ArtworkPalette, now: Long, isDrmFallback: Boolean) {
        if (cfg.ambilightBleEnabled) bleClient.onAmbientFallbackPalette(artPalette, cfg, nightModeActive, isDrmFallback)
        val haLights = activeLights.filterKeys { !bleClient.isOverridingEntity(it, cfg) }
        if (haLights.isEmpty()) return
        AmbilightDirectPaletteHandler.pushArtworkFallback(cfg, lamps, profile, artPalette, haLights, lastSentRgb, lastSentBrightness, lastSendMsByEntity, haClient, now, { lastUpdateMs = it }, { handleHaFailure() }, isDrmFallback)
    }

    private suspend fun refreshEnvIfDue(now: Long) {
        if (now - lastEnvRefreshMs < ENV_REFRESH_INTERVAL_MS) return
        lastEnvRefreshMs = now
        nightModeActive = haClient.isSleepModeActive()
    }

    private suspend fun refreshTrackedStatesIfDue(now: Long, cfg: TuningConfig, lamps: List<SpatialLampSpec>) {
        if (now - lastStateRefreshMs < STATE_REFRESH_INTERVAL_MS) return
        lastStateRefreshMs = now
        val newlyOn = mutableListOf<String>()
        for (lamp in lamps) {
            val id = lamp.entityId
            val live = haClient.getState(id, quiet404 = true) ?: continue
            val wasActive = activeLights[id] == true
            if (wasActive && !live.isOn) {
                activeLights.remove(id); snapshots.remove(id)
                lastSentRgb.remove(id)
                lastSentBrightness.remove(id)
                smoothedRgbByEntity.remove(id)
                brightnessEngine.resetEntity(id)
                FaserfLogger.i("Ambilight", "Light $id turned OFF externally — leaving OFF and dropping snapshot")
            } else if (!wasActive && live.isOn) {
                snapshots.putIfAbsent(id, live)
                activeLights[id] = true
                newlyOn.add(id)
                FaserfLogger.i("Ambilight", "Light $id turned ON mid-session — adopted into Ambilight")
            }
        }
        if (newlyOn.isNotEmpty()) pauseAdaptiveLighting(cfg, lamps, newlyOn, manualControl = true)
        if (activeLights.isNotEmpty()) ensureScreenCaptureRunning()
    }

    private fun handleHaFailure() {
        lastError = haClient.lastError
        backoffUntilMs = SystemClock.elapsedRealtime() + 6_000L
    }

    fun setMusicPalette(dominant: Int, vibrant: Int) {
        if (calibrating || SystemClock.elapsedRealtime() < backoffUntilMs) return
        val videoBusy = active && ScreenCaptureService.running && !ScreenCaptureService.paused &&
            !isLauncherForeground() && !mode.startsWith("direct_") &&
            mode != "artwork_fallback" && mode != "drm_bias_fallback"
        if (videoBusy) return
        val cfg = tuningStore.current
        if (!cfg.ambilightEnabled) return
        if (cfg.ambilightBleEnabled) {
            bleClient.onMusicPalette(dominant, vibrant, cfg, nightModeActive)
            mode = "cover_music"
            lastUpdateMs = System.currentTimeMillis()
        }
        scope.launch {
            musicSync.push(dominant, vibrant, cfg) {
                calibrating || (active && ScreenCaptureService.running && !ScreenCaptureService.paused && !isLauncherForeground())
            }?.let { ts -> lastUpdateMs = ts; mode = "cover_music" }
        }
    }

    /** Emit a short transient reactive light cue (e.g., NexScore win, turn switch, Darts bust) and restore. */
    fun triggerTransientCue(colorArgb: Int, durationMs: Long = 1_500L, enabled: Boolean = true) {
        if (!enabled || calibrating || SystemClock.elapsedRealtime() < backoffUntilMs) return
        val cfg = tuningStore.current
        if (!cfg.ambilightEnabled) return
        val lamps = configuredLamps(cfg)
        if (lamps.isEmpty()) return
        val rgb = RgbColor((colorArgb shr 16) and 0xFF, (colorArgb shr 8) and 0xFF, colorArgb and 0xFF)
        scope.launch {
            val saved = lamps.mapNotNull { haClient.getState(it.entityId, quiet404 = true) }
            val ids = lamps.map { it.entityId }
            haClient.setColor(ids, rgb, brightnessPct = lamps.maxOf { it.maxBrightnessPct.coerceAtLeast(35) })
            delay(durationMs.coerceIn(300L, 4_000L))
            saved.forEach { haClient.restore(it) }
            lastUpdateMs = System.currentTimeMillis()
        }
    }

    fun restoreAndPause() {
        scope.launch {
            stopAndRestore("manual_restore")
            tuningStore.update { it.copy(ambilightEnabled = false) }
        }
    }

    private suspend fun stopAndRestore(reason: String) = lifecycleMutex.withLock { stopAndRestoreLocked(reason) }

    private suspend fun stopAndRestoreLocked(reason: String) {
        active = false
        lastCaptureLaunchMs = 0L
        workerJob?.cancel(); workerJob = null
        directPaletteJob?.cancel(); directPaletteJob = null
        statePollJob?.cancel(); statePollJob = null
        ScreenCaptureService.paused = false
        ScreenCaptureService.slowPollMode = false
        AmbilightIpcBridge.sendConfig(appContext, paused = false, slowPollMode = false)
        ScreenCaptureService.stop(appContext)
        bleClient.disconnect()
        mode = "restoring"
        val cfg = tuningStore.current
        val lamps = configuredLamps(cfg)
        val toRestore = snapshots.values.toList()
        haClient.restoreSnapshots(toRestore, reason)
        pauseAdaptiveLighting(cfg, lamps, toRestore.map { it.entityId }, manualControl = false)
        haClient.setInputBoolean(HA_AMBI_HELPER, turnOn = false)
        snapshots.clear(); activeLights.clear(); lastSentRgb.clear(); lastSentBrightness.clear()
        lastSendMsByEntity.clear(); smoothedRgbByEntity.clear(); brightnessEngine.reset()
        mode = "off"
        FaserfLogger.i("Ambilight", "Stopped & restored ${toRestore.size} light snapshots ($reason)")
    }

    fun startCalibration() {
        if (calibrating) return
        calibrating = true
        calibrationJob?.cancel()
        calibrationJob = scope.launch {
            try {
                mode = "calibrating"
                val calCfg = tuningStore.current
                val haLamps = configuredLamps(calCfg).filter { !bleClient.isOverridingEntity(it.entityId, calCfg) }
                if (haLamps.isNotEmpty()) AmbilightDirectPaletteHandler.runCalibration(haLamps, haClient)
                if (bleClient.isConnected) bleClient.runBleCalibration()
            } finally {
                calibrating = false
                if (!active) mode = "off"
            }
        }
    }

    fun status(): JSONObject {
        val cfg = tuningStore.current
        val profile = AmbilightProfile.resolve(cfg)
        val controller = when {
            calibrating -> "Calibration"
            active -> "Ambilight (${profile.label} · ${cfg.ambilightRoomProfile})"
            mode == "cover_music" -> "Cover Art (Calm)"
            else -> "Idle / HA Controlled"
        }
        return JSONObject()
            .put("ok", true).put("enabled", cfg.ambilightEnabled).put("room_profile", cfg.ambilightRoomProfile)
            .put("dynamic_brightness", cfg.ambilightDynamicBrightness).put("night_max_brightness", cfg.ambilightNightMaxBrightness)
            .put("min_brightness", cfg.ambilightMinBrightness)
            .put("night_mode_active", nightModeActive).put("profile", profile.id).put("controller", controller)
            .put("running", (AmbilightIpcBridge.remoteRunning || ScreenCaptureService.running) && active)
            .put("calibrating", calibrating).put("mode", mode).put("budget_used", budget.used())
            .put("budget_remaining", budget.remaining(cfg.ambilightDailyBudget)).put("budget_daily", cfg.ambilightDailyBudget)
            .put("active_lights", activeLights.size).put("last_update_ms", lastUpdateMs).put("last_error", lastError.ifBlank { haClient.lastError })
            .put("ble_enabled", cfg.ambilightBleEnabled).put("ble_connected", bleClient.isConnected).put("ble_last_error", bleClient.lastError)
            .put("ble_sides", cfg.ambilightBleSides).put("ble_mac", bleClient.connectedMac)
            .put("ble_protocol_gen", bleClient.protocolGen).put("ble_writes_ok", bleClient.writesOk)
            .put("ble_writes_failed", bleClient.writesFailed).put("ble_notify_rx", bleClient.notifyRxCount)
    }

    companion object {
        internal const val STATE_REFRESH_INTERVAL_MS = 10_000L
        private const val CAPTURE_LAUNCH_COOLDOWN_MS = 15_000L
        private const val ENV_REFRESH_INTERVAL_MS = 60_000L
        const val HA_AMBI_HELPER = "input_boolean.launcher_ambilight_active"
    }
}
