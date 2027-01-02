// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ambilight

/**
 * Planned BLE zone packet pairing the covered 0..14 zone indices with the 20-byte GATT frame.
 */
data class BleZoneFrame(
    val zones: List<Int>,
    val color: RgbColor,
    val bytes: ByteArray,
)

/**
 * Pure-JVM protocol encoder for the Govee DreamView T1 (H6199) 15-zone RGBIC BLE GATT protocol.
 * Mirrors the 20-byte XOR-checksummed frame structure documented by `govee-h6199-ble`.
 */
object GoveeH6199Protocol {
    const val SERVICE_UUID = "00010203-0405-0607-0809-0a0b0c0d1910"
    const val NOTIFY_CHAR_UUID = "00010203-0405-0607-0809-0a0b0c0d2b10"
    const val CONTROL_CHAR_UUID = "00010203-0405-0607-0809-0a0b0c0d2b11"
    const val CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb"

    const val HEADER_STATUS = 0xAA
    const val HEADER_COMMAND = 0x33
    const val CMD_POWER = 0x01
    const val CMD_BRIGHTNESS = 0x04
    const val CMD_COLOR = 0x05
    const val CMD_GRADIENT = 0xA3
    const val CMD_PACT = 0xEF
    const val COLOR_MODE_STATIC_V1 = 0x0B
    const val COLOR_MODE_STATIC = 0x15
    const val COLOR_KIND_COLOR = 0x01
    const val COLOR_KIND_ZONE_BRIGHTNESS = 0x02
    const val COLOR_KIND_ZONE_BRIGHTNESS_LIST = 0x03
    const val ZONE_COUNT = 15
    const val FRAME_LENGTH = 20

    val DEVICE_NAME_PREFIXES: List<String> = listOf("Govee_H6199_", "ihoment_H6199_")

    fun isSupportedDeviceName(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        return DEVICE_NAME_PREFIXES.any { name.startsWith(it, ignoreCase = true) }
    }

    fun xorChecksum(bytes: ByteArray, length: Int = bytes.size): Int {
        var acc = 0
        for (i in 0 until length.coerceAtMost(bytes.size)) {
            acc = acc xor (bytes[i].toInt() and 0xFF)
        }
        return acc and 0xFF
    }

    fun makeFrame(header: Int, command: Int, payload: IntArray): ByteArray {
        require(payload.size <= FRAME_LENGTH - 3) { "Payload too long: ${payload.size}" }
        val frame = ByteArray(FRAME_LENGTH)
        frame[0] = (header and 0xFF).toByte()
        frame[1] = (command and 0xFF).toByte()
        for (i in payload.indices) {
            frame[i + 2] = (payload[i] and 0xFF).toByte()
        }
        frame[FRAME_LENGTH - 1] = xorChecksum(frame, FRAME_LENGTH - 1).toByte()
        return frame
    }

    fun powerFrame(on: Boolean): ByteArray =
        makeFrame(HEADER_COMMAND, CMD_POWER, intArrayOf(if (on) 0x01 else 0x00))

    fun brightnessFrame(percent: Int, scale: Int = 100): ByteArray {
        val clamped = percent.coerceIn(1, 100)
        val value = (clamped * scale / 100.0).toInt().coerceIn(1, scale)
        return makeFrame(HEADER_COMMAND, CMD_BRIGHTNESS, intArrayOf(value))
    }

    fun keepAliveFrame(): ByteArray =
        makeFrame(HEADER_STATUS, CMD_POWER, intArrayOf())

    fun getPactFrame(): ByteArray =
        makeFrame(HEADER_STATUS, CMD_PACT, intArrayOf())

    fun getColorModeFrame(): ByteArray =
        makeFrame(HEADER_STATUS, CMD_COLOR, intArrayOf(0x01))

    fun brightnessScale(legacyV1: Boolean): Int = if (legacyV1) 254 else 100

    fun isValidFrame(frame: ByteArray): Boolean =
        frame.size == FRAME_LENGTH &&
            xorChecksum(frame, FRAME_LENGTH - 1) == (frame[FRAME_LENGTH - 1].toInt() and 0xFF)

    fun parsePactGeneration(frame: ByteArray): Int? {
        if (!isValidFrame(frame)) return null
        if ((frame[0].toInt() and 0xFF) != HEADER_STATUS || (frame[1].toInt() and 0xFF) != CMD_PACT) return null
        val gen = frame[4].toInt() and 0xFF
        return if (gen in 1..4) gen else null
    }

