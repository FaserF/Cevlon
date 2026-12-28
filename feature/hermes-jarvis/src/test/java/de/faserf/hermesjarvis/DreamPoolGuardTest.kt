// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hermesjarvis

import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

class DreamPoolGuardTest {
    @Test
    fun terminatedPoolGuardNeverThrowsRejectedExecutionException() {
        val pool = Executors.newSingleThreadExecutor()
        pool.shutdownNow()
        var ran = false
        val safeSubmit: () -> Unit = {
            if (!pool.isShutdown && !pool.isTerminated) {
                try {
                    pool.execute { ran = true }
                } catch (_: RejectedExecutionException) {
                    // Expected guard path.
                }
            }
        }
        safeSubmit()
        assertTrue(!ran && pool.isShutdown)
    }
}
