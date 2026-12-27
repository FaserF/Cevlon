// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import org.junit.Assert.assertEquals
import org.junit.Test

class SelfUpdateTriggerContractTest {
    @Test
    fun exposesExpectedAdbActionAndWorkerKeys() {
        assertEquals("de.faserf.cevlon.action.SELF_UPDATE", UpdateNotificationActionReceiver.ACTION_SELF_UPDATE)
        assertEquals("force", LauncherOtaBackgroundWorker.KEY_FORCE)
        assertEquals("bypass_cooldown", LauncherOtaBackgroundWorker.KEY_BYPASS_COOLDOWN)
        assertEquals("auto_install", LauncherOtaBackgroundWorker.KEY_AUTO_INSTALL)
        assertEquals("ignore_playback", LauncherOtaBackgroundWorker.KEY_IGNORE_PLAYBACK)
        assertEquals("self_update_status.json", LauncherOtaBackgroundWorker.STATUS_FILE_NAME)
    }
}
