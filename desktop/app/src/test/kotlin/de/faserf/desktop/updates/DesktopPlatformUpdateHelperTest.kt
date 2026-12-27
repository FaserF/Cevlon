// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.updates

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.file.Path

class DesktopPlatformUpdateHelperTest {
    private val sampleAssets = JSONArray().apply {
        put(JSONObject().put("name", "SHA256SUMS.txt"))
        put(JSONObject().put("name", "SmartHomeLauncher-windows-x64.exe"))
        put(JSONObject().put("name", "cevlon-launcher_0.10.0_amd64.deb"))
        put(JSONObject().put("name", "cevlon-launcher_0.10.0_arm64.deb"))
        put(JSONObject().put("name", "Cevlon-0.10.0-x86_64.AppImage"))
    }

    @Test
    fun selectsWindowsExeOnWindows() {
        val picked = DesktopPlatformUpdateHelper.selectAsset(sampleAssets, DesktopPlatformUpdateHelper.HostOs.WINDOWS, "amd64")
        assertEquals("SmartHomeLauncher-windows-x64.exe", picked?.optString("name"))
    }

    @Test
    fun selectsDebMatchingArchOnLinux() {
        val amd64 = DesktopPlatformUpdateHelper.selectAsset(sampleAssets, DesktopPlatformUpdateHelper.HostOs.LINUX, "amd64")
        val arm64 = DesktopPlatformUpdateHelper.selectAsset(sampleAssets, DesktopPlatformUpdateHelper.HostOs.LINUX, "arm64")
        assertEquals("cevlon-launcher_0.10.0_amd64.deb", amd64?.optString("name"))
        assertEquals("cevlon-launcher_0.10.0_arm64.deb", arm64?.optString("name"))
    }

    @Test
    fun fallsBackToAppImageWhenDebMissing() {
        val onlyAppImage = JSONArray().put(JSONObject().put("name", "Cevlon-0.10.0-x86_64.AppImage"))
        val picked = DesktopPlatformUpdateHelper.selectAsset(onlyAppImage, DesktopPlatformUpdateHelper.HostOs.LINUX, "amd64")
        assertEquals("Cevlon-0.10.0-x86_64.AppImage", picked?.optString("name"))
    }

    @Test
    fun returnsNullForUnsupportedOs() {
        assertNull(DesktopPlatformUpdateHelper.selectAsset(sampleAssets, DesktopPlatformUpdateHelper.HostOs.OTHER, "amd64"))
    }

    @Test
    fun buildsSudoAndPkexecDebCommands() {
        val deb = Path.of("/tmp/cevlon-launcher_0.10.0_amd64.deb")
        val (sudoCmd, sudoArgs) = DesktopPlatformUpdateHelper.buildInstallCommand(deb, silent = true, hasPasswordlessSudo = { true })
        assertEquals("sudo", sudoCmd.toString())
        assertEquals(listOf("-n", "dpkg", "-i", deb.toAbsolutePath().toString()), sudoArgs)

        val (pkCmd, pkArgs) = DesktopPlatformUpdateHelper.buildInstallCommand(deb, silent = true, hasPasswordlessSudo = { false })
        assertEquals("pkexec", pkCmd.toString())
        assertEquals(listOf("dpkg", "-i", deb.toAbsolutePath().toString()), pkArgs)
    }
}
