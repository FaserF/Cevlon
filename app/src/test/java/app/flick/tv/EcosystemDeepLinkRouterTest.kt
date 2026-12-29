// SPDX-License-Identifier: MIT
package app.flick.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EcosystemDeepLinkRouterTest {
    @Test
    fun resolvesPublicAndPrivateAppLinks() {
        assertEquals("video", EcosystemDeepLinkRouter.resolveHttpTarget("youtube.com", ""))
        assertEquals("video", EcosystemDeepLinkRouter.resolveHttpTarget("www.youtube.com", ""))
        assertEquals("video", EcosystemDeepLinkRouter.resolveHttpTarget("youtu.be", ""))
        assertEquals("music", EcosystemDeepLinkRouter.resolveHttpTarget("open.spotify.com", ""))
        assertEquals("music", EcosystemDeepLinkRouter.resolveHttpTarget("music.youtube.com", ""))
        assertEquals("messaging_hub", EcosystemDeepLinkRouter.resolveHttpTarget("t.me", ""))
        assertEquals("messaging_hub", EcosystemDeepLinkRouter.resolveHttpTarget("wa.me", ""))
        assertEquals("cinema", EcosystemDeepLinkRouter.resolveHttpTarget("www.imdb.com", ""))
        assertEquals("cinema", EcosystemDeepLinkRouter.resolveHttpTarget("themoviedb.org", ""))
        assertEquals("settings", EcosystemDeepLinkRouter.resolveHttpTarget("ha.example.com", "example.com"))
        assertEquals("hermes", EcosystemDeepLinkRouter.resolveHttpTarget("hermes.example.com", "example.com"))
        assertEquals("music", EcosystemDeepLinkRouter.resolveHttpTarget("media.example.com", "example.com"))
        assertEquals("cinema", EcosystemDeepLinkRouter.resolveHttpTarget("my-jf.local", "", setOf("https://my-jf.local:8096")))
        assertNull(EcosystemDeepLinkRouter.resolveHttpTarget("unrelated.org", "example.com"))
    }

    @Test
    fun parsesJellyfinFragmentPathAndDirectPlayLinks() {
        val fragDetails = EcosystemDeepLinkRouter.parseHttpDeepLink(
            "https://jellyfin.example.com/web/index.html#!/details?id=abc123&serverId=srv1",
            privateBaseHost = "example.com",
        )
        assertNotNull(fragDetails)
        assertEquals("cinema", fragDetails!!.target)
        assertEquals("abc123", fragDetails.movieId)
        assertEquals("srv1", fragDetails.serverId)
        assertFalse(fragDetails.isDirectPlay)

        val altFrag = EcosystemDeepLinkRouter.parseHttpDeepLink(
            "https://jf.home.arpa/web/#/item?id=xyz789",
            extraJellyfinHosts = setOf("jf.home.arpa"),
        )
        assertNotNull(altFrag)
        assertEquals("cinema", altFrag!!.target)
        assertEquals("xyz789", altFrag.movieId)

        val hashDetails = EcosystemDeepLinkRouter.parseHttpDeepLink(
            "https://jf.home.arpa/web/#/details?id=def456",
            extraJellyfinHosts = setOf("https://jf.home.arpa:8096/"),
        )
        assertEquals("def456", hashDetails?.movieId)

        val itemsPath = EcosystemDeepLinkRouter.parseHttpDeepLink(
            "https://jf.home.arpa/Items/item999",
            extraJellyfinHosts = setOf("jf.home.arpa"),
        )
        assertEquals("cinema", itemsPath?.target)
        assertEquals("item999", itemsPath?.movieId)
        assertFalse(itemsPath!!.isDirectPlay)

        val directPlay = EcosystemDeepLinkRouter.parseHttpDeepLink(
            "https://jf.home.arpa/Items/item999/play",
            extraJellyfinHosts = setOf("jf.home.arpa"),
        )
        assertEquals("cinema", directPlay?.target)
        assertEquals("item999", directPlay?.movieId)
        assertTrue(directPlay!!.isDirectPlay)
    }

    @Test
    fun parsesShortsWithQueryParamsAndActionSendUrls() {
        val ytShort = EcosystemDeepLinkRouter.parseHttpDeepLink("https://youtube.com/shorts/dQw4w9WgXcQ?feature=share")
        assertEquals("shorts", ytShort?.target)
        assertEquals("dQw4w9WgXcQ", ytShort?.videoId)

        val mYtShort = EcosystemDeepLinkRouter.parseHttpDeepLink("https://m.youtube.com/shorts/AbCdEfGhIjK?si=123")
        assertEquals("shorts", mYtShort?.target)
        assertEquals("AbCdEfGhIjK", mYtShort?.videoId)

        val igReel = EcosystemDeepLinkRouter.parseHttpDeepLink("https://www.instagram.com/reels/C12345abc/?igsh=xyz")
        assertEquals("shorts", igReel?.target)
        assertEquals("C12345abc", igReel?.videoId)

        val tt = EcosystemDeepLinkRouter.parseHttpDeepLink("https://www.tiktok.com/@creator/video/7401234567890123456?is_from_webapp=1")
        assertEquals("shorts", tt?.target)
        assertEquals("7401234567890123456", tt?.videoId)

        assertEquals(
            "https://www.youtube.com/shorts/dQw4w9WgXcQ?feature=share",
            HttpDeepLinkParser.extractFirstRoutableUrl("Check this out: https://youtube.com/shorts/dQw4w9WgXcQ?feature=share!".replace("://youtube.com", "://www.youtube.com")),
        )
        assertEquals(
            "cevlon://shorts?id=dQw4w9WgXcQ",
            HttpDeepLinkParser.extractFirstRoutableUrl("Open cevlon://shorts?id=dQw4w9WgXcQ."),
        )
    }

    @Test
    fun parsesUpdatesDeepLinkQueryParams() {
        app.flick.tv.updates.UpdatesDeepLinkState.set("fleet", "1")
        assertEquals(1, app.flick.tv.updates.UpdatesDeepLinkState.pendingTabIndex)
        assertEquals(true, app.flick.tv.updates.UpdatesDeepLinkState.pendingFocusChangelog)
        app.flick.tv.updates.UpdatesDeepLinkState.consume()
        assertEquals(0, app.flick.tv.updates.UpdatesDeepLinkState.pendingTabIndex)
        assertEquals(false, app.flick.tv.updates.UpdatesDeepLinkState.pendingFocusChangelog)
        app.flick.tv.updates.UpdatesDeepLinkState.set("sources", "0")
        assertEquals(2, app.flick.tv.updates.UpdatesDeepLinkState.pendingTabIndex)
        assertEquals(false, app.flick.tv.updates.UpdatesDeepLinkState.pendingFocusChangelog)
        app.flick.tv.updates.UpdatesDeepLinkState.consume()
    }
}
