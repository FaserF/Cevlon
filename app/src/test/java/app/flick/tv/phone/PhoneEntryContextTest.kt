// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.phone

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneEntryContextTest {
    @Test
    fun `system home mode activates when launched as home or holding default role`() {
        assertEquals(PhoneEntryMode.SYSTEM_HOME, resolvePhoneEntryMode(launchedAsHomeCategory = true, isDefaultHomeRoleHeld = false))
        assertEquals(PhoneEntryMode.SYSTEM_HOME, resolvePhoneEntryMode(launchedAsHomeCategory = false, isDefaultHomeRoleHeld = true))
        assertEquals(PhoneEntryMode.SYSTEM_HOME, resolvePhoneEntryMode(launchedAsHomeCategory = true, isDefaultHomeRoleHeld = true))
    }

    @Test
    fun `app hub mode activates when launched as regular app from another launcher`() {
        assertEquals(PhoneEntryMode.APP_HUB, resolvePhoneEntryMode(launchedAsHomeCategory = false, isDefaultHomeRoleHeld = false))
    }
}
