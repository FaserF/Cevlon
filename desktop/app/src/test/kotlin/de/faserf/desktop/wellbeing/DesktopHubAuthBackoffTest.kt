// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.wellbeing

import de.faserf.desktop.dnd.DesktopDndCoordinator
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopHubAuthBackoffTest {
    @Test
    fun wellbeingCoordinator_skipsBlankTokenAndBacksOffOn401UntilTokenRotatesOrExpires() {
        val coord = DesktopWellbeingCoordinator(
            hubUrlProvider = { "http://localhost:8090" },
            hubTokenProvider = { "" },
        )
        val t0 = 1_000_000L
        assertFalse(coord.canCallAuthenticatedHub("", "tok1", t0))
        assertFalse(coord.canCallAuthenticatedHub("http://localhost:8090", "", t0))
        assertTrue(coord.canCallAuthenticatedHub("http://localhost:8090", "tok1", t0))

        coord.recordHubAuthStatus(401, "tok1", t0)
        assertFalse(coord.canCallAuthenticatedHub("http://localhost:8090", "tok1", t0 + 1_000L))
        assertTrue(coord.canCallAuthenticatedHub("http://localhost:8090", "tok2", t0 + 1_000L))

        coord.recordHubAuthStatus(403, "tok2", t0 + 2_000L)
        assertFalse(coord.canCallAuthenticatedHub("http://localhost:8090", "tok2", t0 + 3_000L))
        assertTrue(
            coord.canCallAuthenticatedHub(
                "http://localhost:8090",
                "tok2",
                t0 + 2_000L + DesktopWellbeingCoordinator.AUTH_BACKOFF_MS,
            ),
        )

        coord.recordHubAuthStatus(200, "tok2", t0 + 5_000L)
        assertTrue(coord.canCallAuthenticatedHub("http://localhost:8090", "tok2", t0 + 5_001L))
    }

    @Test
    fun dndCoordinator_skipsBlankTokenAndBacksOffOn401UntilTokenRotatesOrExpires() {
        val coord = DesktopDndCoordinator(
            hubBaseUrlProvider = { "http://localhost:8090" },
            hubTokenProvider = { "" },
            syncEnabledProvider = { false },
        )
        try {
            val t0 = 2_000_000L
            assertFalse(coord.canCallAuthenticatedHub("", "tok1", t0))
            assertFalse(coord.canCallAuthenticatedHub("http://localhost:8090", "", t0))
            assertTrue(coord.canCallAuthenticatedHub("http://localhost:8090", "tok1", t0))

            coord.recordHubAuthStatus(401, "tok1", t0)
            assertFalse(coord.canCallAuthenticatedHub("http://localhost:8090", "tok1", t0 + 1_000L))
            assertTrue(coord.canCallAuthenticatedHub("http://localhost:8090", "tok2", t0 + 1_000L))

            coord.recordHubAuthStatus(403, "tok2", t0 + 2_000L)
            assertFalse(coord.canCallAuthenticatedHub("http://localhost:8090", "tok2", t0 + 3_000L))
            assertTrue(
                coord.canCallAuthenticatedHub(
                    "http://localhost:8090",
                    "tok2",
                    t0 + 2_000L + DesktopDndCoordinator.AUTH_BACKOFF_MS,
                ),
            )

            coord.recordHubAuthStatus(200, "tok2", t0 + 5_000L)
            assertTrue(coord.canCallAuthenticatedHub("http://localhost:8090", "tok2", t0 + 5_001L))
        } finally {
            coord.close()
        }
    }
}
