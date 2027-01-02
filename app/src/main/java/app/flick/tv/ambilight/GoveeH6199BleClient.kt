// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ambilight

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import de.faserf.common.FaserfLogger
import de.faserf.common.TuningConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.abs

/**
 * Direct local BLE GATT client for Govee DreamView T1 (H6199) 15-zone Ambilight control.
 * Supports 3-sided/4-sided 15-segment mapping, hardware gradient interpolation, per-zone
 * dynamic brightness lists, black-frame dimming, calibration sweep, and automatic HA fallback.
 */
class GoveeH6199BleClient(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeChannel = Channel<ByteArray>(capacity = 48)

    private var writerJob: Job? = null
    private var keepAliveJob: Job? = null
    private var scanJob: Job? = null
    private var calibrationJob: Job? = null
    private var gatt: BluetoothGatt? = null
    private var controlChar: BluetoothGattCharacteristic? = null
    private var scanCallback: ScanCallback? = null

    private val lastSent = arrayOfNulls<RgbColor>(GoveeH6199Protocol.ZONE_COUNT)
    private val smoothed = arrayOfNulls<RgbColor>(GoveeH6199Protocol.ZONE_COUNT)
    private val smoothedBri = FloatArray(GoveeH6199Protocol.ZONE_COUNT) { -1f }
    private val lastSentBri = IntArray(GoveeH6199Protocol.ZONE_COUNT) { -1 }

    @Volatile var isConnected: Boolean = false
        private set
    @Volatile var connectedMac: String = ""
        private set
    @Volatile var lastError: String = ""
        private set

    @Volatile private var active = false
    @Volatile private var calibrating = false
    @Volatile private var playedConnectAnim = false
    @Volatile private var currentMinBri = 40
    @Volatile private var gradientEnabled = true
    @Volatile private var targetMac = ""
    @Volatile private var lastFramePushMs = 0L
    @Volatile private var lastFallbackPushMs = 0L
    @Volatile private var lastBriSendMs = 0L
    @Volatile private var lastWriteMs = 0L
    @Volatile private var reconnectAttempts = 0
    @Volatile private var nextConnectAllowedMs = 0L

    fun start(cfg: TuningConfig) {
        if (!cfg.ambilightBleEnabled) return
        if (!active) playedConnectAnim = false
        active = true; currentMinBri = cfg.ambilightMinBrightness.coerceIn(1, 100)
        targetMac = cfg.ambilightBleMac.trim()
        val prevGrad = gradientEnabled; gradientEnabled = cfg.ambilightBleGradient
        lastError = ""; startWorkersIfNeeded()
        if (isConnected && prevGrad != gradientEnabled) writeChannel.trySend(GoveeH6199Protocol.gradientFrame(gradientEnabled))
        if (!isConnected) ensureConnected()
    }

    fun disconnect() {
        active = false; calibrating = false; playedConnectAnim = false
        calibrationJob?.cancel(); calibrationJob = null
        scanJob?.cancel(); scanJob = null
        keepAliveJob?.cancel(); keepAliveJob = null
        writerJob?.cancel(); writerJob = null
        stopScan(); closeGatt(); resetColorCaches(); reconnectAttempts = 0
    }

    fun isOverridingEntity(entityId: String, cfg: TuningConfig): Boolean =
        cfg.ambilightBleEnabled &&
            isConnected &&
            cfg.ambilightBleEntityOverride.isNotBlank() &&
            cfg.ambilightBleEntityOverride.equals(entityId, ignoreCase = true)

    private fun effectiveMinBri(cfg: TuningConfig, localMin: Int = 10): Int =
        maxOf(localMin, cfg.ambilightMinBrightness).coerceIn(1, 100)

    /** Keeps all 15 zones lit at the configured minimum floor during short black frames. */
    fun onBlackFrame(cfg: TuningConfig, nightModeActive: Boolean = false, minBrightnessPct: Int = 10) {
        if (!active || calibrating || !cfg.ambilightBleEnabled) return
        val now = SystemClock.elapsedRealtime()
        if (!isConnected) { if (now >= nextConnectAllowedMs) ensureConnected(); return }
        val baseMin = effectiveMinBri(cfg, minBrightnessPct)
        val floor = if (nightModeActive) minOf(baseMin, cfg.ambilightNightMaxBrightness.coerceIn(1, 100)) else baseMin
        pushUniformBrightnessIfDue(floor, now)
    }

    fun onFrame(
        frame: CapturedFrame,
        cfg: TuningConfig,
        profile: ResolvedAmbilightProfile,
        nightModeActive: Boolean = false,
        minBrightnessPct: Int = 10,
        maxBrightnessPct: Int = 95,
    ) {
        if (!active || calibrating || !cfg.ambilightBleEnabled) return
        val now = SystemClock.elapsedRealtime()
        if (!isConnected) {
            if (now >= nextConnectAllowedMs) ensureConnected()
            return
        }
        val minInterval = cfg.ambilightBleMinIntervalMs.coerceIn(80, 2_000)
        if (now - lastFramePushMs < minInterval) return
        lastFramePushMs = now

        if (gradientEnabled != cfg.ambilightBleGradient) {
            gradientEnabled = cfg.ambilightBleGradient
            writeChannel.trySend(GoveeH6199Protocol.gradientFrame(gradientEnabled))
        }

        val layout = GoveeH6199Protocol.layoutForSides(cfg.ambilightBleSides, cfg.ambilightLayout)
        val analysis = FrameAnalyzer.analyze(
            pixels = frame.pixels,
            width = frame.width,
            height = frame.height,
            layout = layout,
            expectedSegments = GoveeH6199Protocol.ZONE_COUNT,
        )
        val minBri = effectiveMinBri(cfg, minBrightnessPct)
        if (analysis.isBlackFrame) {
            onBlackFrame(cfg, nightModeActive, minBri)
            return
        }

        val zonePacing = profile.forZone(de.faserf.ambilight.LampZone.BEHIND_TV)
        val targets = analysis.segmentColors.mapIndexed { idx, raw ->
            val cal = ColorMath.applyWarmWhiteBalance(ColorMath.boostSaturation(raw, profile.saturationBoost), cfg.ambilightWarmthBias)
            val sm = smoothed[idx]?.let { ColorMath.ema(it, cal, zonePacing.smoothing.coerceAtMost(0.35f)) } ?: cal
            smoothed[idx] = sm; sm
        }
        val planned = GoveeH6199Protocol.planSegmentFrames(targets, lastSent.toList(), zonePacing.deltaE.coerceAtMost(8f), cfg.ambilightMergeDeltaE.coerceAtLeast(4f))
        for (pkt in planned) if (writeChannel.trySend(pkt.bytes).isSuccess) pkt.zones.forEach { z -> lastSent[z] = pkt.color }

        if (cfg.ambilightBlePerZoneBrightness && now - lastBriSendMs >= BRIGHTNESS_MIN_INTERVAL_MS) {
            val rawPercents = GoveeH6199Protocol.computeZoneBrightnessPercents(analysis.segmentLumas, minBri, maxBrightnessPct, nightModeActive, cfg.ambilightNightMaxBrightness)
            val smoothedPercents = List(GoveeH6199Protocol.ZONE_COUNT) { i ->
                val prev = smoothedBri[i]
                val next = if (prev < 0f) rawPercents[i].toFloat() else prev * 0.30f + rawPercents[i] * 0.70f
                smoothedBri[i] = next; next.toInt().coerceIn(1, 100)
            }
            val changed = smoothedPercents.indices.any { lastSentBri[it] < 0 || abs(smoothedPercents[it] - lastSentBri[it]) >= 4 }
            if (changed && writeChannel.trySend(GoveeH6199Protocol.zoneBrightnessListFrame(smoothedPercents)).isSuccess) {
                lastBriSendMs = now; smoothedPercents.forEachIndexed { i, v -> lastSentBri[i] = v }
            }
        }
    }

    /** Sends a 15-zone spatial gradient from a direct palette (screensaver, launcher idle, music). */
    fun onDirectPalette(
        palette: de.faserf.common.DirectAmbilightPalette,
        cfg: TuningConfig,
        profile: ResolvedAmbilightProfile,
        nightModeActive: Boolean = false,
    ) {
        if (!active || calibrating || !cfg.ambilightBleEnabled) return
        val now = SystemClock.elapsedRealtime()
        if (!isConnected) { if (now >= nextConnectAllowedMs) ensureConnected(); return }
        if (now - lastFramePushMs < cfg.ambilightBleMinIntervalMs.coerceIn(80, 2_000)) return
        lastFramePushMs = now
        val layout = GoveeH6199Protocol.layoutForSides(cfg.ambilightBleSides, cfg.ambilightLayout)
        val raw = GoveeH6199Protocol.paletteTo15Zones(
            layout,
            AmbilightDirectPaletteHandler.unpackRgb(palette.leftRgb),
            AmbilightDirectPaletteHandler.unpackRgb(palette.topRgb),
            AmbilightDirectPaletteHandler.unpackRgb(palette.rightRgb),
            AmbilightDirectPaletteHandler.unpackRgb(palette.dominantRgb),
        )
        pushCalibratedZones(raw, cfg, profile.saturationBoost, 0.45f, 8f, now)
        val rawMax = if (nightModeActive) minOf(95, cfg.ambilightNightMaxBrightness.coerceIn(10, 100)) else 95
        val minBri = effectiveMinBri(cfg)
        val bri = (rawMax * palette.brightnessScale.coerceIn(0.15f, 1.15f)).toInt().coerceIn(minBri, maxOf(minBri, rawMax))
        pushUniformBrightnessIfDue(bri, now)
    }

    /** Sends a smooth 15-zone music palette across left/right (dominant), top (vibrant), bottom (blend). */
    fun onMusicPalette(dominantArgb: Int, vibrantArgb: Int, cfg: TuningConfig, nightModeActive: Boolean = false) {
        if (!active || calibrating || !cfg.ambilightBleEnabled) return
        val now = SystemClock.elapsedRealtime()
        if (!isConnected) { if (now >= nextConnectAllowedMs) ensureConnected(); return }
        if (now - lastFramePushMs < cfg.ambilightBleMinIntervalMs.coerceIn(120, 2_000)) return
        lastFramePushMs = now
        val dom = AmbilightDirectPaletteHandler.unpackRgb(dominantArgb)
        val vib = AmbilightDirectPaletteHandler.unpackRgb(vibrantArgb)
        val bottom = ColorMath.average(listOf(dom, vib))
        val layout = GoveeH6199Protocol.layoutForSides(cfg.ambilightBleSides, cfg.ambilightLayout)
        pushCalibratedZones(GoveeH6199Protocol.paletteTo15Zones(layout, dom, vib, dom, bottom), cfg, 1.10f, 0.55f, 8f, now)
        val bri = maxOf(if (nightModeActive) cfg.ambilightNightMaxBrightness.coerceIn(15, 45) else 65, effectiveMinBri(cfg))
        pushUniformBrightnessIfDue(bri, now)
    }

    /** Sets all 15 zones to a calm warm-blended glow during DRM/HWC black frames. */
    fun onAmbientFallbackColor(color: RgbColor, cfg: TuningConfig, nightModeActive: Boolean = false) {
        if (!active || calibrating || !cfg.ambilightBleEnabled) return
        val now = SystemClock.elapsedRealtime()
        if (!isConnected) { if (now >= nextConnectAllowedMs) ensureConnected(); return }
        if (now - lastFallbackPushMs < 1_000L) return
        lastFallbackPushMs = now
        if (lastSentBri.all { it <= 0 }) writeChannel.trySend(GoveeH6199Protocol.powerFrame(true))
        val blended = ColorMath.ema(AmbilightDirectPaletteHandler.WARM_DRM_BIAS_RGB, color, 0.45f)
        pushCalibratedZones(List(GoveeH6199Protocol.ZONE_COUNT) { blended }, cfg, 1.0f, 0.55f, 8f, now)
        pushUniformBrightnessIfDue(maxOf(if (nightModeActive) 20 else 35, effectiveMinBri(cfg)), now)
    }

    private fun pushCalibratedZones(raw: List<RgbColor>, cfg: TuningConfig, sat: Float, smooth: Float, deltaE: Float, now: Long) {
        if (gradientEnabled != cfg.ambilightBleGradient) {
            gradientEnabled = cfg.ambilightBleGradient
            writeChannel.trySend(GoveeH6199Protocol.gradientFrame(gradientEnabled))
        }
        val targets = raw.mapIndexed { idx, c ->
            val cal = ColorMath.applyWarmWhiteBalance(ColorMath.boostSaturation(c, sat), cfg.ambilightWarmthBias)
            val sm = smoothed[idx]?.let { ColorMath.ema(it, cal, smooth) } ?: cal
            smoothed[idx] = sm; sm
        }
        for (pkt in GoveeH6199Protocol.planSegmentFrames(targets, lastSent.toList(), deltaE, cfg.ambilightMergeDeltaE.coerceAtLeast(4f))) {
            if (writeChannel.trySend(pkt.bytes).isSuccess) pkt.zones.forEach { z -> lastSent[z] = pkt.color }
        }
    }

    private fun pushUniformBrightnessIfDue(bri: Int, now: Long) {
        if (now - lastBriSendMs < BRIGHTNESS_MIN_INTERVAL_MS) return
        val clamped = bri.coerceIn(1, 100)
        if (lastSentBri.none { abs(it - clamped) >= 4 }) return
        val list = List(GoveeH6199Protocol.ZONE_COUNT) { clamped }
        if (writeChannel.trySend(GoveeH6199Protocol.zoneBrightnessListFrame(list)).isSuccess) {
            lastBriSendMs = now; list.forEachIndexed { i, v -> lastSentBri[i] = v; smoothedBri[i] = v.toFloat() }
        }
    }

    /** Smooth ~1.4s Cyan -> Warm Gold startup wave confirming Cevlon connected to the H6199 strip. */
    private fun playConnectAnimation() {
        if (!isConnected || calibrating) return
        calibrating = true; calibrationJob?.cancel()
        calibrationJob = scope.launch {
            try {
                writeChannel.trySend(GoveeH6199Protocol.gradientFrame(true))
                var prev: List<RgbColor?> = List(GoveeH6199Protocol.ZONE_COUNT) { null }
                for (step in 0 until 12) {
                    val (colors, bris) = GoveeH6199Protocol.buildConnectWaveStep(step, 12, currentMinBri)
                    writeChannel.trySend(GoveeH6199Protocol.zoneBrightnessListFrame(bris))
                    for (pkt in GoveeH6199Protocol.planSegmentFrames(colors, prev, 4f, 10f)) writeChannel.trySend(pkt.bytes)
                    prev = colors; delay(115L)
                }
            } finally {
                if (!gradientEnabled) writeChannel.trySend(GoveeH6199Protocol.gradientFrame(false))
                resetColorCaches(); calibrating = false
            }
        }
    }

    /** Cycles zones 0..14 through R/G/B to verify 3-sided or 4-sided corner/direction alignment. */
    fun runBleCalibration() {
        if (!isConnected || calibrating) return
        calibrating = true
        calibrationJob?.cancel()
        calibrationJob = scope.launch {
            try {
                val palette = listOf(RgbColor(255, 0, 0), RgbColor(0, 255, 0), RgbColor(0, 100, 255))
                writeChannel.trySend(GoveeH6199Protocol.zoneBrightnessFrame(100))
                for (z in 0 until GoveeH6199Protocol.ZONE_COUNT) {
                    writeChannel.trySend(GoveeH6199Protocol.zoneColorFrame(RgbColor(15, 15, 15)))
                    writeChannel.trySend(GoveeH6199Protocol.zoneColorFrame(palette[z % palette.size], listOf(z)))
                    delay(450L)
                }
            } finally {
                writeChannel.trySend(GoveeH6199Protocol.zoneColorFrame(AmbilightDirectPaletteHandler.WARM_START_RGB))
                writeChannel.trySend(GoveeH6199Protocol.zoneBrightnessFrame(40))
                resetColorCaches()
                calibrating = false
            }
        }
    }

    private fun startWorkersIfNeeded() {
        if (writerJob?.isActive != true) {
            writerJob = scope.launch {
                for (bytes in writeChannel) {
                    if (!active) continue
                    val ok = writeGattBytes(bytes)
                    if (ok) lastWriteMs = SystemClock.elapsedRealtime()
                    delay(WRITE_SPACING_MS)
                }
            }
        }
        if (keepAliveJob?.isActive != true) {
            keepAliveJob = scope.launch {
                while (active) {
                    delay(KEEP_ALIVE_INTERVAL_MS)
                    if (active && isConnected && SystemClock.elapsedRealtime() - lastWriteMs >= KEEP_ALIVE_INTERVAL_MS) {
                        writeChannel.trySend(GoveeH6199Protocol.keepAliveFrame())
                    }
                }
            }
        }
    }

    private fun hasBlePermissions(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        hasPerm(Manifest.permission.BLUETOOTH_CONNECT) && hasPerm(Manifest.permission.BLUETOOTH_SCAN)
    } else hasPerm(Manifest.permission.BLUETOOTH) && hasPerm(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun hasPerm(permission: String): Boolean =
        ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun ensureConnected() {
        if (!active || gatt != null || scanCallback != null) return
        if (!hasBlePermissions()) {
            lastError = "Missing Bluetooth permissions"
            scheduleBackoff()
            return
        }
        val adapter = appContext.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            lastError = "Bluetooth disabled or unavailable"
            scheduleBackoff()
            return
        }
        if (targetMac.isNotBlank()) {
            runCatching { adapter.getRemoteDevice(targetMac.uppercase()) }
                .onSuccess { connectToDevice(it) }
                .onFailure {
                    lastError = "Invalid BLE MAC: ${it.message}"
                    scheduleBackoff()
                }
            return
        }
        startAutoScan(adapter)
    }

    @SuppressLint("MissingPermission")
    private fun startAutoScan(adapter: BluetoothAdapter) {
        val scanner = adapter.bluetoothLeScanner ?: run {
            lastError = "BLE scanner unavailable"
            scheduleBackoff()
            return
        }
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                val name = dev.name ?: result.scanRecord?.deviceName
                if (GoveeH6199Protocol.isSupportedDeviceName(name)) {
                    stopScan()
                    connectToDevice(dev)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                lastError = "BLE scan failed ($errorCode)"
                stopScan()
                scheduleBackoff()
            }
        }
        scanCallback = cb
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        runCatching { scanner.startScan(null, settings, cb) }
            .onFailure {
                lastError = "BLE scan start failed: ${it.message}"
                scanCallback = null
                scheduleBackoff()
                return
            }
        scanJob?.cancel()
        scanJob = scope.launch {
            delay(SCAN_TIMEOUT_MS)
            if (scanCallback != null && gatt == null) {
                lastError = "No Govee H6199 found in BLE scan"
                stopScan()
                scheduleBackoff()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopScan() {
        val cb = scanCallback ?: return
        scanCallback = null
        runCatching {
            appContext.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner?.stopScan(cb)
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectToDevice(device: BluetoothDevice) {
        connectedMac = device.address.orEmpty()
        FaserfLogger.i("AmbilightBLE", "Connecting to H6199 $connectedMac")
        gatt = device.connectGatt(appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                reconnectAttempts = 0
                runCatching { g.discoverServices() }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                isConnected = false
                controlChar = null
                closeGatt()
                if (active) scheduleBackoff()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val svc = g.getService(UUID.fromString(GoveeH6199Protocol.SERVICE_UUID))
            val ch = svc?.getCharacteristic(UUID.fromString(GoveeH6199Protocol.CONTROL_CHAR_UUID))
            if (status == BluetoothGatt.GATT_SUCCESS && ch != null) {
                controlChar = ch; isConnected = true; lastError = ""; resetColorCaches()
                writeChannel.trySend(GoveeH6199Protocol.powerFrame(true))
                writeChannel.trySend(GoveeH6199Protocol.brightnessFrame(100))
                writeChannel.trySend(GoveeH6199Protocol.gradientFrame(gradientEnabled))
                if (!playedConnectAnim) { playedConnectAnim = true; playConnectAnimation() }
                FaserfLogger.i("AmbilightBLE", "Connected to H6199 $connectedMac (15-zone GATT ready, gradient=$gradientEnabled)")
            } else {
                lastError = "H6199 GATT characteristic missing (status=$status)"
                closeGatt()
                scheduleBackoff()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeGattBytes(bytes: ByteArray): Boolean {
        val g = gatt ?: return false
        val ch = controlChar ?: return false
        val writeType = if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(ch, bytes, writeType) == android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                ch.writeType = writeType
                @Suppress("DEPRECATION")
                ch.value = bytes
                @Suppress("DEPRECATION")
                g.writeCharacteristic(ch)
            }
        }.getOrElse {
            lastError = "BLE write failed: ${it.message}"
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt() {
        isConnected = false; controlChar = null
        val old = gatt; gatt = null
        runCatching { old?.disconnect() }; runCatching { old?.close() }
    }

    private fun scheduleBackoff() {
        val exp = reconnectAttempts.coerceAtMost(5); reconnectAttempts++
        nextConnectAllowedMs = SystemClock.elapsedRealtime() + (2_000L shl exp).coerceAtMost(30_000L)
    }

    private fun resetColorCaches() { lastSent.fill(null); smoothed.fill(null); smoothedBri.fill(-1f); lastSentBri.fill(-1) }

    companion object {
        private const val WRITE_SPACING_MS = 12L
        private const val BRIGHTNESS_MIN_INTERVAL_MS = 100L
        private const val KEEP_ALIVE_INTERVAL_MS = 2_000L
        private const val SCAN_TIMEOUT_MS = 8_000L
    }
}
