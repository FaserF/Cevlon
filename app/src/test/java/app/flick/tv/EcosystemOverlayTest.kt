// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EcosystemOverlayTest {
    @Test
    fun floatingMiniPlayerHiddenInMediaMusicAndFullApps() {
        val hidden = listOf(
            EcosystemOverlay.None,
            EcosystemOverlay.Music,
            EcosystemOverlay.Media(),
            EcosystemOverlay.Cinema(),
            EcosystemOverlay.MediaHub,
            EcosystemOverlay.Video(),
            EcosystemOverlay.Shorts(),
            EcosystemOverlay.StreamingHub,
            EcosystemOverlay.VirtualApp("demo"),
            EcosystemOverlay.HermesAgent,
            EcosystemOverlay.Agents(),
            EcosystemOverlay.MessagingHub(),
            EcosystemOverlay.GoogleHome(),
            EcosystemOverlay.VirtualAndroid(),
            EcosystemOverlay.NexScore(),
            EcosystemOverlay.SwitchCraft(),
            EcosystemOverlay.HaHybridApp("demo"),
            EcosystemOverlay.Transit(),
            EcosystemOverlay.DbfDepartures,
            EcosystemOverlay.RoutineStudio,
            EcosystemOverlay.StoreAndPlugins(),
            EcosystemOverlay.TvRemote,
            EcosystemOverlay.PcRemote(),
        )
        for (overlay in hidden) {
            assertFalse("Expected floating mini-player hidden for $overlay", overlay.showsFloatingMiniPlayer)
        }
    }

    @Test
    fun floatingMiniPlayerAllowedOnLauncherSettingsPanels() {
        val allowed = listOf(
            EcosystemOverlay.LauncherSettings(),
            EcosystemOverlay.WallpaperAndStyle,
            EcosystemOverlay.HomeChannelsManager(),
            EcosystemOverlay.IntegrationsHub,
            EcosystemOverlay.PrivateDns,
            EcosystemOverlay.Tailscale,
            EcosystemOverlay.NotificationBlocker,
            EcosystemOverlay.AiNotificationHub(),
            EcosystemOverlay.PwaManager,
            EcosystemOverlay.HaAppBuilder,
        )
        for (overlay in allowed) {
            assertTrue("Expected floating mini-player allowed for $overlay", overlay.showsFloatingMiniPlayer)
            assertTrue("Expected floating remote allowed for $overlay", overlay.allowsFloatingRemote)
        }
    }

    @Test
    fun floatingRemoteSuppressedInFullAppsAndAllowedOnHome() {
        assertTrue(EcosystemOverlay.None.allowsFloatingRemote)
        assertFalse(EcosystemOverlay.Music.allowsFloatingRemote)
        assertFalse(EcosystemOverlay.Media().allowsFloatingRemote)
        assertFalse(EcosystemOverlay.MediaHub.allowsFloatingRemote)
        assertFalse(EcosystemOverlay.Cinema().allowsFloatingRemote)
        assertFalse(EcosystemOverlay.Video().allowsFloatingRemote)
        assertFalse(EcosystemOverlay.VirtualApp("demo").allowsFloatingRemote)
    }
}
