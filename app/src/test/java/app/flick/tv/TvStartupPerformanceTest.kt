// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.app.Application
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.test.core.app.ApplicationProvider
import app.flick.tv.apps.AndroidCatalogue
import app.flick.tv.apps.TvAndPhoneDiskArtworkCache
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.ModularMediaNavConfig
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TvStartupPerformanceTest {

    @Test
    fun isPluginActiveByConfigMirrorsRuntimeDefaultsWithoutKeystore() {
        val cfg = FaserfRuntimeConfig(
            tvHomeTabEnabled = true,
            tvHermesTabEnabled = false,
            agyPluginEnabled = false,
            mediaHubNativeEnabled = true,
            modularNav = ModularMediaNavConfig(
                moviesTabEnabled = false,
                seriesTabEnabled = false,
                collectionsTabEnabled = false,
                seerrTabEnabled = true,
                liveTvTabEnabled = false,
            ),
        )
        assertTrue(EcosystemGlueHelpers.isPluginActiveByConfig("homeassistant", cfg, ambilightEnabled = false))
        assertFalse(EcosystemGlueHelpers.isPluginActiveByConfig("hermes-ai", cfg, ambilightEnabled = false))
        assertFalse(EcosystemGlueHelpers.isPluginActiveByConfig("antigravity", cfg, ambilightEnabled = false))
        assertTrue(EcosystemGlueHelpers.isPluginActiveByConfig("media-hub", cfg, ambilightEnabled = false))
        assertFalse(EcosystemGlueHelpers.isPluginActiveByConfig("jellyfin", cfg, ambilightEnabled = false))
        assertTrue(EcosystemGlueHelpers.isPluginActiveByConfig("seerr", cfg, ambilightEnabled = false))
        assertFalse(EcosystemGlueHelpers.isPluginActiveByConfig("ambilight-spatial", cfg, ambilightEnabled = false))
        assertTrue(EcosystemGlueHelpers.isPluginActiveByConfig("ambilight-spatial", cfg, ambilightEnabled = true))
        assertTrue(EcosystemGlueHelpers.isPluginActiveByConfig("unknown-plugin", cfg, ambilightEnabled = false))
    }

    @Test
    fun readCachedMetadataDecodesOnlyPinnedPackages() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val pinnedPkg = "org.example.pinned"
        val offscreenPkg = "org.example.offscreen"
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val drawable = BitmapDrawable(app.resources, bmp)
        TvAndPhoneDiskArtworkCache.setPinnedPackages(setOf(pinnedPkg, offscreenPkg))
        TvAndPhoneDiskArtworkCache.putBlocking(app, pinnedPkg, 1L, 100L, drawable, isBanner = true)
        TvAndPhoneDiskArtworkCache.putBlocking(app, offscreenPkg, 1L, 100L, drawable, isBanner = true)

        val metaFile = File(app.filesDir, "app_catalogue_meta_v1.json")
        val arr = JSONArray()
            .put(JSONObject().put("p", pinnedPkg).put("n", "Pinned").put("b", true).put("vc", 1L).put("lut", 100L))
            .put(JSONObject().put("p", offscreenPkg).put("n", "Offscreen").put("b", true).put("vc", 1L).put("lut", 100L))
        metaFile.writeText(arr.toString(), Charsets.UTF_8)

        val catalogue = AndroidCatalogue(app)
        val entries = catalogue.readCachedMetadata(pinnedPackages = setOf(pinnedPkg))
        assertEquals(2, entries.size)
        val pinned = entries.first { it.packageName == pinnedPkg }
        val offscreen = entries.first { it.packageName == offscreenPkg }
        assertNotNull(pinned.artwork)
        assertNull(offscreen.artwork)
    }
}
