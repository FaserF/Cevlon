// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun isSupportedAction_acceptsKnownTransportCommandsOnly() {
        assertTrue(CinemaMediaSessionBridge.isSupportedAction("play"))
        assertTrue(CinemaMediaSessionBridge.isSupportedAction("pause"))
        assertTrue(CinemaMediaSessionBridge.isSupportedAction("toggle"))
        assertTrue(CinemaMediaSessionBridge.isSupportedAction("seek"))
        assertTrue(CinemaMediaSessionBridge.isSupportedAction("seek_delta"))
        assertTrue(CinemaMediaSessionBridge.isSupportedAction("stop"))
        assertTrue(CinemaMediaSessionBridge.isSupportedAction("PLAY"))
        assertTrue(CinemaMediaSessionBridge.isSupportedAction("Pause"))
        assertTrue(CinemaMediaSessionBridge.isSupportedAction("SEEK_DELTA"))
        assertFalse(CinemaMediaSessionBridge.isSupportedAction("next"))
        assertFalse(CinemaMediaSessionBridge.isSupportedAction("unknown"))
    }
}
