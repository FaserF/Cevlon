// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.phone

import org.junit.Assert.assertEquals
import org.junit.Test

class PixelHomeReturnAndPredictivePeekTest {
    @Test
    fun backTargetPrioritizesPopupOverFolderSheetDrawerAndPage() {
        assertEquals(
            PhoneBackTarget.POPUP,
            resolvePhoneBackTarget(true, true, true, true, true, 1, 0),
        )
        assertEquals(
            PhoneBackTarget.FOLDER,
            resolvePhoneBackTarget(false, true, true, true, true, 1, 0),
        )
        assertEquals(
            PhoneBackTarget.SHEET,
            resolvePhoneBackTarget(false, false, true, true, true, 1, 0),
        )
        assertEquals(
            PhoneBackTarget.DRAWER_OR_SEARCH,
            resolvePhoneBackTarget(false, false, false, true, true, 1, 0),
        )
        assertEquals(
            PhoneBackTarget.EDIT_OR_RESIZE,
            resolvePhoneBackTarget(false, false, false, false, true, 1, 0),
        )
        assertEquals(
            PhoneBackTarget.NON_HOME_PAGE,
            resolvePhoneBackTarget(false, false, false, false, false, 2, 0),
        )
        assertEquals(
            PhoneBackTarget.NONE,
            resolvePhoneBackTarget(false, false, false, false, false, 0, 0),
        )
    }
}
