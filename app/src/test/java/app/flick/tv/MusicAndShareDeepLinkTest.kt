// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import app.flick.tv.cast.HandoffShareParser
import de.faserf.cast.handoff.HandoffContentKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicAndShareDeepLinkTest {
    @Test
    fun parsesSpotifyTrackAndIntlTrackLinks() {
        val plain = HttpDeepLinkParser.parseHttpDeepLink("https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT")
        assertNotNull(plain)
        assertEquals("music", plain!!.target)
        assertEquals("4cOdK2wGLETKBW3PvgPWqT", plain.trackId)

        val intl = HttpDeepLinkParser.parseHttpDeepLink("https://open.spotify.com/intl-de/track/4cOdK2wGLETKBW3PvgPWqT")
        assertNotNull(intl)
        assertEquals("music", intl!!.target)
        assertEquals("4cOdK2wGLETKBW3PvgPWqT", intl.trackId)
    }

    @Test
    fun parsesSpotifyShortLinksJamAndSocialSession() {
        val short1 = HttpDeepLinkParser.parseHttpDeepLink("https://spotify.link/abc123XYZ")
        assertEquals("music", short1?.target)
        assertEquals("abc123XYZ", short1?.trackId)

        val short2 = HttpDeepLinkParser.parseHttpDeepLink("https://spoti.fi/abc123")
        assertEquals("music", short2?.target)
        assertEquals("abc123", short2?.trackId)

        val jam = HttpDeepLinkParser.parseHttpDeepLink("https://open.spotify.com/jam/jam123")
        assertEquals("music", jam?.target)
        assertEquals("jam123", jam?.trackId)

        val social = HttpDeepLinkParser.parseHttpDeepLink("https://open.spotify.com/socialsession/sess456")
        assertEquals("music", social?.target)
        assertEquals("sess456", social?.trackId)
    }

    @Test
    fun parsesYouTubeMusicWatchPlaylistAndBrowse() {
        val watch = HttpDeepLinkParser.parseHttpDeepLink("https://music.youtube.com/watch?v=K4DyBUG242c")
        assertEquals("music", watch?.target)
        assertEquals("K4DyBUG242c", watch?.trackId)

        val playlist = HttpDeepLinkParser.parseHttpDeepLink("https://music.youtube.com/playlist?list=PL123")
        assertEquals("music", playlist?.target)
        assertEquals("PL123", playlist?.trackId)

        val browse = HttpDeepLinkParser.parseHttpDeepLink("https://music.youtube.com/browse/MPREb_123")
        assertEquals("music", browse?.target)
        assertEquals("MPREb_123", browse?.trackId)
    }

    @Test
    fun parsesSpotifyUrisAndSharedJamText() {
        val track = HandoffShareParser.parseSharedText("spotify:track:4cOdK2wGLETKBW3PvgPWqT")
        assertEquals(HandoffContentKind.MUSIC_AUDIO, track.kind)
        assertEquals("4cOdK2wGLETKBW3PvgPWqT", track.itemId)

        val playlist = HandoffShareParser.parseSharedText("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M")
        assertEquals(HandoffContentKind.MUSIC_AUDIO, playlist.kind)
        assertEquals("37i9dQZF1DXcBWIGoYBM5M", playlist.itemId)

        val extracted = HttpDeepLinkParser.extractFirstRoutableUrl("Join my Jam! https://open.spotify.com/jam/jam123")
        assertEquals("https://open.spotify.com/jam/jam123", extracted)

        val sharedJam = HandoffShareParser.parseSharedText("Join my Jam! https://open.spotify.com/jam/jam123")
        assertEquals(HandoffContentKind.MUSIC_AUDIO, sharedJam.kind)
        assertEquals("jam123", sharedJam.itemId)
        assertTrue(sharedJam.webUrl?.contains("open.spotify.com/jam/jam123") == true)
    }
}
