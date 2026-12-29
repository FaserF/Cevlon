// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.LiveActivityFreshnessPolicy
import de.faserf.cinemaproto.api.LibraryView
import de.faserf.cinemaproto.browse.CinemaLibraryViewFilter
import de.faserf.desktop.audio.DesktopSpectralBadgeFormatter
import de.faserf.desktop.state.ActiveRemoteSession
import de.faserf.desktop.state.DesktopHandoffBridge
import de.faserf.desktop.state.DesktopMiniBarTrack
import de.faserf.desktop.state.DesktopMusicController
import de.faserf.desktop.state.DesktopMusicDeepLinkKind
import de.faserf.desktop.state.DesktopMusicDeepLinkParser
import org.json.JSONArray
import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopSsotAlignmentTest {
    @Test
    fun activeRemoteSessionDefaultsToPaused() {
        val s = ActiveRemoteSession(
            targetId = "tv-1",
            targetName = "Living Room TV",
            protocol = HandoffProtocol.FASERF_PEER,
            title = "Track",
        )
        assertFalse(s.isPlaying)
    }

    @Test
    fun parseLiveActivitiesAppliesFreshnessSelfSuppressionAndLabelSanitization() {
        val nowMs = 2_000_000L
        val arr = JSONArray()
            // Self device -> dropped
            .put(JSONObject().put("device_id", "win-self").put("device_name", "Desktop").put("title", "Self").put("is_playing", true).put("updated_at_ms", nowMs))
            // Paused beyond 10m TTL -> dropped
            .put(JSONObject().put("device_id", "tv-old").put("device_name", "TV").put("title", "Stale").put("is_playing", false).put("updated_at_ms", nowMs - LiveActivityFreshnessPolicy.PAUSED_FRESHNESS_MS - 1_000L))
            // Inactive state -> dropped
            .put(JSONObject().put("device_id", "tv-idle").put("device_name", "TV").put("title", "Idle").put("state", "stopped").put("updated_at_ms", nowMs))
            // Active paused within 10m with duplicate "Device" app label + missing is_playing -> kept, defaults false, sanitized
            .put(JSONObject().put("device_id", "phone-1").put("device_name", "Device").put("app_label", "Device").put("title", "Song").put("updated_at_ms", nowMs - 60_000L))

        val parsed = DesktopHandoffBridge.parseLiveActivities(
            arr = arr,
            localDeviceId = "win-self",
            localDeviceName = "Desktop",
            nowMs = nowMs,
        )
        assertEquals(1, parsed.size)
        val rec = parsed.single()
        assertEquals("phone-1", rec.deviceId)
        assertEquals("Remote", rec.deviceName)
        assertEquals("", rec.appLabel)
        assertFalse(rec.isPlaying)
    }

    @Test
    fun cinemaLibraryViewFilterDropsVirtualAndNonVideoLibraries() {
        val raw = listOf(
            LibraryView("1", "srv-1", "Movies", "movies"),
            LibraryView("2", "srv-1", "Shows", "tvshows"),
            LibraryView("3", "srv-1", "Playlists", "playlists"),
            LibraryView("4", "srv-1", "Music", "music"),
            LibraryView("5", "srv-1", "Collections", "boxsets"),
            LibraryView("6", "srv-1", "Bücher und Mangas", "books"),
        )
        val filtered = CinemaLibraryViewFilter.filterVideoLibraries(raw)
        assertEquals(listOf("1", "2"), filtered.map { it.id })
    }

    @Test
    fun musicDeepLinkParserSupportsSpotifyAndYoutubeMusicLinks() {
        val track = DesktopMusicDeepLinkParser.parse("https://open.spotify.com/intl-de/track/abc123?si=xyz")
        assertNotNull(track)
        assertEquals("spotify", track.provider)
        assertEquals(DesktopMusicDeepLinkKind.TRACK, track.kind)
        assertEquals("abc123", track.id)

        val jam = DesktopMusicDeepLinkParser.parse("https://open.spotify.com/jam/jam999")
        assertNotNull(jam)
        assertEquals(DesktopMusicDeepLinkKind.JAM, jam.kind)

        val short = DesktopMusicDeepLinkParser.parse("https://spotify.link/abcXYZ")
        assertNotNull(short)
        assertEquals(DesktopMusicDeepLinkKind.SHORT_LINK, short.kind)

        val yt = DesktopMusicDeepLinkParser.parse("https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=RDAMVMabc")
        assertNotNull(yt)
        assertEquals("youtube_music", yt.provider)
        assertEquals(DesktopMusicDeepLinkKind.TRACK, yt.kind)
        assertEquals("dQw4w9WgXcQ", yt.id)

        assertNull(DesktopMusicDeepLinkParser.parse("just a normal search query"))
    }

    @Test
    fun musicControllerPlayNextAndAddAllToQueueMaintainOrder() {
        val ctl = DesktopMusicController()
        val a = DesktopMiniBarTrack("a", "A", "Art")
        val b = DesktopMiniBarTrack("b", "B", "Art")
        val c = DesktopMiniBarTrack("c", "C", "Art")
        val d = DesktopMiniBarTrack("d", "D", "Art")
        ctl.playTrack(a, listOf(a, b))
        ctl.playNext(c)
        assertEquals(listOf("a", "c", "b"), ctl.state.value.queue.map { it.id })
        ctl.addAllToQueue(listOf(b, d))
        assertEquals(listOf("a", "c", "b", "d"), ctl.state.value.queue.map { it.id })
    }

    @Test
    fun spectralBadgeFormatterDeduplicatesLabels() {
        assertEquals("LOCAL · Original", DesktopSpectralBadgeFormatter.format("", 0, "LOCAL · Original"))
        assertEquals("Hi-Res Verified · 24 kHz", DesktopSpectralBadgeFormatter.format("Hi-Res Verified", 24_000, "FLAC"))
        assertEquals("Lossless Verified · FLAC", DesktopSpectralBadgeFormatter.format("Lossless Verified", 0, "FLAC"))
        assertEquals("FLAC", DesktopSpectralBadgeFormatter.format("FLAC", 0, "FLAC"))
    }
}