    fun parseColorModeByte(frame: ByteArray): Int? {
        if (!isValidFrame(frame)) return null
        if ((frame[0].toInt() and 0xFF) != HEADER_STATUS || (frame[1].toInt() and 0xFF) != CMD_COLOR) return null
        return frame[2].toInt() and 0xFF
    }

    /** Enables or disables smooth hardware color gradient interpolation between the 15 zones. */
    fun gradientFrame(enabled: Boolean): ByteArray =
        makeFrame(HEADER_COMMAND, CMD_GRADIENT, intArrayOf(if (enabled) 0x01 else 0x00))

    /** Sets brightness (1..100%) on selected zones (null = all 15 zones). */
    fun zoneBrightnessFrame(percent: Int, zones: Collection<Int>? = null): ByteArray {
        val (maskLow, maskHigh) = zoneMask(zones)
        return makeFrame(
            HEADER_COMMAND,
            CMD_COLOR,
            intArrayOf(COLOR_MODE_STATIC, COLOR_KIND_ZONE_BRIGHTNESS, percent.coerceIn(1, 100), maskLow, maskHigh),
        )
    }

    /** Sets individual brightness (1..100%) for all 15 zones in a single 20-byte GATT packet. */
    fun zoneBrightnessListFrame(percents: List<Int>): ByteArray {
        require(percents.size == ZONE_COUNT) { "Expected $ZONE_COUNT brightness values, got ${percents.size}" }
        val payload = IntArray(2 + ZONE_COUNT)
        payload[0] = COLOR_MODE_STATIC
        payload[1] = COLOR_KIND_ZONE_BRIGHTNESS_LIST
        for (i in 0 until ZONE_COUNT) {
            payload[i + 2] = percents[i].coerceIn(1, 100)
        }
        return makeFrame(HEADER_COMMAND, CMD_COLOR, payload)
    }

    /**
     * Resolves a 15-segment edge layout:
     * - Honors [customLayout] verbatim when it already sums to 15 segments.
     * - Otherwise uses 3-sided (L=4, T=7, R=4, B=0) or 4-sided (L=3, T=5, R=3, B=4).
     */
    fun layoutForSides(sides: String, customLayout: String = ""): AmbilightLayoutSpec {
        if (customLayout.isNotBlank()) {
            val parsed = AmbilightLayoutSpec.parse(customLayout)
            if (parsed.totalSegments == ZONE_COUNT) return parsed
        }
        return if (sides.equals("3_sided", ignoreCase = true)) {
            AmbilightLayoutSpec(start = "bottom_left", clockwise = true, left = 4, top = 7, right = 4, bottom = 0)
        } else {
            AmbilightLayoutSpec(start = "bottom_left", clockwise = true, left = 3, top = 5, right = 3, bottom = 4)
        }
    }

    /** Maps per-segment luminance (0..255) via perceptual gamma curve into [minPct, effectiveMax]. */
    fun computeZoneBrightnessPercents(
        lumas: List<Float>,
        minPct: Int,
        maxPct: Int,
        nightModeActive: Boolean,
        nightMaxPct: Int,
    ): List<Int> {
        val lo = minPct.coerceIn(1, 100)
        val rawHi = maxPct.coerceIn(lo, 100)
        val hi = if (nightModeActive) minOf(rawHi, nightMaxPct.coerceIn(1, 100)).coerceAtLeast(lo) else rawHi
        val span = (hi - lo).toDouble()
        return List(ZONE_COUNT) { i ->
            val luma = lumas.getOrElse(i) { 0f }.coerceIn(0f, 255f) / 255.0
            val gamma = Math.pow(luma, 0.65)
            (lo + gamma * span).toInt().coerceIn(lo, hi)
        }
    }

