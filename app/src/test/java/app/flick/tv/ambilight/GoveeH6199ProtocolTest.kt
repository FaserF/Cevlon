// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ambilight

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoveeH6199ProtocolTest {
    @Test
    fun `makeFrame produces 20 bytes with valid XOR checksum`() {
        val on = GoveeH6199Protocol.powerFrame(true)
        assertEquals(20, on.size)
        assertEquals(0x33, on[0].toInt() and 0xFF)
        assertEquals(0x01, on[1].toInt() and 0xFF)
        assertEquals(0x01, on[2].toInt() and 0xFF)
        assertEquals(0x33, on[19].toInt() and 0xFF) // 0x33 ^ 0x01 ^ 0x01

        val ka = GoveeH6199Protocol.keepAliveFrame()
        assertEquals(20, ka.size)
        assertEquals(0xAA, ka[0].toInt() and 0xFF)
        assertEquals(0x01, ka[1].toInt() and 0xFF)
        assertEquals(0xAB, ka[19].toInt() and 0xFF)
    }

    @Test
    fun `zoneMask encodes 15 zones in little-endian bitmask`() {
        assertEquals(0xFF to 0x7F, GoveeH6199Protocol.zoneMask(null))
        assertEquals(0x07 to 0x00, GoveeH6199Protocol.zoneMask(listOf(0, 1, 2)))
        assertEquals(0x00 to 0x40, GoveeH6199Protocol.zoneMask(listOf(14)))
    }

    @Test
    fun `zoneColorFrame matches H6199 static color command layout`() {
        val frame = GoveeH6199Protocol.zoneColorFrame(RgbColor(255, 10, 200), listOf(0, 8))
        assertEquals(20, frame.size)
        assertEquals(0x33, frame[0].toInt() and 0xFF)
        assertEquals(0x05, frame[1].toInt() and 0xFF)
        assertEquals(0x15, frame[2].toInt() and 0xFF)
        assertEquals(0x01, frame[3].toInt() and 0xFF)
        assertEquals(255, frame[4].toInt() and 0xFF)
        assertEquals(10, frame[5].toInt() and 0xFF)
        assertEquals(200, frame[6].toInt() and 0xFF)
        assertEquals(0x01, frame[12].toInt() and 0xFF)
        assertEquals(0x01, frame[13].toInt() and 0xFF)
        assertEquals(GoveeH6199Protocol.xorChecksum(frame, 19), frame[19].toInt() and 0xFF)
    }

    @Test
    fun `planSegmentFrames skips unchanged zones and merges adjacent similar ones`() {
        val red = RgbColor(255, 0, 0)
        val blue = RgbColor(0, 0, 255)
        val targets = List(15) { if (it < 4) red else blue }
        val last = List<RgbColor?>(15) { if (it in 4..14) blue else null }

        val frames = GoveeH6199Protocol.planSegmentFrames(targets, last, deltaEThreshold = 8f, mergeDeltaEThreshold = 8f)
        assertEquals(1, frames.size)
        assertEquals(listOf(0, 1, 2, 3), frames[0].zones)
        assertEquals(red, frames[0].color)
    }

    @Test
    fun `isSupportedDeviceName matches H6199 prefixes`() {
        assertTrue(GoveeH6199Protocol.isSupportedDeviceName("Govee_H6199_1234"))
        assertTrue(GoveeH6199Protocol.isSupportedDeviceName("ihoment_H6199_ABCD"))
        assertFalse(GoveeH6199Protocol.isSupportedDeviceName("Govee_H605C_1234"))
        assertFalse(GoveeH6199Protocol.isSupportedDeviceName(null))
    }

    @Test
    fun `gradientFrame encodes hardware interpolation toggle`() {
        val on = GoveeH6199Protocol.gradientFrame(true)
        assertEquals(20, on.size)
        assertEquals(0x33, on[0].toInt() and 0xFF)
        assertEquals(0xA3, on[1].toInt() and 0xFF)
        assertEquals(0x01, on[2].toInt() and 0xFF)
        assertEquals(GoveeH6199Protocol.xorChecksum(on, 19), on[19].toInt() and 0xFF)
    }

    @Test
    fun `zoneBrightnessFrame and zoneBrightnessListFrame match 20-byte H6199 spec`() {
        val single = GoveeH6199Protocol.zoneBrightnessFrame(55, listOf(0, 1))
        assertEquals(20, single.size)
        assertEquals(0x33, single[0].toInt() and 0xFF)
        assertEquals(0x05, single[1].toInt() and 0xFF)
        assertEquals(0x15, single[2].toInt() and 0xFF)
        assertEquals(0x02, single[3].toInt() and 0xFF)
        assertEquals(55, single[4].toInt() and 0xFF)
        assertEquals(0x03, single[5].toInt() and 0xFF)
        assertEquals(0x00, single[6].toInt() and 0xFF)
        assertEquals(GoveeH6199Protocol.xorChecksum(single, 19), single[19].toInt() and 0xFF)

        val listValues = List(15) { (it + 1) * 6 }
        val listFrame = GoveeH6199Protocol.zoneBrightnessListFrame(listValues)
        assertEquals(20, listFrame.size)
        assertEquals(0x15, listFrame[2].toInt() and 0xFF)
        assertEquals(0x03, listFrame[3].toInt() and 0xFF)
        assertEquals(6, listFrame[4].toInt() and 0xFF)
        assertEquals(90, listFrame[18].toInt() and 0xFF)
        assertEquals(GoveeH6199Protocol.xorChecksum(listFrame, 19), listFrame[19].toInt() and 0xFF)
    }

    @Test
    fun `layoutForSides maps 3-sided and 4-sided 15-zone layouts`() {
        val three = GoveeH6199Protocol.layoutForSides("3_sided")
        assertEquals(15, three.totalSegments)
        assertEquals(0, three.bottom)

        val four = GoveeH6199Protocol.layoutForSides("4_sided")
        assertEquals(15, four.totalSegments)
        assertEquals(4, four.bottom)

        val custom = GoveeH6199Protocol.layoutForSides("3_sided", "start=bottom_right,dir=ccw,left=4,top=6,right=3,bottom=2")
        assertEquals(15, custom.totalSegments)
        assertEquals(2, custom.bottom)
        assertEquals("bottom_right", custom.start)
    }

    @Test
    fun `computeZoneBrightnessPercents respects min max and night ceiling`() {
        val lumas = List(15) { if (it == 0) 0f else if (it == 14) 255f else 128f }
        val day = GoveeH6199Protocol.computeZoneBrightnessPercents(lumas, minPct = 10, maxPct = 95, nightModeActive = false, nightMaxPct = 45)
        assertEquals(10, day[0])
        assertEquals(95, day[14])
        assertTrue(day[7] in 50..75)

        val night = GoveeH6199Protocol.computeZoneBrightnessPercents(lumas, minPct = 10, maxPct = 95, nightModeActive = true, nightMaxPct = 45)
        assertEquals(10, night[0])
        assertEquals(45, night[14])

        val floor40 = GoveeH6199Protocol.computeZoneBrightnessPercents(lumas, minPct = 40, maxPct = 95, nightModeActive = false, nightMaxPct = 45)
        assertEquals(40, floor40[0])
        assertTrue(floor40.all { it >= 40 })
        assertEquals(95, floor40[14])
    }

    @Test
    fun `paletteTo15Zones maps edge colors for 4-sided and 3-sided layouts`() {
        val l = RgbColor(255, 0, 0)
        val t = RgbColor(0, 255, 0)
        val r = RgbColor(0, 0, 255)
        val b = RgbColor(255, 255, 0)

        val four = GoveeH6199Protocol.paletteTo15Zones(GoveeH6199Protocol.layoutForSides("4_sided"), l, t, r, b)
        assertEquals(15, four.size)
        assertEquals(l, four[0])
        assertEquals(l, four[2])
        assertEquals(t, four[3])
        assertEquals(t, four[7])
        assertEquals(r, four[8])
        assertEquals(r, four[10])
        assertEquals(b, four[11])
        assertEquals(b, four[14])

        val three = GoveeH6199Protocol.paletteTo15Zones(GoveeH6199Protocol.layoutForSides("3_sided"), l, t, r, b)
        assertEquals(15, three.size)
        assertEquals(l, three[0])
        assertEquals(t, three[4])
        assertEquals(r, three[11])
        assertEquals(r, three[14])
    }

    @Test
    fun `buildConnectWaveStep produces 15 smooth colors and honors min brightness`() {
        val (colors0, bri0) = GoveeH6199Protocol.buildConnectWaveStep(0, 12, 40)
        val (colors6, bri6) = GoveeH6199Protocol.buildConnectWaveStep(6, 12, 40)
        val (colors11, bri11) = GoveeH6199Protocol.buildConnectWaveStep(11, 12, 40)
        assertEquals(15, colors0.size)
        assertEquals(15, bri0.size)
        assertTrue(bri0.all { it in 40..100 })
        assertTrue(bri6.all { it in 40..100 })
        assertTrue(bri11.all { it == 40 })
        assertTrue(colors0[0] != colors6[0])
        assertTrue(colors6[7].b > colors6[0].b)
    }

    @Test
    fun `zoneColorFrame legacyV1 encodes 0x0B static V1 frame with valid checksum`() {
        val frame = GoveeH6199Protocol.zoneColorFrame(RgbColor(255, 100, 20), listOf(0, 14), legacyV1 = true)
        assertEquals(20, frame.size)
        assertEquals(0x33, frame[0].toInt() and 0xFF)
        assertEquals(0x05, frame[1].toInt() and 0xFF)
        assertEquals(0x0B, frame[2].toInt() and 0xFF)
        assertEquals(255, frame[3].toInt() and 0xFF)
        assertEquals(100, frame[4].toInt() and 0xFF)
        assertEquals(20, frame[5].toInt() and 0xFF)
        assertEquals(0x07, frame[6].toInt() and 0xFF)
        assertEquals(0xD0, frame[7].toInt() and 0xFF)
        assertEquals(0x01, frame[8].toInt() and 0xFF)
        assertEquals(0x40, frame[9].toInt() and 0xFF)
        assertTrue(GoveeH6199Protocol.isValidFrame(frame))
    }

    @Test
    fun `parsePactGeneration and parseColorModeByte validate checksums`() {
        val v1 = GoveeH6199Protocol.makeFrame(GoveeH6199Protocol.HEADER_STATUS, GoveeH6199Protocol.CMD_PACT, intArrayOf(0x00, 0x01, 0x01))
        val v2 = GoveeH6199Protocol.makeFrame(GoveeH6199Protocol.HEADER_STATUS, GoveeH6199Protocol.CMD_PACT, intArrayOf(0x00, 0x02, 0x02))
        val bad = v1.copyOf().also { it[19] = (it[19].toInt() xor 0xFF).toByte() }
        assertEquals(1, GoveeH6199Protocol.parsePactGeneration(v1))
        assertEquals(2, GoveeH6199Protocol.parsePactGeneration(v2))
        assertEquals(null, GoveeH6199Protocol.parsePactGeneration(bad))

        val modeV1 = GoveeH6199Protocol.makeFrame(GoveeH6199Protocol.HEADER_STATUS, GoveeH6199Protocol.CMD_COLOR, intArrayOf(0x0B))
        val modeV2 = GoveeH6199Protocol.makeFrame(GoveeH6199Protocol.HEADER_STATUS, GoveeH6199Protocol.CMD_COLOR, intArrayOf(0x15))
        assertEquals(0x0B, GoveeH6199Protocol.parseColorModeByte(modeV1))
        assertEquals(0x15, GoveeH6199Protocol.parseColorModeByte(modeV2))
    }

    @Test
    fun `connectWaveFrames builds 10 valid compact steps for V2 and V1`() {
        val v2 = GoveeH6199Protocol.connectWaveFrames(40, legacyV1 = false)
        val v1 = GoveeH6199Protocol.connectWaveFrames(40, legacyV1 = true)
        assertEquals(10, v2.size)
        assertEquals(10, v1.size)
        assertTrue(v2.all { step -> step.size <= 2 && step.all(GoveeH6199Protocol::isValidFrame) })
        assertTrue(v1.all { step -> step.size <= 2 && step.all(GoveeH6199Protocol::isValidFrame) })
        assertEquals(85, v2[0][0][2].toInt() and 0xFF)
        assertEquals(40, v2[9][1][2].toInt() and 0xFF)
        assertEquals((85 * 254 / 100.0).toInt(), v1[0][0][2].toInt() and 0xFF)
        assertEquals((40 * 254 / 100.0).toInt(), v1[9][1][2].toInt() and 0xFF)
    }
}
