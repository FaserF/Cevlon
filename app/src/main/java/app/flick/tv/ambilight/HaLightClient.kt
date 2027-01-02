// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ambilight

import de.faserf.ambilight.HaLightSnapshot
import de.faserf.ambilight.SpatialHaLightClient
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

data class LightSnapshot(
    val entityId: String,
    val isOn: Boolean,
    val colorMode: String = "",
    val effect: String? = null,
    val brightness: Int? = null,
    val colorTempKelvin: Int? = null,
    val rgbColor: RgbColor? = null,
    val hsColor: HsColor? = null,
) {
    internal fun toCore(): HaLightSnapshot = HaLightSnapshot(
        entityId = entityId,
        isOn = isOn,
        colorMode = colorMode,
        effect = effect,
        brightness = brightness,
        colorTempKelvin = colorTempKelvin,
        rgbColor = rgbColor?.toCore(),
        hsColor = hsColor?.toCore(),
    )
}

/**
 * Android TV Home Assistant Ambilight REST adapter delegating core single-light reads,
 * restores, adaptive-lighting guards, and darkness/sleep checks to `:core:ambilight-core`'s
 * [SpatialHaLightClient], while retaining multi-entity batching and HA script helpers.
 */
class HaLightClient(private val configStore: EcosystemConfigStore) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val singleThread = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ambilight-ha-batch").apply { isDaemon = true }
    }
    private val dispatcher = singleThread.asCoroutineDispatcher()
    private val http = FaserfHttpPool.client(
        connectTimeoutMs = 4_000L,
        readTimeoutMs = 6_000L,
        writeTimeoutMs = 6_000L,
    )

    @Volatile
    private var lastTimeoutWarnMs: Long = 0L

    @Volatile
    private var batchLastError: String = ""

    private val coreClient = SpatialHaLightClient(
        authProvider = { auth() },
        http = http,
        onWarn = { msg -> logRateLimitedWarn(msg) },
    )

    val lastError: String
        get() = coreClient.lastError.ifBlank { batchLastError }

    private fun auth(): Pair<String, String>? {
        val cfg = configStore.current
        val base = cfg.haUrl.trimEnd('/')
        val token = cfg.haToken.trim()
        if (base.isBlank() || token.isBlank()) {
            batchLastError = "Home Assistant URL or token missing"
            return null
        }
        return base to token
    }

    suspend fun getState(entityId: String, quiet404: Boolean = false): LightSnapshot? {
        val core = coreClient.getLightState(entityId, quiet404 = quiet404 || entityId.contains("_segment_"))
            ?: return null
        return LightSnapshot(
            entityId = core.entityId,
            isOn = core.isOn,
            colorMode = core.colorMode,
            effect = core.effect,
            brightness = core.brightness,
            colorTempKelvin = core.colorTempKelvin,
            rgbColor = core.rgbColor?.toLocal(),
            hsColor = core.hsColor?.toLocal(),
        )
    }

    /** Sends `light.turn_on` with color and optional brightness_pct atomically. */
    suspend fun setColor(
        entities: List<String>,
        color: RgbColor,
        transitionSeconds: Double? = null,
        brightnessPct: Int? = null,
    ): Boolean {
        if (entities.isEmpty()) return true
        if (entities.size == 1) {
            return coreClient.setColorAndBrightness(
                entityId = entities.first(),
                rgb = color.toCore(),
                brightnessPct = brightnessPct,
                transitionSeconds = transitionSeconds,
            )
        }
        return withContext(dispatcher) {
            val payload = JSONObject().apply {
                put("entity_id", JSONArray(entities))
                put("rgb_color", JSONArray(listOf(color.r.coerceIn(0, 255), color.g.coerceIn(0, 255), color.b.coerceIn(0, 255))))
                brightnessPct?.let { put("brightness_pct", it.coerceIn(1, 100)) }
                if (transitionSeconds != null && transitionSeconds > 0.0) put("transition", transitionSeconds)
            }
            postService("light", "turn_on", payload)
        }
    }

    suspend fun restore(snapshot: LightSnapshot): Boolean = coreClient.restore(snapshot.toCore())

    /**
     * Restores pre-session light snapshots safely: never turns a light back ON if it is
     * already OFF externally, and during TV standby skips restoring lights ON while HA's
     * room daylight rules suppress automatic lighting.
     */
    suspend fun restoreSnapshots(snapshots: List<LightSnapshot>, reason: String) {
        val suppressTurnOn = reason == "standby" && isDaytimeLightSuppress()
        for (snap in snapshots) {
            if (snap.isOn) {
                val live = getState(snap.entityId, quiet404 = true)
                if (live != null && !live.isOn) {
                    FaserfLogger.i("Ambilight", "Skipping restore ON for ${snap.entityId} (already OFF, reason=$reason)")
                    continue
                }
                if (suppressTurnOn) {
                    FaserfLogger.i("Ambilight", "Skipping restore ON for ${snap.entityId} (daytime suppress, reason=$reason)")
                    continue
                }
            }
            restore(snap)
        }
    }

    suspend fun setAdaptiveLightingManualControl(
        switchEntity: String,
        lights: List<String>,
        manualControl: Boolean,
    ): Boolean = coreClient.setAdaptiveLightingManualControl(switchEntity, lights, manualControl)

    suspend fun setLightState(
        entityId: String,
        brightnessPct: Int? = null,
        rgb: RgbColor? = null,
        colorTempKelvin: Int? = null,
        transitionSeconds: Double? = null,
    ): Boolean = withContext(dispatcher) {
        val payload = JSONObject().apply {
            put("entity_id", entityId)
            brightnessPct?.let { put("brightness_pct", it.coerceIn(1, 100)) }
            when {
                colorTempKelvin != null -> put("color_temp_kelvin", colorTempKelvin.coerceIn(2000, 6500))
                rgb != null -> put(
                    "rgb_color",
                    JSONArray(listOf(rgb.r.coerceIn(0, 255), rgb.g.coerceIn(0, 255), rgb.b.coerceIn(0, 255))),
                )
            }
            if (transitionSeconds != null && transitionSeconds > 0.0) put("transition", transitionSeconds)
        }
        postService("light", "turn_on", payload)
    }

    suspend fun turnOffLight(entityId: String, transitionSeconds: Double? = null): Boolean =
        coreClient.turnOffLight(entityId, transitionSeconds)

    suspend fun setInputBoolean(entityId: String, turnOn: Boolean): Boolean =
        coreClient.setInputBoolean(entityId, turnOn)

    suspend fun isDarkOutside(): Boolean =
        coreClient.isDarkOutside("binary_sensor.dark_outside")

    suspend fun isSleepModeActive(): Boolean =
        coreClient.isSleepModeActive("input_boolean.sleep_mode_active")

    /** Returns true when HA's living-room daylight rules suppress turning lights ON automatically. */
    suspend fun isDaytimeLightSuppress(
        coversEntityId: String = "binary_sensor.wohnzimmer_covers_open",
        darkEntityId: String = "binary_sensor.dark_outside",
        brightEntityId: String = "binary_sensor.daylight_bright_outside",
        sunupSuppressEntityId: String = "binary_sensor.weekend_sunup_auto_light_suppress",
    ): Boolean {
        if (getRawState(coversEntityId) != "on") return false
        return getRawState(darkEntityId) == "off" ||
            getRawState(brightEntityId) == "on" ||
            getRawState(sunupSuppressEntityId) == "on"
    }

    /** Reads `input_text.wz_manual_off_lights` CSV of lamps manually turned OFF this session. */
    suspend fun getManualOffLights(entityId: String = "input_text.wz_manual_off_lights"): Set<String> {
        val raw = getRawState(entityId).orEmpty()
        if (raw.isBlank() || raw == "unknown" || raw == "unavailable") return emptySet()
        return raw.split(',').map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
    }

    private suspend fun getRawState(entityId: String): String? = withContext(dispatcher) {
        val (base, token) = auth() ?: return@withContext null
        runCatching {
            val req = Request.Builder()
                .url("$base/api/states/$entityId")
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                JSONObject(resp.body?.string().orEmpty()).optString("state", "").takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    /** Fires `cevlon_wallpaper_sync` event so HA stays synced with screensaver/dimming state. */
    suspend fun fireWallpaperSyncEvent(
        active: Boolean,
        rgb: RgbColor,
        segments: List<RgbColor> = emptyList(),
        brightnessFactor: Float = 1.0f,
    ): Boolean = withContext(dispatcher) {
        val (base, token) = auth() ?: return@withContext false
        val body = JSONObject().apply {
            put("active", active)
            put("rgb", JSONArray(listOf(rgb.r.coerceIn(0, 255), rgb.g.coerceIn(0, 255), rgb.b.coerceIn(0, 255))))
            if (segments.isNotEmpty()) {
                val arr = JSONArray()
                segments.forEach { s -> arr.put(JSONArray(listOf(s.r.coerceIn(0, 255), s.g.coerceIn(0, 255), s.b.coerceIn(0, 255)))) }
                put("segments", arr)
            }
            put("brightness_factor", brightnessFactor.coerceIn(0.05f, 1.20f).toDouble())
        }
        runCatching {
            val req = Request.Builder()
                .url("$base/api/events/cevlon_wallpaper_sync")
                .header("Authorization", "Bearer $token")
                .post(body.toString().toRequestBody(jsonMedia))
                .build()
            http.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    suspend fun setSwitch(entityId: String, turnOn: Boolean): Boolean = withContext(dispatcher) {
        postService("switch", if (turnOn) "turn_on" else "turn_off", JSONObject().put("entity_id", entityId))
    }

    suspend fun callLightingContext(
        room: String,
        mode: String,
        transitionSeconds: Int = 3,
        forceOverride: Boolean = true,
    ): Boolean = withContext(dispatcher) {
        val payload = JSONObject().apply {
            put("room", room)
            put("mode", mode)
            put("transition", transitionSeconds)
            put("force_override", forceOverride)
        }
        postService("script", "apply_smart_lighting_context", payload)
    }

    private fun postService(domain: String, service: String, payload: JSONObject): Boolean {
        val (base, token) = auth() ?: return false
        return runCatching {
            val req = Request.Builder()
                .url("$base/api/services/$domain/$service")
                .header("Authorization", "Bearer $token")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    batchLastError = "POST $domain.$service HTTP ${resp.code}"
                    FaserfLogger.w("Ambilight", "$batchLastError body=${resp.body?.string()?.take(160)}")
                    false
                } else {
                    batchLastError = ""
                    true
                }
            }
        }.onFailure { err ->
            batchLastError = "POST $domain.$service error: ${err.message}"
            logRateLimitedWarn(batchLastError)
        }.getOrDefault(false)
    }

    private fun logRateLimitedWarn(msg: String) {
        val now = System.currentTimeMillis()
        if (now - lastTimeoutWarnMs >= 5 * 60_000L) {
            lastTimeoutWarnMs = now
            FaserfLogger.w("Ambilight", msg)
        } else {
            FaserfLogger.d("Ambilight", msg)
        }
    }

    fun close() {
        runCatching { coreClient.close() }
        runCatching { singleThread.shutdown() }
    }
}