    /**
     * Maps 4 edge palette colors (left/top/right/bottom) across all 15 zones following the exact
     * start corner, direction, and edge counts of [layout].
     */
    fun paletteTo15Zones(
        layout: AmbilightLayoutSpec,
        left: RgbColor,
        top: RgbColor,
        right: RgbColor,
        bottom: RgbColor,
    ): List<RgbColor> {
        val cwEdges = when (layout.start.lowercase()) {
            "top_left" -> listOf(AmbilightEdge.Top, AmbilightEdge.Right, AmbilightEdge.Bottom, AmbilightEdge.Left)
            "top_right" -> listOf(AmbilightEdge.Right, AmbilightEdge.Bottom, AmbilightEdge.Left, AmbilightEdge.Top)
            "bottom_right" -> listOf(AmbilightEdge.Bottom, AmbilightEdge.Left, AmbilightEdge.Top, AmbilightEdge.Right)
            else -> listOf(AmbilightEdge.Left, AmbilightEdge.Top, AmbilightEdge.Right, AmbilightEdge.Bottom)
        }
        val edges = if (layout.clockwise) cwEdges else cwEdges.reversed()
        val raw = mutableListOf<RgbColor>()
        for (edge in edges) {
            val (count, color) = when (edge) {
                AmbilightEdge.Left -> layout.left to left.clamped()
                AmbilightEdge.Top -> layout.top to top.clamped()
                AmbilightEdge.Right -> layout.right to right.clamped()
                AmbilightEdge.Bottom -> layout.bottom to bottom.clamped()
            }
            repeat(count.coerceAtLeast(0)) { raw.add(color) }
        }
        if (raw.isEmpty()) return List(ZONE_COUNT) { bottom.clamped() }
        if (raw.size == ZONE_COUNT) return raw
        return List(ZONE_COUNT) { i ->
            val mapped = ((i.toFloat() / ZONE_COUNT) * raw.size).toInt().coerceIn(0, raw.size - 1)
            raw[mapped]
        }
    }

    /** Builds the 2-byte little-endian bitmask selecting zones 0..14 (null selects all). */
    fun zoneMask(zones: Collection<Int>? = null): Pair<Int, Int> {
        val targets = zones ?: (0 until ZONE_COUNT).toList()
        var mask = 0
        for (z in targets) {
            require(z in 0 until ZONE_COUNT) { "Zone out of range 0..${ZONE_COUNT - 1}: $z" }
            mask = mask or (1 shl z)
        }
        require(mask != 0) { "At least one zone must be selected" }
        return (mask and 0xFF) to ((mask shr 8) and 0xFF)
    }

    fun zoneColorFrame(rgb: RgbColor, zones: Collection<Int>? = null, legacyV1: Boolean = false): ByteArray {
        val c = rgb.clamped()
        val (maskLow, maskHigh) = zoneMask(zones)
        val payload = if (legacyV1) {
            intArrayOf(COLOR_MODE_STATIC_V1, c.r, c.g, c.b, 0x07, 0xD0, maskLow, maskHigh)
        } else {
            intArrayOf(
                COLOR_MODE_STATIC,
                COLOR_KIND_COLOR,
                c.r,
                c.g,
                c.b,
                0x00, 0x00, 0x00, 0x00, 0x00,
                maskLow,
                maskHigh,
            )
        }
        return makeFrame(HEADER_COMMAND, CMD_COLOR, payload)
    }

    /**
     * Filters out zones within [deltaEThreshold] of [lastSent] and merges adjacent zones
     * whose target colors are within [mergeDeltaEThreshold] into minimal GATT packets.
     */
    fun planSegmentFrames(
        segmentColors: List<RgbColor>,
        lastSent: List<RgbColor?>,
        deltaEThreshold: Float,
        mergeDeltaEThreshold: Float,
        legacyV1: Boolean = false,
    ): List<BleZoneFrame> {
        val count = minOf(segmentColors.size, ZONE_COUNT)
        if (count == 0) return emptyList()
        val changed = mutableListOf<Pair<Int, RgbColor>>()
        for (i in 0 until count) {
            val target = segmentColors[i].clamped()
            val prev = lastSent.getOrNull(i)
            if (prev == null || ColorMath.deltaE76(prev, target) >= deltaEThreshold) {
                changed.add(i to target)
            }
        }
        if (changed.isEmpty()) return emptyList()

        val out = mutableListOf<BleZoneFrame>()
        var groupZones = mutableListOf(changed[0].first)
        var groupColors = mutableListOf(changed[0].second)
        for (k in 1 until changed.size) {
            val (zone, color) = changed[k]
            val adjacent = zone == groupZones.last() + 1
            val similar = ColorMath.deltaE76(groupColors.last(), color) <= mergeDeltaEThreshold
            if (adjacent && similar) {
                groupZones.add(zone)
                groupColors.add(color)
            } else {
                val avg = ColorMath.average(groupColors)
                out.add(BleZoneFrame(groupZones.toList(), avg, zoneColorFrame(avg, groupZones, legacyV1)))
                groupZones = mutableListOf(zone)
                groupColors = mutableListOf(color)
            }
        }
        val avg = ColorMath.average(groupColors)
        out.add(BleZoneFrame(groupZones.toList(), avg, zoneColorFrame(avg, groupZones, legacyV1)))
        return out
    }

