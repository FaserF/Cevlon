package app.flick.tv.wallpaper

import app.flick.tv.profiles.Profile
import app.flick.tv.settings.LauncherSettings
import app.flick.tv.settings.SettingsCodec
import org.junit.Assert.*
import org.junit.Test

class BuiltInWallpapersTest {
    @Test fun includedWallpapersHaveDistinctStableNamesAndResourceUris() {
        assertEquals(3, BuiltInWallpapers.items.size)
        assertEquals(listOf("cevlon-tv", "cevlon-phone-home", "cevlon-phone-lock"), BuiltInWallpapers.items.map { it.id })
        assertEquals(3, BuiltInWallpapers.items.map { it.uri }.distinct().size)
        assertTrue(BuiltInWallpapers.items.all { it.title.isNotBlank() && it.drawable != 0 })
        assertEquals(
            "android.resource://${app.flick.tv.BuildConfig.APPLICATION_ID}/drawable/cevlon_tv_default",
            BuiltInWallpapers.defaultTv.uri,
        )
        assertEquals(
            "android.resource://${app.flick.tv.BuildConfig.APPLICATION_ID}/drawable/cevlon_phone_home",
            BuiltInWallpapers.defaultPhoneHome.uri,
        )
        assertEquals(
            "android.resource://${app.flick.tv.BuildConfig.APPLICATION_ID}/drawable/cevlon_phone_lock",
            BuiltInWallpapers.defaultPhoneLock.uri,
        )
    }

    @Test fun legacyBuiltInWallpaperMigratesToCevlonDefault() {
        val legacy = "android.resource://app.flick/drawable/flick_petal_nocturne"
        val current = BuiltInWallpapers.defaultTv.uri
        assertEquals(current, BuiltInWallpapers.find(legacy)?.uri)
        val settings = LauncherSettings(profiles = listOf(Profile("home", "Home", wallpaperUri = legacy)))
        assertEquals(current, SettingsCodec.readStored(SettingsCodec.write(settings)).profiles.single().wallpaperUri)
    }

    @Test fun resourceAccessIsLimitedToTheIncludedWallpapers() {
        for (wallpaper in BuiltInWallpapers.items) assertTrue(validWallpaperPhotoUri(wallpaper.uri))
        for (uri in listOf(
            "android.resource://another.app/drawable/cevlon_tv_default",
            "android.resource://app.flick/raw/private",
            "android.resource://app.flick/drawable/not_included",
            "android.resource://app.flick/1234",
            BuiltInWallpapers.items.first().uri + "?other=true",
            BuiltInWallpapers.items.first().uri + "#fragment",
            "file:///data/private/image.jpg",
        )) assertFalse(uri, validWallpaperPhotoUri(uri))
    }

    @Test fun resourceUrisCannotBeSubmittedAsRemotePhotoUrls() {
        for (wallpaper in BuiltInWallpapers.items) assertFalse(validOnlinePhotoUrl(wallpaper.uri))
        assertTrue(validWallpaperPhotoUri("https://images.example.test/scene.jpg"))
        assertTrue(validWallpaperPhotoUri("content://photos.example.test/document/42"))
        assertFalse(validWallpaperPhotoUri("https://name:password@images.example.test/scene.jpg"))
    }

    @Test fun aSelectedBuiltInProfileWallpaperRoundTripsAcrossUpdates() {
        val selected = BuiltInWallpapers.defaultPhoneLock
        val settings = LauncherSettings(profiles = listOf(Profile("home", "Home", wallpaperUri = selected.uri)))
        assertEquals(settings, SettingsCodec.readStored(SettingsCodec.write(settings)))
        assertEquals(selected.title, photoSourceLabel(selected.uri))
    }

    @Test fun freshInstallDefaultsPerDeviceTypeWithoutAFileGrant() {
        val tvInitial = BuiltInWallpapers.initialSettings(isTv = true)
        assertNull(tvInitial.folderUri)
        assertEquals(1, tvInitial.photos.size)
        assertEquals("cevlon-tv", BuiltInWallpapers.find(tvInitial.photos.single().uri)?.id)

        val phoneInitial = BuiltInWallpapers.initialSettings(isTv = false)
        assertNull(phoneInitial.folderUri)
        assertEquals(1, phoneInitial.photos.size)
        assertEquals("cevlon-phone-home", BuiltInWallpapers.find(phoneInitial.photos.single().uri)?.id)
    }
}
