// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FaserfDirectMusicDepsTest {

    @Test
    fun canUseHubStreamResolve_allowsConfiguredHubWithoutAllowHubSync() {
        assertTrue(
            FaserfDirectMusicDeps.canUseHubStreamResolve(
                mediaHubConfigured = true,
                incognitoMode = false,
            ),
        )
    }

    @Test
    fun canUseHubStreamResolve_blocksUnconfiguredOrIncognito() {
        assertFalse(
            FaserfDirectMusicDeps.canUseHubStreamResolve(
                mediaHubConfigured = false,
                incognitoMode = false,
            ),
        )
        assertFalse(
            FaserfDirectMusicDeps.canUseHubStreamResolve(
                mediaHubConfigured = true,
                incognitoMode = true,
            ),
        )
    }
}
