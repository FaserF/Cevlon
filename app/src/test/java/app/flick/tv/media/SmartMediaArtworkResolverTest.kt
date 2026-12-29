// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import de.faserf.common.FaserfRuntimeConfig
import de.faserf.designsystem.media.MediaControlKind
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.NowPlayingSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartMediaArtworkResolverTest {
    @Test
    fun tier1DirectUrlAllowsValidHttpsAndRejectsEmpty() {
        val valid = NowPlayingEnvelope(
            source = NowPlayingSource.MUSIC,
            title = "Track",
            artworkUrl = "https://cdn.example.org/cover.jpg",
        )
        assertEquals("https://cdn.example.org/cover.jpg", SmartMediaArtworkLookup.resolveDirectUrl(valid))

        val empty = NowPlayingEnvelope(source = NowPlayingSource.MUSIC, title = "Track", artworkUrl = "")
        assertNull(SmartMediaArtworkLookup.resolveDirectUrl(empty))
    }

    @Test
    fun tier3DeterministicUrlsBuildForJellyfinAndYouTube() {
        val cfg = FaserfRuntimeConfig(
            jellyfinUrl = "http://jellyfin.local:8096/",
            jellyfinApiKey = "demo-key",
        )
        val cinema = NowPlayingEnvelope(
            source = NowPlayingSource.CINEMA,
            title = "Movie",
            mediaId = "abc123",
        )
        val jellyUrl = SmartMediaArtworkLookup.buildDeterministicUrl(cinema, cfg)
        assertEquals(
            "http://jellyfin.local:8096/Items/abc123/Images/Primary?fillWidth=600&quality=88&api_key=demo-key",
            jellyUrl,
        )

        val yt = NowPlayingEnvelope(
            source = NowPlayingSource.VIDEO,
            title = "Clip",
            mediaId = "dQw4w9WgXcQ",
        )
        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
            SmartMediaArtworkLookup.buildDeterministicUrl(yt, cfg),
        )
    }

    @Test
    fun upgradesItunesArtworkResolution() {
        assertEquals(
            "https://is1-ssl.mzstatic.com/image/thumb/abc/600x600bb.jpg",
            SmartMediaArtworkLookup.upgradeItunesArtworkUrl(
                "https://is1-ssl.mzstatic.com/image/thumb/abc/100x100bb.jpg",
            ),
        )
    }

    @Test
    fun unifiedEnvelopeClassifiesControlKindForAllSources() {
        val envSpotify = buildUnifiedNowPlayingEnvelope(
            musicUi = null,
            videoUi = null,
            cinema = CinemaPlaybackSnapshot(),
            systemMedia = de.faserf.hamqtt.ActiveMediaSnapshot(
                state = "playing",
                title = "Song",
                artist = "Artist",
                packageName = "com.spotify.music",
            ),
        )
        assertEquals(MediaControlKind.MUSIC, envSpotify.controlKind)
        assertTrue(envSpotify.canHandoff)

        val envCinema = buildUnifiedNowPlayingEnvelope(
            musicUi = null,
            videoUi = null,
            cinema = CinemaPlaybackSnapshot(
                active = true,
                mediaId = "item-1",
                title = "Dune",
                isPlaying = false,
                durationMs = 9_000_000L,
            ),
            systemMedia = de.faserf.hamqtt.ActiveMediaSnapshot(),
        )
        assertEquals(MediaControlKind.MOVIE_SERIES, envCinema.controlKind)
        assertTrue(envCinema.canDismiss)
        assertTrue(envCinema.isRetained)

        val envLive = buildUnifiedNowPlayingEnvelope(
            musicUi = null,
            videoUi = null,
            cinema = CinemaPlaybackSnapshot(),
            systemMedia = de.faserf.hamqtt.ActiveMediaSnapshot(
                state = "playing",
                title = "ARD HD",
                packageName = "de.waipu.tv",
            ),
        )
        assertEquals(MediaControlKind.LIVE_TV, envLive.controlKind)
        assertEquals(false, envLive.canSeek)
    }
}
