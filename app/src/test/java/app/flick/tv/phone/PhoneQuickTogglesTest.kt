// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.phone

import android.content.Intent
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneQuickTogglesTest {
    @Test
    fun everyQuickToggleFallsBackToAndroidSettings() {
        for (id in PhoneQuickToggleId.entries) {
            val actions = PhoneQuickToggleController.resolveAndroidSettingsIntents(id)
            assertTrue("Expected non-empty settings intents for $id", actions.isNotEmpty())
            assertEquals("Expected ACTION_SETTINGS fallback for $id", Settings.ACTION_SETTINGS, actions.last())
        }
    }

    @Test
    fun quickToggleHoldPrefersDirectAndroidSettings() {
        assertEquals(Settings.ACTION_WIFI_SETTINGS, PhoneQuickToggleController.resolveAndroidSettingsIntents(PhoneQuickToggleId.WIFI).first())
        assertEquals(Settings.ACTION_BLUETOOTH_SETTINGS, PhoneQuickToggleController.resolveAndroidSettingsIntents(PhoneQuickToggleId.BLUETOOTH).first())
        assertEquals("android.settings.ZEN_MODE_SETTINGS", PhoneQuickToggleController.resolveAndroidSettingsIntents(PhoneQuickToggleId.DND).first())
        assertEquals(Settings.ACTION_DISPLAY_SETTINGS, PhoneQuickToggleController.resolveAndroidSettingsIntents(PhoneQuickToggleId.AUTO_ROTATE).first())
        assertEquals(Settings.ACTION_WIRELESS_SETTINGS, PhoneQuickToggleController.resolveAndroidSettingsIntents(PhoneQuickToggleId.PRIVATE_DNS).first())
    }

    @Test
    fun qsTilePreferencesRoutesEachTileToAndroidSettings() {
        assertEquals(Settings.ACTION_WIRELESS_SETTINGS, QsTilePreferencesRouter.resolveSettingsIntents("de.faserf.feature.privatedns.PrivateDnsTileService").first())
        assertEquals(Settings.ACTION_DISPLAY_SETTINGS, QsTilePreferencesRouter.resolveSettingsIntents("de.faserf.hermesjarvis.tiles.AodModeTileService").first())
        assertEquals(Settings.ACTION_VPN_SETTINGS, QsTilePreferencesRouter.resolveSettingsIntents("de.faserf.hermesjarvis.tiles.TailscaleOnDemandTileService").first())
        assertEquals(Settings.ACTION_CAST_SETTINGS, QsTilePreferencesRouter.resolveSettingsIntents("app.flick.tv.cast.CastToCevlonTileService").first())
        assertEquals(Settings.ACTION_SOUND_SETTINGS, QsTilePreferencesRouter.resolveSettingsIntents("de.faserf.hermesjarvis.tiles.MusicRecognitionTileService").first())
        assertEquals(
            listOf(Settings.ACTION_DISPLAY_SETTINGS, Intent.ACTION_SET_WALLPAPER, Settings.ACTION_SETTINGS),
            QsTilePreferencesRouter.resolveSettingsIntents("de.faserf.hermesjarvis.tiles.MediaWallpaperTileService"),
        )
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, QsTilePreferencesRouter.resolveSettingsIntents("de.faserf.hamqtt.AutomationQuickTile1Service").first())
        assertEquals(Settings.ACTION_SETTINGS, QsTilePreferencesRouter.resolveSettingsIntents("unknown.Tile").first())
    }
}
