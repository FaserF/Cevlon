// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import org.junit.Assert.assertFalse
import org.junit.Test

class CinemaMediaSessionBridgeTest {

    @Test
    fun dispatchMediaCommand_returnsFalseForUnknownOrWhenNoBridgeActive() {
        assertFalse(CinemaMediaSessionBridge.isActive())
        assertFalse(CinemaMediaSessionBridge.isPlaying())
        assertFalse(CinemaMediaSessionBridge.dispatchMediaCommand("unknown_action"))
        assertFalse(CinemaMediaSessionBridge.dispatchMediaCommand("pause"))
        assertFalse(CinemaMediaSessionBridge.dispatchMediaCommand("seek_delta", deltaMs = 5_000L))
    }
}
