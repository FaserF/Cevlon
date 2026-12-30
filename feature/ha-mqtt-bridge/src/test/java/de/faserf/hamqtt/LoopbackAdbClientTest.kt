package de.faserf.hamqtt

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoopbackAdbClientTest {
    @Test
    fun buildDetachedSelfUpdateCommandQuotesAndSanitizes() {
        val cmd = LoopbackAdbClient.buildDetachedSelfUpdateCommand(
            remoteApkPath = "/data/local/tmp/faserf_update_123.apk",
            replace = true,
            relaunchComponent = "de.fabiseitz.launcher/app.flick.tv.MainActivity",
        )
        assertTrue(cmd.startsWith("nohup sh -c 'sleep 1; pm install -r -d \"/data/local/tmp/faserf_update_123.apk\""))
        assertTrue(cmd.contains("rm -f \"/data/local/tmp/faserf_update_123.apk\""))
        assertTrue(cmd.contains("am start -n 'de.fabiseitz.launcher/app.flick.tv.MainActivity'"))
        assertTrue(cmd.endsWith(" >/dev/null 2>&1 &"))
    }

    @Test
    fun buildDetachedSelfUpdateCommandOmitsRelaunchWhenNull() {
        val cmd = LoopbackAdbClient.buildDetachedSelfUpdateCommand(
            remoteApkPath = "/data/local/tmp/faserf_update_456.apk",
            replace = false,
            relaunchComponent = null,
        )
        assertTrue(cmd.contains("pm install  \"/data/local/tmp/faserf_update_456.apk\""))
        assertFalse(cmd.contains("am start"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun buildDetachedSelfUpdateCommandRejectsShellMetacharactersInComponent() {
        LoopbackAdbClient.buildDetachedSelfUpdateCommand(
            remoteApkPath = "/data/local/tmp/faserf_update_789.apk",
            replace = true,
            relaunchComponent = "pkg/act; rm -rf /",
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun buildDetachedSelfUpdateCommandRejectsUnsafeApkPath() {
        LoopbackAdbClient.buildDetachedSelfUpdateCommand(
            remoteApkPath = "/sdcard/foo.apk",
            replace = true,
            relaunchComponent = null,
        )
    }
}
