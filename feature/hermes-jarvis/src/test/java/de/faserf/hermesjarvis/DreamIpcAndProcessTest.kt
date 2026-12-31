// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import de.faserf.common.DirectAmbilightPalette
import de.faserf.common.DreamNowPlayingSnapshot
import de.faserf.wallpaperstyle.MediaPlaybackStatus
import de.faserf.wallpaperstyle.MediaWallpaperSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DreamIpcAndProcessTest {
    @Test
    fun `manifest keeps DreamService and DreamActivity in main process for API 30 compatibility`() {
        val manifest = File("src/main/AndroidManifest.xml")
        if (!manifest.exists()) return
        val xml = manifest.readText(Charsets.UTF_8)
        val idx = xml.indexOf("de.faserf.hermesjarvis.HermesTvDreamService")
        assertTrue("HermesTvDreamService declaration missing", idx >= 0)
        val block = xml.substring(idx, (idx + 350).coerceAtMost(xml.length))
        assertFalse("HermesTvDreamService must not split into :dream (breaks API 30 DreamActivity)", block.contains("""android:process=":dream""""))

        val actIdx = xml.indexOf("android.service.dreams.DreamActivity")
        assertTrue("DreamActivity declaration missing", actIdx >= 0)
        val actBlock = xml.substring(actIdx, (actIdx + 250).coerceAtMost(xml.length))
        assertFalse("DreamActivity must not declare android:process=\":dream\"", actBlock.contains("""android:process=":dream""""))

        val chgIdx = xml.indexOf("de.faserf.hermesjarvis.HermesChargingAmbientDreamService")
        assertTrue("HermesChargingAmbientDreamService declaration missing", chgIdx >= 0)
        val chgBlock = xml.substring(chgIdx, (chgIdx + 300).coerceAtMost(xml.length))
        assertFalse("HermesChargingAmbientDreamService must not declare android:process=\":dream\"", chgBlock.contains("""android:process=":dream""""))
    }

    @Test
    fun `manifest declares android speech metadata for HermesRecognitionService`() {
        val manifest = File("src/main/AndroidManifest.xml")
        if (!manifest.exists()) return
        val xml = manifest.readText(Charsets.UTF_8)
        val idx = xml.indexOf("de.faserf.hermesjarvis.assistant.HermesRecognitionService")
        assertTrue("HermesRecognitionService declaration missing", idx >= 0)
        val block = xml.substring(idx, (idx + 400).coerceAtMost(xml.length))
        assertTrue("HermesRecognitionService must declare android.speech meta-data", block.contains("""android:name="android.speech""""))
        assertTrue("HermesRecognitionService meta-data must point to @xml/hermes_recognition_service", block.contains("@xml/hermes_recognition_service"))
        assertTrue("hermes_recognition_service.xml resource missing", File("src/main/res/xml/hermes_recognition_service.xml").exists())
    }

    @Test
    fun `now playing map round trips across json`() {
        val input = mapOf(
            MediaWallpaperSource.INTEGRATED_MUSIC to DreamNowPlayingSnapshot(
                title = "Midnight City",
                artist = "M83",
                album = "Hurry Up",
                artworkUrl = "https://example.invalid/art.jpg",
                lyricLine = "Waiting in a car",
                positionMs = 42_000L,
                durationMs = 240_000L,
                isPlaying = true,
                source = MediaWallpaperSource.INTEGRATED_MUSIC,
                playbackStatus = MediaPlaybackStatus.PLAYING,
                accentArgb = 0xFF33AA55.toInt(),
                updatedAtMs = 1_700_000_000_000L,
            ),
        )
        val encoded = DreamIpcBridge.encodeNowPlayingMap(input)
        val decoded = DreamIpcBridge.decodeNowPlayingMap(encoded)
        assertNotNull(decoded)
        val out = decoded!![MediaWallpaperSource.INTEGRATED_MUSIC]!!
        assertEquals("Midnight City", out.title)
        assertEquals("M83", out.artist)
        assertEquals("Waiting in a car", out.lyricLine)
        assertEquals(42_000L, out.positionMs)
        assertEquals(0xFF33AA55.toInt(), out.accentArgb)
        assertTrue(out.isPlaying)
    }

    @Test
    fun `palette round trips across json`() {
        val p = DirectAmbilightPalette("screensaver", 0x112233, 0x445566, 0x778899, 0xAABBCC, 0.75f, 8.0, 999L)
        val decoded = DreamIpcBridge.decodePalette(DreamIpcBridge.encodePalette(p))
        assertNotNull(decoded)
        assertEquals("screensaver", decoded!!.source)
        assertEquals(0x112233, decoded.dominantRgb)
        assertEquals(0x445566, decoded.leftRgb)
        assertEquals(0.75f, decoded.brightnessScale, 0.001f)
        assertEquals(8.0, decoded.transitionSeconds, 0.001)
    }

    @Test
    fun `exit scheduler terminates after grace window and cancels on reattach`() {
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        var killed = false
        var active = false
        val scheduler = DreamProcessExitScheduler(
            graceMs = 5_000L,
            schedulePost = { d, r -> scheduled.add(d to r) },
            cancelPost = { r -> scheduled.removeAll { it.second === r } },
            isDreamActive = { active },
            terminateProcess = { killed = true },
        )

        scheduler.onAttached()
        scheduler.onDestroyed()
        assertEquals(1, scheduled.size)
        assertEquals(5_000L, scheduled.first().first)
        assertFalse(killed)

        // Re-attaching cancels the pending exit
        scheduler.onAttached()
        assertTrue(scheduled.isEmpty())

        // Destroying again schedules exit; executing it terminates process
        scheduler.onDestroyed()
        assertEquals(1, scheduled.size)
        scheduled.first().second.run()
        assertTrue(killed)
    }

    @Test
    fun `exit guard never terminates main process`() {
        assertFalse(DreamIpcBridge.shouldTerminateDreamProcess(isMainProc = true, processName = "de.fabiseitz.launcher"))
        assertFalse(DreamIpcBridge.shouldTerminateDreamProcess(isMainProc = true, processName = "de.fabiseitz.launcher:dream"))
        assertFalse(DreamIpcBridge.shouldTerminateDreamProcess(isMainProc = false, processName = "de.fabiseitz.launcher"))
        assertFalse(DreamIpcBridge.shouldTerminateDreamProcess(isMainProc = false, processName = ""))
        assertTrue(DreamIpcBridge.shouldTerminateDreamProcess(isMainProc = false, processName = "de.fabiseitz.launcher:dream"))
    }
}
