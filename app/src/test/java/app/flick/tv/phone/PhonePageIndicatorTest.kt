// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import org.junit.Assert.assertEquals
import org.junit.Test

class PhonePageIndicatorTest {

    @Test
    fun resolvePageIndicatorIndexMapsAndClampsPositions() {
        assertEquals(0, resolvePageIndicatorIndex(xPx = 0f, widthPx = 200f, totalPages = 4))
        assertEquals(0, resolvePageIndicatorIndex(xPx = 49f, widthPx = 200f, totalPages = 4))
        assertEquals(1, resolvePageIndicatorIndex(xPx = 50f, widthPx = 200f, totalPages = 4))
        assertEquals(2, resolvePageIndicatorIndex(xPx = 120f, widthPx = 200f, totalPages = 4))
        assertEquals(3, resolvePageIndicatorIndex(xPx = 199f, widthPx = 200f, totalPages = 4))
        // Clamping out-of-bounds
        assertEquals(0, resolvePageIndicatorIndex(xPx = -25f, widthPx = 200f, totalPages = 4))
        assertEquals(3, resolvePageIndicatorIndex(xPx = 400f, widthPx = 200f, totalPages = 4))
        // Degenerate inputs
        assertEquals(0, resolvePageIndicatorIndex(xPx = 100f, widthPx = 0f, totalPages = 4))
        assertEquals(0, resolvePageIndicatorIndex(xPx = 100f, widthPx = -10f, totalPages = 4))
        assertEquals(0, resolvePageIndicatorIndex(xPx = 100f, widthPx = 200f, totalPages = 1))
    }

    @Test
    fun resolvePageIndicatorTapActionHandlesInactiveActiveAndSinglePage() {
        assertEquals(
            PageIndicatorTapAction.SelectPage(2),
            resolvePageIndicatorTapAction(tappedIndex = 2, currentIndex = 0, totalPages = 4, hasPageManager = true),
        )
        assertEquals(
            PageIndicatorTapAction.TogglePageManager,
            resolvePageIndicatorTapAction(tappedIndex = 1, currentIndex = 1, totalPages = 4, hasPageManager = true),
        )
        assertEquals(
            PageIndicatorTapAction.NoOp,
            resolvePageIndicatorTapAction(tappedIndex = 1, currentIndex = 1, totalPages = 4, hasPageManager = false),
        )
        assertEquals(
            PageIndicatorTapAction.TogglePageManager,
            resolvePageIndicatorTapAction(tappedIndex = 0, currentIndex = 0, totalPages = 1, hasPageManager = true),
        )
        assertEquals(
            PageIndicatorTapAction.NoOp,
            resolvePageIndicatorTapAction(tappedIndex = 0, currentIndex = 0, totalPages = 1, hasPageManager = false),
        )
    }
}
