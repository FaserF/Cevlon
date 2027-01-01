// SPDX-License-Identifier: MIT
package app.flick.tv.ambilight

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class AmbilightIpcBridgeTest {
    @Before
    fun setUp() {
        AmbilightIpcBridge.resetForTests()
    }

    @Test
    fun markStoppedAndResetClearRemoteRunning() {
        assertFalse(AmbilightIpcBridge.remoteRunning)
        AmbilightIpcBridge.markStopped()
        assertFalse(AmbilightIpcBridge.remoteRunning)
        AmbilightIpcBridge.resetForTests()
        assertFalse(AmbilightIpcBridge.remoteRunning)
    }

    @Test
    fun recordConfigIfChangedDeduplicatesAndResetsOnStop() {
        assertTrue(AmbilightIpcBridge.recordConfigIfChanged(paused = null, slowPollMode = false, targetFps = null))
        assertFalse(AmbilightIpcBridge.recordConfigIfChanged(paused = null, slowPollMode = false, targetFps = null))
        assertTrue(AmbilightIpcBridge.recordConfigIfChanged(paused = null, slowPollMode = true, targetFps = null))
        assertFalse(AmbilightIpcBridge.recordConfigIfChanged(paused = null, slowPollMode = true, targetFps = null))
        assertTrue(AmbilightIpcBridge.recordConfigIfChanged(paused = true, slowPollMode = true, targetFps = null))
        assertFalse(AmbilightIpcBridge.recordConfigIfChanged(paused = true, slowPollMode = true, targetFps = null))
        AmbilightIpcBridge.markStopped()
        assertTrue(AmbilightIpcBridge.recordConfigIfChanged(paused = true, slowPollMode = true, targetFps = null))
        AmbilightIpcBridge.resetForTests()
        assertTrue(AmbilightIpcBridge.recordConfigIfChanged(paused = true, slowPollMode = true, targetFps = null))
    }

    @Test
    fun manifestIsolatesAmbilightServiceAndPermissionActivity() {
        val manifest = File("src/main/AndroidManifest.xml")
        if (!manifest.exists()) return
        val xml = manifest.readText(Charsets.UTF_8)

        val svcIdx = xml.indexOf(".ambilight.ScreenCaptureService")
        assertTrue("ScreenCaptureService missing", svcIdx >= 0)
        val svcBlock = xml.substring(svcIdx, (svcIdx + 200).coerceAtMost(xml.length))
        assertTrue("ScreenCaptureService must run in :ambilight", svcBlock.contains("""android:process=":ambilight""""))

        val actIdx = xml.indexOf(".ambilight.CapturePermissionActivity")
        assertTrue("CapturePermissionActivity missing", actIdx >= 0)
        val actBlock = xml.substring(actIdx, (actIdx + 200).coerceAtMost(xml.length))
        assertTrue("CapturePermissionActivity must run in :ambilight", actBlock.contains("""android:process=":ambilight""""))
    }
}