    /**
     * Builds a compact 10-step (<= 2 packets/step) Cyan -> Warm Gold startup wave across
     * all 15 zones, safe for Android 11 BLE GATT write-ack pacing.
     */
    fun connectWaveFrames(minBrightnessPct: Int, legacyV1: Boolean): List<List<ByteArray>> {
        val scale = brightnessScale(legacyV1)
        val settleBri = minBrightnessPct.coerceIn(15, 100)
        val peakBri = maxOf(settleBri + 25, 85).coerceAtMost(100)
        val deepCyan = RgbColor(0, 145, 255)
        val iceCyan = RgbColor(160, 250, 255)
        val warmGold = RgbColor(255, 175, 50)
        val settleWarm = RgbColor(255, 169, 64)
        val steps = mutableListOf<List<ByteArray>>()
        steps.add(listOf(brightnessFrame(peakBri, scale), zoneColorFrame(deepCyan, null, legacyV1)))
        for (s in 1..8) {
            val head = ((s - 1) * 2..minOf((s - 1) * 2 + 1, ZONE_COUNT - 1)).toList()
            val trail = if (s == 1) emptyList() else ((s - 2) * 2..minOf((s - 2) * 2 + 1, ZONE_COUNT - 1)).toList()
            steps.add(buildList {
                if (trail.isNotEmpty()) add(zoneColorFrame(warmGold, trail, legacyV1))
                add(zoneColorFrame(iceCyan, head, legacyV1))
            })
        }
        steps.add(listOf(zoneColorFrame(settleWarm, null, legacyV1), brightnessFrame(settleBri, scale)))
        return steps
    }

    /**
     * Generates a single frame of a smooth Philips-style Cyan -> Warm Gold startup wave across
     * all 15 zones so users immediately see when Cevlon connects to the H6199 strip.
     */
    fun buildConnectWaveStep(
        step: Int,
        totalSteps: Int,
        minBrightnessPct: Int,
    ): Pair<List<RgbColor>, List<Int>> {
        val t = (step.toFloat() / (totalSteps - 1).coerceAtLeast(1)).coerceIn(0f, 1f)
        val lo = minBrightnessPct.coerceIn(25, 80)
        val hi = maxOf(lo + 20, 90).coerceAtMost(100)
        val crest = RgbColor(0, 212, 255)
        val warmGold = RgbColor(255, 179, 71)
        val settle = RgbColor(255, 167, 87)
        val center = t * (ZONE_COUNT - 1)
        val fadeOut = ((t - 0.72f) / 0.28f).coerceIn(0f, 1f)
        val colors = List(ZONE_COUNT) { z ->
            val dist = kotlin.math.abs(z - center) / 3.2f
            val wave = kotlin.math.exp(-(dist * dist).toDouble()).toFloat()
            val mix = RgbColor(
                r = (warmGold.r + (crest.r - warmGold.r) * wave).toInt(),
                g = (warmGold.g + (crest.g - warmGold.g) * wave).toInt(),
                b = (warmGold.b + (crest.b - warmGold.b) * wave).toInt(),
            ).clamped()
            RgbColor(
                r = (mix.r + (settle.r - mix.r) * fadeOut).toInt(),
                g = (mix.g + (settle.g - mix.g) * fadeOut).toInt(),
                b = (mix.b + (settle.b - mix.b) * fadeOut).toInt(),
            ).clamped()
        }
        val bris = List(ZONE_COUNT) { z ->
            val dist = kotlin.math.abs(z - center) / 3.2f
            val wave = kotlin.math.exp(-(dist * dist).toDouble()).toFloat() * (1f - fadeOut)
            (lo + (hi - lo) * wave).toInt().coerceIn(lo, hi)
        }
        return colors to bris
    }
}
