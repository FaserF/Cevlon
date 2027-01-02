// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ambilight

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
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
    private var initSessionJob: Job? = null
    private var gatt: BluetoothGatt? = null
    private var controlChar: BluetoothGattCharacteristic? = null
    private var scanCallback: ScanCallback? = null
    private val writeMutex = Mutex()
    @Volatile private var writeAck: CompletableDeferred<Int>? = null
    @Volatile private var descriptorAck: CompletableDeferred<Int>? = null
    @Volatile private var pactDeferred: CompletableDeferred<Int?>? = null

    private val lastSent = arrayOfNulls<RgbColor>(GoveeH6199Protocol.ZONE_COUNT)
    private val smoothed = arrayOfNulls<RgbColor>(GoveeH6199Protocol.ZONE_COUNT)
    private val smoothedBri = FloatArray(GoveeH6199Protocol.ZONE_COUNT) { -1f }
    private val lastSentBri = IntArray(GoveeH6199Protocol.ZONE_COUNT) { -1 }

    @Volatile var isConnected: Boolean = false; private set
    @Volatile var connectedMac: String = ""; private set
    @Volatile var lastError: String = ""; private set
    @Volatile var protocolGen: String = "unknown"; private set
    @Volatile var writesOk: Int = 0; private set
    @Volatile var writesFailed: Int = 0; private set
    @Volatile var notifyRxCount: Int = 0; private set

    @Volatile private var active = false
    @Volatile private var legacyV1 = false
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
        active = false; calibrating = false; playedConnectAnim = false; legacyV1 = false; protocolGen = "unknown"
        initSessionJob?.cancel(); initSessionJob = null; calibrationJob?.cancel(); calibrationJob = null
        scanJob?.cancel(); scanJob = null; keepAliveJob?.cancel(); keepAliveJob = null; writerJob?.cancel(); writerJob = null
        stopScan(); closeGatt(); resetColorCaches(); reconnectAttempts = 0
    }

    fun isOverridingEntity(entityId: String, cfg: TuningConfig): Boolean =
        cfg.ambilightBleEnabled && isConnected && cfg.ambilightBleEntityOverride.isNotBlank() &&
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
        if (!isConnected) { if (now >= nextConnectAllowedMs) ensureConnected(); return }
        if (now - lastFramePushMs < cfg.ambilightBleMinIntervalMs.coerceIn(80, 2_000)) return
        lastFramePushMs = now
        if (gradientEnabled != cfg.ambilightBleGradient) {
            gradientEnabled = cfg.ambilightBleGradient
            writeChannel.trySend(GoveeH6199Protocol.gradientFrame(gradientEnabled))
        }
        val layout = GoveeH6199Protocol.layoutForSides(cfg.ambilightBleSides, cfg.ambilightLayout)
        val analysis = FrameAnalyzer.analyze(frame.pixels, frame.width, frame.height, layout, GoveeH6199Protocol.ZONE_COUNT)
        val minBri = effectiveMinBri(cfg, minBrightnessPct)
        if (analysis.isBlackFrame) { onBlackFrame(cfg, nightModeActive, minBri); return }

        val zonePacing = profile.forZone(de.faserf.ambilight.LampZone.BEHIND_TV)
        val targets = analysis.segmentColors.mapIndexed { idx, raw ->
            val cal = ColorMath.applyWarmWhiteBalance(ColorMath.boostSaturation(raw, profile.saturationBoost), cfg.ambilightWarmthBias * 0.5f)
            val sm = smoothed[idx]?.let { ColorMath.ema(it, cal, zonePacing.smoothing.coerceAtMost(0.35f)) } ?: cal
            smoothed[idx] = sm; sm
        }
        val planned = GoveeH6199Protocol.planSegmentFrames(targets, lastSent.toList(), zonePacing.deltaE.coerceAtMost(8f), cfg.ambilightMergeDeltaE.coerceAtLeast(4f), legacyV1)
        for (pkt in planned) if (writeChannel.trySend(pkt.bytes).isSuccess) pkt.zones.forEach { z -> lastSent[z] = pkt.color }

        if (cfg.ambilightBlePerZoneBrightness && now - lastBriSendMs >= BRIGHTNESS_MIN_INTERVAL_MS) {
            val rawPercents = GoveeH6199Protocol.computeZoneBrightnessPercents(analysis.segmentLumas, minBri, maxBrightnessPct, nightModeActive, cfg.ambilightNightMaxBrightness)
            val smoothedPercents = List(GoveeH6199Protocol.ZONE_COUNT) { i ->
                val prev = smoothedBri[i]
                val next = if (prev < 0f) rawPercents[i].toFloat() else prev * 0.30f + rawPercents[i] * 0.70f
                smoothedBri[i] = next; next.toInt().coerceIn(1, 100)
            }
            val changed = smoothedPercents.indices.any { lastSentBri[it] < 0 || abs(smoothedPercents[it] - lastSentBri[it]) >= 4 }
            val briFrame = if (legacyV1) {
                GoveeH6199Protocol.brightnessFrame(smoothedPercents.average().toInt().coerceIn(minBri, 100), 254)
            } else {
                GoveeH6199Protocol.zoneBrightnessListFrame(smoothedPercents)
            }
            if (changed && writeChannel.trySend(briFrame).isSuccess) {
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

    /** Sets all 15 zones from a poster palette (or warm bias if [isDrmFallback]) during DRM/HWC black frames. */
    fun onAmbientFallbackColor(color: RgbColor, cfg: TuningConfig, nightModeActive: Boolean = false) =
        onAmbientFallbackPalette(ArtworkPalette.uniform(color), cfg, nightModeActive, isDrmFallback = true)

    internal fun onAmbientFallbackPalette(
        palette: ArtworkPalette,
        cfg: TuningConfig,
        nightModeActive: Boolean = false,
        isDrmFallback: Boolean = false,
    ) {
        if (!active || calibrating || !cfg.ambilightBleEnabled) return
        val now = SystemClock.elapsedRealtime()
        if (!isConnected) { if (now >= nextConnectAllowedMs) ensureConnected(); return }
        if (now - lastFallbackPushMs < 1_000L) return
        lastFallbackPushMs = now
        if (lastSentBri.all { it <= 0 }) writeChannel.trySend(GoveeH6199Protocol.powerFrame(true))
        val layout = GoveeH6199Protocol.layoutForSides(cfg.ambilightBleSides, cfg.ambilightLayout)
        val zones = if (isDrmFallback) List(GoveeH6199Protocol.ZONE_COUNT) { palette.top }
        else GoveeH6199Protocol.paletteTo15Zones(layout, palette.left, palette.top, palette.right, palette.bottom)
        pushCalibratedZones(zones, cfg, if (isDrmFallback) 1.0f else 1.08f, 0.55f, 8f, now)
        pushUniformBrightnessIfDue(maxOf(if (nightModeActive) 20 else 35, effectiveMinBri(cfg)), now)
    }

    private fun pushCalibratedZones(raw: List<RgbColor>, cfg: TuningConfig, sat: Float, smooth: Float, deltaE: Float, now: Long) {
        if (gradientEnabled != cfg.ambilightBleGradient) {
            gradientEnabled = cfg.ambilightBleGradient
            writeChannel.trySend(GoveeH6199Protocol.gradientFrame(gradientEnabled))
        }
        val targets = raw.mapIndexed { idx, c ->
            val cal = ColorMath.applyWarmWhiteBalance(ColorMath.boostSaturation(c, sat), cfg.ambilightWarmthBias * 0.5f)
            val sm = smoothed[idx]?.let { ColorMath.ema(it, cal, smooth) } ?: cal
            smoothed[idx] = sm; sm
        }
        for (pkt in GoveeH6199Protocol.planSegmentFrames(targets, lastSent.toList(), deltaE, cfg.ambilightMergeDeltaE.coerceAtLeast(4f), legacyV1)) {
            if (writeChannel.trySend(pkt.bytes).isSuccess) pkt.zones.forEach { z -> lastSent[z] = pkt.color }
        }
    }

    private fun pushUniformBrightnessIfDue(bri: Int, now: Long) {
        if (now - lastBriSendMs < BRIGHTNESS_MIN_INTERVAL_MS) return
        val clamped = bri.coerceIn(1, 100)
        if (lastSentBri.none { abs(it - clamped) >= 4 }) return
        val frame = if (legacyV1) {
            GoveeH6199Protocol.brightnessFrame(clamped, 254)
        } else {
            GoveeH6199Protocol.zoneBrightnessListFrame(List(GoveeH6199Protocol.ZONE_COUNT) { clamped })
        }
        if (writeChannel.trySend(frame).isSuccess) {
            lastBriSendMs = now; lastSentBri.fill(clamped); smoothedBri.fill(clamped.toFloat())
        }
    }

    /** Compact 2-packet/step Cyan -> Warm Gold startup wave confirming Cevlon connected. */
    private fun playConnectAnimation() {
        if (!isConnected || calibrating) return
        calibrating = true; calibrationJob?.cancel()
        calibrationJob = scope.launch {
            try {
                writeChannel.send(GoveeH6199Protocol.gradientFrame(true))
                for (stepPackets in GoveeH6199Protocol.connectWaveFrames(currentMinBri, legacyV1)) {
                    for (pkt in stepPackets) writeChannel.send(pkt)
                    delay(150L)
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
        calibrating = true; calibrationJob?.cancel()
        calibrationJob = scope.launch {
            val scale = GoveeH6199Protocol.brightnessScale(legacyV1)
            try {
                val palette = listOf(RgbColor(255, 0, 0), RgbColor(0, 255, 0), RgbColor(0, 100, 255))
                writeChannel.trySend(if (legacyV1) GoveeH6199Protocol.brightnessFrame(100, scale) else GoveeH6199Protocol.zoneBrightnessFrame(100))
                for (z in 0 until GoveeH6199Protocol.ZONE_COUNT) {
                    writeChannel.trySend(GoveeH6199Protocol.zoneColorFrame(RgbColor(15, 15, 15), legacyV1 = legacyV1))
                    writeChannel.trySend(GoveeH6199Protocol.zoneColorFrame(palette[z % palette.size], listOf(z), legacyV1))
                    delay(450L)
                }
            } finally {
                writeChannel.trySend(GoveeH6199Protocol.zoneColorFrame(AmbilightDirectPaletteHandler.WARM_START_RGB, legacyV1 = legacyV1))
                writeChannel.trySend(if (legacyV1) GoveeH6199Protocol.brightnessFrame(40, scale) else GoveeH6199Protocol.zoneBrightnessFrame(40))
                resetColorCaches(); calibrating = false
            }
        }
    }

    private fun startWorkersIfNeeded() {
        if (writerJob?.isActive != true) writerJob = scope.launch {
            for (bytes in writeChannel) { if (active) { writeGattBytesAndAwait(bytes); delay(WRITE_SPACING_MS) } }
        }
        if (keepAliveJob?.isActive != true) keepAliveJob = scope.launch {
            while (active) {
                delay(KEEP_ALIVE_INTERVAL_MS)
                if (active && isConnected && SystemClock.elapsedRealtime() - lastWriteMs >= KEEP_ALIVE_INTERVAL_MS) {
                    writeChannel.trySend(GoveeH6199Protocol.keepAliveFrame())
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
        if (!hasBlePermissions()) { lastError = "Missing Bluetooth permissions"; scheduleBackoff(); return }
        val adapter = appContext.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) { lastError = "Bluetooth disabled or unavailable"; scheduleBackoff(); return }
        if (targetMac.isNotBlank() && reconnectAttempts == 0) {
            runCatching { adapter.getRemoteDevice(targetMac.uppercase()) }
                .onSuccess(::connectToDevice)
                .onFailure { lastError = "Invalid BLE MAC: ${it.message}"; scheduleBackoff() }
            return
        }
        startAutoScan(adapter)
    }

    @SuppressLint("MissingPermission")
    private fun startAutoScan(adapter: BluetoothAdapter) {
        val scanner = adapter.bluetoothLeScanner ?: run { lastError = "BLE scanner unavailable"; scheduleBackoff(); return }
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                if (GoveeH6199Protocol.isSupportedDeviceName(dev.name ?: result.scanRecord?.deviceName)) {
                    stopScan(); connectToDevice(dev)
                }
            }
            override fun onScanFailed(errorCode: Int) { lastError = "BLE scan failed ($errorCode)"; stopScan(); scheduleBackoff() }
        }
        scanCallback = cb
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        runCatching { scanner.startScan(null, settings, cb) }.onFailure {
            lastError = "BLE scan start failed: ${it.message}"; scanCallback = null; scheduleBackoff(); return
        }
        scanJob?.cancel()
        scanJob = scope.launch {
            delay(SCAN_TIMEOUT_MS)
            if (scanCallback != null && gatt == null) { lastError = "No Govee H6199 found in BLE scan"; stopScan(); scheduleBackoff() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopScan() {
        val cb = scanCallback ?: return; scanCallback = null
        runCatching { appContext.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner?.stopScan(cb) }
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
                reconnectAttempts = 0; runCatching { g.discoverServices() }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                closeGatt(); if (active) scheduleBackoff()
            }
        }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { descriptorAck?.complete(status) }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { writeAck?.complete(status) }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) { handleNotification(value) }
        @Deprecated("API<33")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) { handleNotification(c.value ?: return) }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val svc = g.getService(UUID.fromString(GoveeH6199Protocol.SERVICE_UUID))
            val ch = svc?.getCharacteristic(UUID.fromString(GoveeH6199Protocol.CONTROL_CHAR_UUID))
            val nCh = svc?.getCharacteristic(UUID.fromString(GoveeH6199Protocol.NOTIFY_CHAR_UUID))
            if (status == BluetoothGatt.GATT_SUCCESS && ch != null) {
                controlChar = ch; lastError = ""
                initSessionJob?.cancel(); initSessionJob = scope.launch { initializeSession(g, nCh) }
            } else {
                lastError = "H6199 GATT characteristic missing (status=$status)"; closeGatt(); scheduleBackoff()
            }
        }
    }

    private fun handleNotification(bytes: ByteArray) {
        notifyRxCount++
        GoveeH6199Protocol.parsePactGeneration(bytes)?.let { pactDeferred?.complete(it); return }
        GoveeH6199Protocol.parseColorModeByte(bytes)?.let { mode ->
            if (mode == GoveeH6199Protocol.COLOR_MODE_STATIC_V1) pactDeferred?.complete(1)
            else if (mode == GoveeH6199Protocol.COLOR_MODE_STATIC) pactDeferred?.complete(2)
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private suspend fun initializeSession(g: BluetoothGatt, notifyChar: BluetoothGattCharacteristic?) {
        if (notifyChar != null) {
            runCatching { g.setCharacteristicNotification(notifyChar, true) }
            val cccd = notifyChar.getDescriptor(UUID.fromString(GoveeH6199Protocol.CCCD_UUID))
            if (cccd != null) {
                val ack = CompletableDeferred<Int>(); descriptorAck = ack
                val en = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                val ok = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) g.writeDescriptor(cccd, en) == android.bluetooth.BluetoothStatusCodes.SUCCESS
                    else { cccd.value = en; g.writeDescriptor(cccd) }
                }.getOrDefault(false)
                if (ok) withTimeoutOrNull(1_000L) { ack.await() }
                descriptorAck = null
            }
        }
        val probe = CompletableDeferred<Int?>(); pactDeferred = probe
        writeGattBytesAndAwait(GoveeH6199Protocol.getPactFrame())
        var gen = withTimeoutOrNull(700L) { probe.await() }
        if (gen == null) {
            writeGattBytesAndAwait(GoveeH6199Protocol.getColorModeFrame())
            gen = withTimeoutOrNull(500L) { probe.await() }
        }
        pactDeferred = null; if (!active || gatt !== g) return
        legacyV1 = (gen == 1)
        protocolGen = when (gen) { 1 -> "v1"; 2 -> "v2"; 3 -> "v3"; 4 -> "v4"; else -> "v2_default" }
        isConnected = true; resetColorCaches()
        writeGattBytesAndAwait(GoveeH6199Protocol.powerFrame(true))
        if (!legacyV1) writeGattBytesAndAwait(GoveeH6199Protocol.brightnessFrame(100, 100))
        writeGattBytesAndAwait(GoveeH6199Protocol.gradientFrame(gradientEnabled))
        FaserfLogger.i("AmbilightBLE", "Connected to H6199 $connectedMac (proto=$protocolGen, legacyV1=$legacyV1, notifyRx=$notifyRxCount, gradient=$gradientEnabled)")
        if (!playedConnectAnim) { playedConnectAnim = true; playConnectAnimation() }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private suspend fun writeGattBytesAndAwait(bytes: ByteArray): Boolean = writeMutex.withLock {
        if (!active) return@withLock false
        val g = gatt ?: return@withLock false
        val ch = controlChar ?: return@withLock false
        val writeType = if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        val ack = CompletableDeferred<Int>(); writeAck = ack
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) g.writeCharacteristic(ch, bytes, writeType) == android.bluetooth.BluetoothStatusCodes.SUCCESS
            else { ch.writeType = writeType; ch.value = bytes; g.writeCharacteristic(ch) }
        }.getOrElse { lastError = "BLE write failed: ${it.message}"; false }
        if (!started) { writeAck = null; writesFailed++; return@withLock false }
        val st = withTimeoutOrNull(350L) { ack.await() }; writeAck = null
        if (st == null || st == BluetoothGatt.GATT_SUCCESS) { writesOk++; lastWriteMs = SystemClock.elapsedRealtime(); true }
        else { writesFailed++; false }
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt() {
        isConnected = false; controlChar = null
        writeAck?.cancel(); writeAck = null; descriptorAck?.cancel(); descriptorAck = null; pactDeferred?.complete(null); pactDeferred = null
        val old = gatt; gatt = null
        runCatching { old?.disconnect() }; runCatching { old?.close() }
    }

    private fun scheduleBackoff() {
        val exp = reconnectAttempts.coerceAtMost(5); reconnectAttempts++
        nextConnectAllowedMs = SystemClock.elapsedRealtime() + (2_000L shl exp).coerceAtMost(30_000L)
    }

    private fun resetColorCaches() { lastSent.fill(null); smoothed.fill(null); smoothedBri.fill(-1f); lastSentBri.fill(-1) }

    companion object {
        private const val WRITE_SPACING_MS = 18L
        private const val BRIGHTNESS_MIN_INTERVAL_MS = 100L
        private const val KEEP_ALIVE_INTERVAL_MS = 2_000L
        private const val SCAN_TIMEOUT_MS = 8_000L
    }
}
