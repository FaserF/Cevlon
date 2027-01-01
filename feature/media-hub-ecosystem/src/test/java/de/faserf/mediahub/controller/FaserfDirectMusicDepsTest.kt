// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import androidx.media3.common.PlaybackException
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

    @Test
    fun isNonRecoverableDeviceAudioError_stopsRetryAndSkipStormOnHardwareErrors() {
        assertTrue(isNonRecoverableDeviceAudioError(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED))
        assertTrue(isNonRecoverableDeviceAudioError(PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED))
        assertTrue(isNonRecoverableDeviceAudioError(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED))
        assertTrue(isNonRecoverableDeviceAudioError(PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED))
        assertFalse(isNonRecoverableDeviceAudioError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertFalse(isNonRecoverableDeviceAudioError(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
    }
}
