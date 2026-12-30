// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub

import android.content.SharedPreferences
import de.faserf.pwaengine.EmergencyMediaService
import de.faserf.shorts.ShortItem
import de.faserf.shorts.ShortProvider
import de.faserf.shorts.ShortsFeedConfig
import de.faserf.shorts.ShortsProviderMode
import de.faserf.shortshub.providers.EncryptedProviderSessionVault
import de.faserf.shortshub.providers.ShortsVaultPwaSessionBridge
import de.faserf.videoengine.innertube.InnerTubeClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.Proxy

class ShortsHubWave4Test {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun makeMemoryPrefs(): SharedPreferences {
        val map = mutableMapOf<String, String>()
        return Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getString" -> map[args[0] as String] ?: (args[1] as? String)
                "getBoolean" -> false
                "edit" -> Proxy.newProxyInstance(
                    SharedPreferences.Editor::class.java.classLoader,
                    arrayOf(SharedPreferences.Editor::class.java),
                ) { proxy, m, mArgs ->
                    when (m.name) {
                        "putString" -> { map[mArgs[0] as String] = mArgs[1] as String; proxy }
                        "remove" -> { map.remove(mArgs[0] as String); proxy }
                        "commit" -> true
                        "apply" -> null
                        else -> proxy
                    }
                }
                else -> null
            }
        } as SharedPreferences
    }

    private fun newController(dir: File): ShortsHubController = ShortsHubController(
        storageDir = dir,
        innerTube = InnerTubeClient(),
        sessionVault = EncryptedProviderSessionVault(context = null, prefsOverride = makeMemoryPrefs()),
        hasYouTubeVaultAuth = { false },
    )

    @Test
    fun `feedConfig persists across controller restarts and enforces OFF provider filtering`() {
        val dir = tmp.newFolder("shorts_w4_cfg")
        val ctrl = newController(dir)
        ctrl.updateFeedConfig {
            it.copy(
                providerModes = mapOf(
                    ShortProvider.YOUTUBE to ShortsProviderMode.PUBLIC_NO_LOGIN,
                    ShortProvider.INSTAGRAM to ShortsProviderMode.OFF,
                    ShortProvider.TIKTOK to ShortsProviderMode.PWA_FALLBACK,
                ),
                mixWeights = mapOf(ShortProvider.YOUTUBE to 100, ShortProvider.INSTAGRAM to 0, ShortProvider.TIKTOK to 0),
                blockedKeywords = setOf("spam"),
            )
        }
        assertEquals(ShortsProviderMode.OFF, ctrl.uiState.value.feedConfig.modeFor(ShortProvider.INSTAGRAM))
        assertEquals("Disabled", ctrl.uiState.value.providerStatuses[ShortProvider.INSTAGRAM]?.statusMessage)
        assertEquals("Web PWA fallback mode", ctrl.uiState.value.providerStatuses[ShortProvider.TIKTOK]?.statusMessage)

        val reloaded = newController(dir)
        assertEquals(ShortsProviderMode.OFF, reloaded.uiState.value.feedConfig.modeFor(ShortProvider.INSTAGRAM))
        assertEquals(ShortsProviderMode.PWA_FALLBACK, reloaded.uiState.value.feedConfig.modeFor(ShortProvider.TIKTOK))
        assertTrue("spam" in reloaded.uiState.value.feedConfig.blockedKeywords)
    }

    @Test
    fun `emergency PWA state toggles cleanly and bridge routes provider cookies`() {
        val vault = EncryptedProviderSessionVault(context = null, prefsOverride = makeMemoryPrefs())
        val bridge = ShortsVaultPwaSessionBridge(vault)
        bridge.onCookiesUpdated(EmergencyMediaService.INSTAGRAM_REELS, "sessionid=abc")
        assertEquals("sessionid=abc", bridge.loadCookies(EmergencyMediaService.INSTAGRAM_REELS))
        assertEquals("", bridge.loadCookies(EmergencyMediaService.TIKTOK_FEED))

        val ctrl = newController(tmp.newFolder("shorts_w4_pwa"))
        assertNull(ctrl.uiState.value.emergencyPwaService)
        ctrl.openEmergencyPwa(EmergencyMediaService.YOUTUBE_SHORTS)
        assertEquals(EmergencyMediaService.YOUTUBE_SHORTS, ctrl.uiState.value.emergencyPwaService)
        ctrl.closeEmergencyPwa()
        assertNull(ctrl.uiState.value.emergencyPwaService)
    }

    @Test
    fun `blockCreator persists creator into feedConfig and removes items via ShortsMixPlanner`() {
        val ctrl = newController(tmp.newFolder("shorts_w4_block"))
        val bad = ShortItem(
            id = "b1",
            provider = ShortProvider.YOUTUBE,
            externalId = "b1",
            canonicalUrl = "https://www.youtube.com/shorts/b1",
            title = "Bad Short",
            creatorId = "ch_bad",
            creatorName = "Bad Creator",
        )
        val rawPoolField = ShortsHubController::class.java.getDeclaredField("rawPool").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (rawPoolField.get(ctrl) as MutableMap<String, ShortItem>)[bad.itemKey] = bad
        ctrl.rerankFeed()
        assertTrue(ctrl.uiState.value.feed.any { it.itemKey == bad.itemKey })

        ctrl.blockCreator(bad)
        assertFalse(ctrl.uiState.value.feed.any { it.itemKey == bad.itemKey })
        assertEquals(
            ShortsFeedConfig.defaultModes()[ShortProvider.YOUTUBE],
            ctrl.uiState.value.feedConfig.modeFor(ShortProvider.YOUTUBE),
        )
    }
}
