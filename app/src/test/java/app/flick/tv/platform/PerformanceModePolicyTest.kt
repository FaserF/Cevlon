// SPDX-License-Identifier: MIT
package app.flick.tv.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerformanceModePolicyTest {
    @Test
    fun `manual overrides win over hardware detection`() {
        assertTrue(
            PerformanceModePolicy.isLowEndEffective(
                mode = PerformanceMode.PERFORMANCE,
                isLowRamDevice = false,
                totalMemBytes = 16_000_000_000L,
                isTv = false,
                isArm32Only = false,
            ),
        )
        assertFalse(
            PerformanceModePolicy.isLowEndEffective(
                mode = PerformanceMode.STANDARD,
                isLowRamDevice = true,
                totalMemBytes = 940_000_000L,
                isTv = true,
                isArm32Only = true,
            ),
        )
    }

    @Test
    fun `auto enables low-end mode for low-ram, at most 2_5GB, and arm32 TVs`() {
        // Schlafzimmer TV profile (~918MB, arm32 TV)
        assertTrue(PerformanceModePolicy.isLowEndEffective(PerformanceMode.AUTO, true, 962_000_000L, true, true))
        assertTrue(PerformanceModePolicy.isLowEndEffective(PerformanceMode.AUTO, false, 2_000_000_000L, false, false))
        assertTrue(PerformanceModePolicy.isLowEndEffective(PerformanceMode.AUTO, false, 4_000_000_000L, true, true))
        // Modern phone / 64-bit TV profile
        assertFalse(PerformanceModePolicy.isLowEndEffective(PerformanceMode.AUTO, false, 12_000_000_000L, false, false))
        assertFalse(PerformanceModePolicy.isLowEndEffective(PerformanceMode.AUTO, false, 4_000_000_000L, true, false))
    }

    @Test
    fun `wire parsing and resource budgets scale with low-end state`() {
        assertEquals(PerformanceMode.PERFORMANCE, PerformanceMode.fromWire("performance"))
        assertEquals(PerformanceMode.STANDARD, PerformanceMode.fromWire("STANDARD"))
        assertEquals(PerformanceMode.AUTO, PerformanceMode.fromWire("unknown"))
        assertEquals(2, PerformanceModePolicy.recommendedCoilParallelism(true))
        assertEquals(4, PerformanceModePolicy.recommendedCoilParallelism(false))
        assertEquals(0.10, PerformanceModePolicy.recommendedCoilCachePercent(true), 0.0001)
        assertEquals(0.22, PerformanceModePolicy.recommendedCoilCachePercent(false), 0.0001)
        assertEquals(1, PerformanceModePolicy.recommendedKeepAliveTabs(true))
        assertEquals(2, PerformanceModePolicy.recommendedKeepAliveTabs(false))
    }
}
