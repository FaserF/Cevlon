// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSessionExclusionPolicyTest {
    @Test
    fun excludesWhatsAppVariantsRegardlessOfMetadata() {
        assertTrue(MediaSessionExclusionPolicy.shouldExclude("com.whatsapp", "Voice message", "Alex"))
        assertTrue(MediaSessionExclusionPolicy.shouldExclude("com.whatsapp.w4b", "Song Title", "Artist", "Album"))
        assertTrue(MediaSessionExclusionPolicy.shouldExclude("com.whatsapp.clone", "", ""))
    }

    @Test
    fun excludesTelegramVoiceAndVideoMessagesAcrossLocalesAndForks() {
        val packages = listOf(
            "org.telegram.messenger",
            "org.telegram.messenger.web",
            "org.telegram.messenger.beta",
            "org.telegram.plus",
            "org.thunderdog.challegram",
            "tw.nekomimi.nekogram",
            "com.radolyn.ayugram",
            "uz.unnarsx.cherrygram",
        )
        for (pkg in packages) {
            assertTrue("blank metadata $pkg", MediaSessionExclusionPolicy.shouldExclude(pkg, "", "", ""))
            assertTrue("en voice $pkg", MediaSessionExclusionPolicy.shouldExclude(pkg, "Voice message", "Max"))
            assertTrue("de voice $pkg", MediaSessionExclusionPolicy.shouldExclude(pkg, "Sprachnachricht", "Max"))
            assertTrue("de video $pkg", MediaSessionExclusionPolicy.shouldExclude(pkg, "Videonachricht", "Max"))
            assertTrue("round video $pkg", MediaSessionExclusionPolicy.shouldExclude(pkg, "Round video", "Max"))
            assertTrue("audio $pkg", MediaSessionExclusionPolicy.shouldExclude(pkg, "Audio", "Max"))
            assertTrue("app subtitle $pkg", MediaSessionExclusionPolicy.shouldExclude(pkg, "Max Mustermann", "Telegram"))
            assertTrue("blank subtitle $pkg", MediaSessionExclusionPolicy.shouldExclude(pkg, "Max Mustermann", ""))
        }
    }

    @Test
    fun excludesTelegramSenderWithTimestampSubtitles() {
        val subtitles = listOf(
            "14:23",
            "2:05 PM",
            "Heute um 14:23",
            "Gestern, 09:11",
            "Today at 14:23",
            "Yesterday",
            "at 14:23",
            "um 08:45",
            "vor 5 Min.",
            "5 min ago",
            "29.12.2026",
            "12/30/2026, 14:23",
            "Dec 30",
            "30. Dez.",
        )
        for (sub in subtitles) {
            assertTrue(
                "Expected excluded for subtitle='$sub'",
                MediaSessionExclusionPolicy.shouldExclude("org.telegram.messenger", "Max Mustermann", sub, ""),
            )
        }
    }

    @Test
    fun preservesRealTelegramMusicTracks() {
        assertFalse(
            MediaSessionExclusionPolicy.shouldExclude(
                packageName = "org.telegram.messenger",
                title = "Midnight City",
                artist = "M83",
                album = "Hurry Up, We're Dreaming",
            ),
        )
        assertFalse(
            MediaSessionExclusionPolicy.shouldExclude(
                packageName = "org.telegram.messenger",
                title = "Track",
                artist = "At The Drive-In",
                album = "",
            ),
        )
        assertFalse(
            MediaSessionExclusionPolicy.shouldExclude(
                packageName = "tw.nekomimi.nekogram",
                title = "Voice message",
                artist = "Artist",
                album = "Single Album",
            ),
        )
    }

    @Test
    fun neverExcludesRegularMediaAppsOrBlankPackage() {
        assertFalse(MediaSessionExclusionPolicy.shouldExclude("", "Voice message", "Max"))
        assertFalse(MediaSessionExclusionPolicy.shouldExclude("com.spotify.music", "Voice Message", "Artist"))
        assertFalse(MediaSessionExclusionPolicy.shouldExclude("org.jellyfin.androidtv", "Sprachnachricht", ""))
        assertFalse(MediaSessionExclusionPolicy.shouldExclude("com.google.android.youtube", "Audio", "Channel"))
    }
}
