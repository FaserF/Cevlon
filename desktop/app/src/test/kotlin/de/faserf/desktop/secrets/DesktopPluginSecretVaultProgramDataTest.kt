// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.secrets

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopPluginSecretVaultProgramDataTest {
    @Test
    fun detectsWindowsProgramDataPathsOnlyOnWindows() {
        assertTrue(isSharedProgramDataDir(Path.of("C:/ProgramData/FaserF/Cevlon"), osName = "Windows 11"))
        assertTrue(isSharedProgramDataDir(Path.of("D:\\ProgramData\\FaserF\\Cevlon"), osName = "Windows 10"))
        assertFalse(isSharedProgramDataDir(Path.of("C:/Profiles/demo/AppData/Roaming/FaserF/Cevlon"), osName = "Windows 11"))
        assertFalse(isSharedProgramDataDir(Path.of("/var/lib/programdata/cevlon"), osName = "Linux"))
    }
}
