// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneWorkspaceEmptySpaceHitTest {

    private val items: List<PhoneGridItem> = listOf(
        PhoneGridItem.AppTile(
            id = "app-1",
            page = 0,
            cellX = 1,
            cellY = 2,
            packageName = "com.example.app",
        ),
        PhoneGridItem.SmartWidgetTile(
            id = "smart-1",
            page = 0,
            cellX = 0,
            cellY = 0,
            spanX = 4,
            spanY = 2,
            widgetId = "WEATHER",
        ),
        PhoneGridItem.WidgetTile(
            id = "os-1",
            page = 0,
            cellX = 0,
            cellY = 3,
            spanX = 4,
            spanY = 2,
            appWidgetId = 42,
            provider = "com.example/.ClockWidget",
        ),
    )

    @Test
    fun singleCellAppTileMatchesOnlyItsCell() {
        assertTrue(isOffsetOnOccupiedCell(Offset(150f, 250f), 100f, 100f, 4, 6, items))
        assertFalse(isOffsetOnOccupiedCell(Offset(50f, 250f), 100f, 100f, 4, 6, items))
        assertFalse(isOffsetOnOccupiedCell(Offset(250f, 250f), 100f, 100f, 4, 6, items))
    }

    @Test
    fun multiCellSmartAndOsWidgetsMatchAllCoveredCells() {
        // Smart widget covers x=0..3, y=0..1
        assertTrue(isOffsetOnOccupiedCell(Offset(0f, 0f), 100f, 100f, 4, 6, items))
        assertTrue(isOffsetOnOccupiedCell(Offset(399f, 199f), 100f, 100f, 4, 6, items))
        // OS widget covers x=0..3, y=3..4
        assertTrue(isOffsetOnOccupiedCell(Offset(10f, 300f), 100f, 100f, 4, 6, items))
        assertTrue(isOffsetOnOccupiedCell(Offset(350f, 490f), 100f, 100f, 4, 6, items))
        // Row 5 is empty across all columns
        assertFalse(isOffsetOnOccupiedCell(Offset(200f, 500f), 100f, 100f, 4, 6, items))
        assertFalse(isOffsetOnOccupiedCell(Offset(399f, 599f), 100f, 100f, 4, 6, items))
    }

    @Test
    fun boundaryAndOutOfBoundsCoordinatesAreClamped() {
        // Exact boundary belongs to the next cell
        assertFalse(isOffsetOnOccupiedCell(Offset(0f, 200f), 100f, 100f, 4, 6, items))
        assertTrue(isOffsetOnOccupiedCell(Offset(100f, 200f), 100f, 100f, 4, 6, items))
        assertFalse(isOffsetOnOccupiedCell(Offset(200f, 200f), 100f, 100f, 4, 6, items))
        // Negative clamps to (0,0) which is occupied by smart widget
        assertTrue(isOffsetOnOccupiedCell(Offset(-10f, -10f), 100f, 100f, 4, 6, items))
        // Beyond bottom-right clamps to (3,5) which is empty
        assertFalse(isOffsetOnOccupiedCell(Offset(999f, 999f), 100f, 100f, 4, 6, items))
    }

    @Test
    fun invalidGridDimensionsReturnFalse() {
        assertFalse(isOffsetOnOccupiedCell(Offset(50f, 50f), 0f, 100f, 4, 6, items))
        assertFalse(isOffsetOnOccupiedCell(Offset(50f, 50f), 100f, -1f, 4, 6, items))
        assertFalse(isOffsetOnOccupiedCell(Offset(50f, 50f), 100f, 100f, 0, 6, items))
        assertFalse(isOffsetOnOccupiedCell(Offset(50f, 50f), 100f, 100f, 4, 0, items))
    }
}
