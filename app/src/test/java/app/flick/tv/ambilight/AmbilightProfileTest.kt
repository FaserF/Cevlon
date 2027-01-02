package app.flick.tv.ambilight

import de.faserf.ambilight.LampZone
import de.faserf.common.TuningConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbilightProfileTest {
    @Test
    fun calmProfileEnforcesGentleIntervalsAndSmoothing() {
        val cfg = TuningConfig(ambilightProfile = "calm", ambilightMinIntervalMs = 2000, ambilightSmoothing = 0.3f)
        val p = AmbilightProfile.resolve(cfg)
        assertEquals("calm", p.id)
        assertTrue(p.segmentIntervalMs >= 5000)
        assertTrue(p.wholeIntervalMs >= 5000)
        assertTrue(p.smoothing >= 0.75f)
        assertTrue(p.deltaE >= 16f)
        assertEquals(2.5, p.transitionSeconds, 0.01)
    }

    @Test
    fun cinemaProfileBalancesSpeedAndWarmth() {
        val p = AmbilightProfile.resolve(TuningConfig(ambilightProfile = "cinema"))
        assertEquals("cinema", p.id)
        assertTrue(p.wholeIntervalMs >= 4000)
        assertTrue(p.smoothing >= 0.60f)
        assertEquals(2.0, p.transitionSeconds, 0.01)
    }

    @Test
    fun dynamicProfileIsFasterAndMoreResponsive() {
        val p = AmbilightProfile.resolve(
            TuningConfig(
                ambilightProfile = "dynamic",
                ambilightMinIntervalMs = 900,
                ambilightWholeMinIntervalMs = 3500,
                ambilightSmoothing = 0.25f,
                ambilightDeltaE = 8f,
                ambilightSaturationBoost = 1.6f,
            ),
        )
        assertEquals("dynamic", p.id)
        assertEquals(900, p.segmentIntervalMs)
        assertEquals(3500, p.wholeIntervalMs)
        assertTrue(p.smoothing <= 0.45f)
        assertEquals(1.45f, p.saturationBoost, 0.001f)
        assertEquals(1.0, p.transitionSeconds, 0.01)
    }

    @Test
    fun dynamicZonePacingSplitsActiveBehindTvFromPassiveRoomLamps() {
        val p = AmbilightProfile.resolve(
            TuningConfig(
                ambilightProfile = "dynamic",
                ambilightMinIntervalMs = 1000,
                ambilightWholeMinIntervalMs = 3500,
                ambilightSmoothing = 0.35f,
                ambilightDeltaE = 10f,
            ),
        )
        val tv = p.forZone(LampZone.BEHIND_TV)
        val left = p.forZone(LampZone.LEFT)
        assertTrue("TV strip should update faster than room lamp", tv.intervalMs < left.intervalMs)
        assertTrue("TV strip should be less smoothed than room lamp", tv.smoothing < left.smoothing)
        assertTrue("TV strip should use tighter deltaE threshold", tv.deltaE <= 8f)
        assertEquals(0.6, tv.transitionSeconds, 0.01)
        assertEquals(1.2, left.transitionSeconds, 0.01)
    }

    @Test
    fun nextIdCyclesCleanlyThroughAllProfiles() {
        assertEquals("cinema", AmbilightProfile.nextId("calm"))
        assertEquals("dynamic", AmbilightProfile.nextId("cinema"))
        assertEquals("calm", AmbilightProfile.nextId("dynamic"))
        assertEquals("Calm", AmbilightProfile.labelFor("unknown"))
    }
}
