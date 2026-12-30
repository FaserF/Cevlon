// SPDX-License-Identifier: MIT
package app.flick.tv.phone.search

import app.flick.tv.EcosystemOverlay
import app.flick.tv.phone.PhoneQsbAiTarget
import app.flick.tv.phone.PhoneSmartWidgetContext
import app.flick.tv.phone.PhoneSystemActions
import app.flick.tv.phone.routeSmartWidgetTap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSearchActionsTest {
    @Test
    fun `hermes target stays hermes when configured`() {
        assertEquals(
            PhoneQsbAiTarget.HERMES_AI,
            PhoneSystemActions.resolveEffectiveAiTarget(
                target = PhoneQsbAiTarget.HERMES_AI,
                hermesConfigured = true,
                preferGeminiFallback = false,
            ),
        )
        assertEquals(
            PhoneQsbAiTarget.HERMES_AI,
            PhoneSystemActions.resolveEffectiveAiTarget(
                target = PhoneQsbAiTarget.HERMES_AI,
                hermesConfigured = true,
                preferGeminiFallback = true,
            ),
        )
    }

    @Test
    fun `hermes target falls back to google ai search when unconfigured by default`() {
        assertEquals(
            PhoneQsbAiTarget.GOOGLE_AI_SEARCH,
            PhoneSystemActions.resolveEffectiveAiTarget(
                target = PhoneQsbAiTarget.HERMES_AI,
                hermesConfigured = false,
                preferGeminiFallback = false,
            ),
        )
    }

    @Test
    fun `hermes target falls back to gemini when unconfigured and gemini preferred`() {
        assertEquals(
            PhoneQsbAiTarget.GEMINI_APP,
            PhoneSystemActions.resolveEffectiveAiTarget(
                target = PhoneQsbAiTarget.HERMES_AI,
                hermesConfigured = false,
                preferGeminiFallback = true,
            ),
        )
    }

    @Test
    fun `explicit google ai search and gemini targets ignore hermes configuration`() {
        for (configured in listOf(false, true)) {
            for (preferGemini in listOf(false, true)) {
                assertEquals(
                    PhoneQsbAiTarget.GOOGLE_AI_SEARCH,
                    PhoneSystemActions.resolveEffectiveAiTarget(
                        target = PhoneQsbAiTarget.GOOGLE_AI_SEARCH,
                        hermesConfigured = configured,
                        preferGeminiFallback = preferGemini,
                    ),
                )
                assertEquals(
                    PhoneQsbAiTarget.GEMINI_APP,
                    PhoneSystemActions.resolveEffectiveAiTarget(
                        target = PhoneQsbAiTarget.GEMINI_APP,
                        hermesConfigured = configured,
                        preferGeminiFallback = preferGemini,
                    ),
                )
            }
        }
    }

    @Test
    fun `routeSmartWidgetTap dispatches all wired callbacks`() {
        val hits = mutableListOf<String>()
        val overlays = mutableListOf<EcosystemOverlay>()
        val ctx = PhoneSmartWidgetContext(
            onOpenSmartHome = { hits += "smart_home" },
            onOpenMediaPlayer = { hits += "media_player" },
            onOpenHermes = { hits += "hermes" },
            onOpenDiscover = { hits += "discover" },
            onOpenOverlay = { overlays += it },
        )
        routeSmartWidgetTap("HOME_CONTROLS", ctx)
        routeSmartWidgetTap("MEDIA_NOW_PLAYING", ctx)
        routeSmartWidgetTap("HERMES_AI", ctx)
        routeSmartWidgetTap("WEATHER", ctx)
        routeSmartWidgetTap("LIVE_UPDATES", ctx)
        assertEquals(listOf("smart_home", "media_player", "hermes", "discover"), hits)
        assertTrue(overlays.single() is EcosystemOverlay.AiNotificationHub)
    }
}
