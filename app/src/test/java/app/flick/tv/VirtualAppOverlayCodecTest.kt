// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class VirtualAppOverlayCodecTest {
    private fun roundTrip(overlay: EcosystemOverlay): EcosystemOverlay {
        val spec = VirtualAppOverlayCodec.toLaunchSpec(overlay)
        assertNotNull("Expected launch spec for $overlay", spec)
        return VirtualAppOverlayCodec.overlayForSurface(spec!!.surfaceId, spec.sectionId, spec.extras)
    }

    @Test
    fun `round trips all payload-bearing virtual app overlays without dropping fields`() {
        val cases = listOf(
            EcosystemOverlay.Shorts(initialUrlOrId = "dQw4w9WgXcQ", initialProvider = "youtube", initialTab = "feed"),
            EcosystemOverlay.Media(initialTab = "cinema", initialItemId = "jf-123", serverId = "srv-1", initialVideoId = "vid-9"),
            EcosystemOverlay.Video(initialVideoId = "abcDEF12345", finishOnEnded = true),
            EcosystemOverlay.MessagingHub(initialThreadId = "thread-42"),
            EcosystemOverlay.GoogleHome(initialFocusId = "light.kitchen", initialKind = "device"),
            EcosystemOverlay.StoreAndPlugins(
                initialTab = "official",
                initialAppId = "org.example.app",
                initialPluginSlug = "media-hub",
                initialInstallRepoUrl = "https://github.com/example/plugin",
            ),
            EcosystemOverlay.VirtualAndroid(initialPackage = "com.example.pkg", initialTab = "apps"),
            EcosystemOverlay.Agents(entryId = "entry-7", sessionId = "sess-9"),
            EcosystemOverlay.NexScore(initialGameId = "volleyball", initialRoomCode = "ABCD"),
            EcosystemOverlay.SwitchCraft(initialQuery = "msi", initialRoute = "discover"),
            EcosystemOverlay.Transit(initialTab = "departures", initialStation = "8000105", initialFrom = "A", initialTo = "B"),
            EcosystemOverlay.PcRemote(host = "workstation.local"),
            EcosystemOverlay.AiNotificationHub(initialClusterKey = "cluster-1"),
            EcosystemOverlay.LauncherSettings(initialSectionId = "section_video_bridge", initialEntryId = "entry_backend"),
        )
        for (original in cases) {
            assertEquals(original, roundTrip(original))
        }
    }

    @Test
    fun `cinema overlay maps into media cinema tab with item and server ids`() {
        val decoded = roundTrip(EcosystemOverlay.Cinema(initialItemId = "movie-55", serverId = "srv-main"))
        assertEquals(
            EcosystemOverlay.Media(initialTab = "cinema", initialItemId = "movie-55", serverId = "srv-main"),
            decoded,
        )
    }

    @Test
    fun `in-launcher system modals return null launch spec`() {
        assertNull(VirtualAppOverlayCodec.toLaunchSpec(EcosystemOverlay.None))
        assertNull(VirtualAppOverlayCodec.toLaunchSpec(EcosystemOverlay.LauncherThreeWay))
        assertNull(VirtualAppOverlayCodec.toLaunchSpec(EcosystemOverlay.SetupWizard))
        assertNull(VirtualAppOverlayCodec.toLaunchSpec(EcosystemOverlay.QrSsoLogin))
        assertNull(VirtualAppOverlayCodec.toLaunchSpec(EcosystemOverlay.UpdateAvailable))
        assertNull(VirtualAppOverlayCodec.toLaunchSpec(EcosystemOverlay.WallpaperAndStyle))
    }
}
