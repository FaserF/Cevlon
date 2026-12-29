// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import app.flick.tv.home.SetupStep
import app.flick.tv.home.resolveBackSetupStep
import app.flick.tv.home.resolveNextSetupStep
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.tvshell.SetupCompletionChannel
import de.faserf.tvshell.TvModeSelectionPolicy
import de.faserf.tvshell.TvOperatingMode
import org.junit.Assert.assertEquals
import org.junit.Test

class CastOnlyAndShareHandoffTest {
    @Test
    fun `setup wizard transitions through mode choice before ready`() {
        assertEquals(SetupStep.MODE_CHOICE, resolveNextSetupStep(SetupStep.PAIR_HUB))
        assertEquals(SetupStep.READY, resolveNextSetupStep(SetupStep.MODE_CHOICE))
        assertEquals(SetupStep.MODE_CHOICE, resolveBackSetupStep(SetupStep.READY))
    }

    @Test
    fun `auto mode policy defaults to cast only for zero touch and full tv for remote`() {
        assertEquals(
            TvOperatingMode.CAST_ONLY,
            TvModeSelectionPolicy.resolveFinalMode(null, false, SetupCompletionChannel.PHONE_QR_ZERO_TOUCH),
        )
        assertEquals(
            TvOperatingMode.FULL_TV,
            TvModeSelectionPolicy.resolveFinalMode(null, true, SetupCompletionChannel.LOCAL_REMOTE),
        )
    }

    @Test
    fun `share parser routes youtube and spotify links to native cast kinds`() {
        val yt = HandoffShareParser.parseSharedText("Watch this https://youtu.be/dQw4w9WgXcQ", "My Video")
        assertEquals(HandoffContentKind.VIDEO_YOUTUBE, yt.kind)
        assertEquals("dQw4w9WgXcQ", yt.videoId)

        val sp = HandoffShareParser.parseSharedText("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC")
        assertEquals(HandoffContentKind.MUSIC_AUDIO, sp.kind)
        assertEquals("spotify", sp.provider)
    }

    @Test
    fun `resolved primary hub url prefers active media hub over stale legacy hermes hub`() {
        val cfg = de.faserf.common.FaserfRuntimeConfig(
            mediaHubPublicUrl = "https://hub.example.test/",
            mediaHubUrl = "http://hub.local:8198/",
            hermesHubEnabled = true,
            hermesHubUrl = "https://stale.example.test",
        )
        assertEquals("https://hub.example.test", cfg.resolvedPrimaryHubUrl)

        val localOnly = cfg.copy(mediaHubPublicUrl = "")
        assertEquals("http://hub.local:8198", localOnly.resolvedPrimaryHubUrl)

        val disabledHermes = de.faserf.common.FaserfRuntimeConfig(
            hermesHubEnabled = false,
            hermesHubUrl = "https://stale.example.test",
            hermesUrl = "https://fallback.example.test/",
        )
        assertEquals("https://fallback.example.test", disabledHermes.resolvedPrimaryHubUrl)
    }

    @Test
    fun `manifest declares shizuku provider and api permission`() {
        val candidates = listOf(
            java.io.File("src/main/AndroidManifest.xml"),
            java.io.File("app/src/main/AndroidManifest.xml"),
        )
        val xml = candidates.first { it.isFile }.readText(Charsets.UTF_8)
        assert(xml.contains("rikka.shizuku.ShizukuProvider")) { "Missing ShizukuProvider" }
        assert(xml.contains("moe.shizuku.manager.permission.API_V23")) { "Missing Shizuku manager permission" }
        assert(xml.contains("CevlonMediaRoute2ProviderService")) { "Missing MediaRoute2ProviderService" }
        assert(xml.contains("BIND_MEDIA_ROUTE_2_SERVICE")) { "Missing BIND_MEDIA_ROUTE_2_SERVICE" }
    }

    @Test
    fun `native virtual app cast router honors android defaults and custom overrides`() {
        val prefs = de.faserf.cast.receivers.ProtocolTargetPreferences()
        assertEquals(
            de.faserf.cast.receivers.VirtualAppCastTarget.VIDEO_HUB,
            de.faserf.cast.receivers.NativeVirtualAppCastRouter.resolveTarget(
                de.faserf.cast.receivers.IncomingExternalCastEvent.PlayYouTubeVideo("abc123"),
                prefs,
            ),
        )
        assertEquals(
            de.faserf.cast.receivers.VirtualAppCastTarget.MUSIC_HUB,
            de.faserf.cast.receivers.NativeVirtualAppCastRouter.resolveTarget(
                de.faserf.cast.receivers.IncomingExternalCastEvent.PlayUrl("dlna_dmr", "http://example.invalid/a.flac"),
                prefs,
            ),
        )
        val override = prefs.copy(dlnaTarget = de.faserf.cast.receivers.VirtualAppCastTarget.CINEMA)
        assertEquals(
            de.faserf.cast.receivers.VirtualAppCastTarget.CINEMA,
            de.faserf.cast.receivers.NativeVirtualAppCastRouter.resolveTarget(
                de.faserf.cast.receivers.IncomingExternalCastEvent.PlayUrl("dlna_dmr", "http://example.invalid/a.flac"),
                override,
            ),
        )
    }

    @Test
    fun `media route2 bridge stores enabled toggles and callbacks cleanly`() {
        var selected: Pair<String, String>? = null
        var volume = -1
        var released = false
        CevlonMediaRoute2Bridge.outputSwitcherEnabledProvider = { true }
        CevlonMediaRoute2Bridge.hardwareVolumeEnabledProvider = { true }
        CevlonMediaRoute2Bridge.onSelectTarget = { id, name -> selected = id to name }
        CevlonMediaRoute2Bridge.onSetVolume = { volume = it }
        CevlonMediaRoute2Bridge.onReleaseSession = { released = true }

        CevlonMediaRoute2Bridge.onSelectTarget("tv-1", "Living TV")
        CevlonMediaRoute2Bridge.onSetVolume(65)
        CevlonMediaRoute2Bridge.onReleaseSession()

        assertEquals("tv-1" to "Living TV", selected)
        assertEquals(65, volume)
        assertEquals(true, released)
        assertEquals(true, CevlonMediaRoute2Bridge.outputSwitcherEnabledProvider())
    }

    @Test
    fun `android external cast host exposes empty default state and closes cleanly`() {
        val host = AndroidExternalCastHost(
            deviceNameProvider = { "Test TV" },
            onEvent = {},
        )
        AndroidExternalCastHost.activeInstance = host
        assertEquals("", AndroidExternalCastHost.activeInstance?.youtubePairingCode?.value)
        assertEquals(emptyList<String>(), AndroidExternalCastHost.activeInstance?.pairedYoutubeClients?.value)
        host.close()
        assertEquals(null, AndroidExternalCastHost.activeInstance)
    }
}
