// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneWorkspaceDragOpsTest {
    @Test
    fun classifyCellDropHandlesEmptyCenterEdgeAndShortcut() {
        val targetApp = PhoneGridItem.AppTile("a2", "pkg.b", page = 0, cellX = 1, cellY = 0)
        val targetFolder = PhoneGridItem.FolderTile("f1", "Folder", listOf("pkg.c"), page = 0, cellX = 2, cellY = 0)
        val targetWidget = PhoneGridItem.WidgetTile("w1", 7, "pkg/.W", page = 0, cellX = 0, cellY = 2, spanX = 2, spanY = 2)

        assertEquals(DropIntent.MOVE_TO_EMPTY, PhoneWorkspaceDragOps.classifyCellDrop(0.5f, 0.5f, true, null))
        assertEquals(DropIntent.MERGE_FOLDER, PhoneWorkspaceDragOps.classifyCellDrop(0.5f, 0.5f, true, targetApp))
        assertEquals(DropIntent.MERGE_FOLDER, PhoneWorkspaceDragOps.classifyCellDrop(0.25f, 0.75f, true, targetFolder))
        assertEquals(DropIntent.SWAP_OR_SHIFT, PhoneWorkspaceDragOps.classifyCellDrop(0.1f, 0.5f, true, targetApp))
        assertEquals(DropIntent.SWAP_OR_SHIFT, PhoneWorkspaceDragOps.classifyCellDrop(0.9f, 0.5f, true, targetApp))
        assertEquals(DropIntent.SWAP_OR_SHIFT, PhoneWorkspaceDragOps.classifyCellDrop(0.5f, 0.5f, false, targetApp))
        assertEquals(DropIntent.SWAP_OR_SHIFT, PhoneWorkspaceDragOps.classifyCellDrop(0.5f, 0.5f, true, targetWidget))
    }

    @Test
    fun moveSwapOrMergeMovesToEmptyCell() {
        val a1 = PhoneGridItem.AppTile("a1", "pkg.a", page = 0, cellX = 0, cellY = 0)
        val state = PhoneWorkspaceState(1, listOf(a1))

        val moved = PhoneWorkspaceDragOps.moveSwapOrMerge(state, "a1", 0, 2, 3, cols = 4, rows = 5, preferFolderMerge = false)
        val res = moved.items.single()
        assertEquals(2, res.cellX)
        assertEquals(3, res.cellY)
    }

    @Test
    fun moveSwapOrMergeEdgeDropSwapsTwo1x1Tiles() {
        val a1 = PhoneGridItem.AppTile("a1", "pkg.a", page = 0, cellX = 0, cellY = 0)
        val a2 = PhoneGridItem.AppTile("a2", "pkg.b", page = 0, cellX = 1, cellY = 0)
        val state = PhoneWorkspaceState(1, listOf(a1, a2))

        val swapped = PhoneWorkspaceDragOps.moveSwapOrMerge(state, "a1", 0, 1, 0, cols = 4, rows = 5, preferFolderMerge = false)
        val afterA1 = swapped.items.first { it.id == "a1" }
        val afterA2 = swapped.items.first { it.id == "a2" }
        assertEquals(1 to 0, afterA1.cellX to afterA1.cellY)
        assertEquals(0 to 0, afterA2.cellX to afterA2.cellY)
    }

    @Test
    fun moveSwapOrMergeCenterDropCreatesAndExtendsFolder() {
        val a1 = PhoneGridItem.AppTile("a1", "pkg.a", page = 0, cellX = 0, cellY = 0)
        val a2 = PhoneGridItem.AppTile("a2", "pkg.b", page = 0, cellX = 1, cellY = 0)
        val a3 = PhoneGridItem.AppTile("a3", "pkg.c", page = 0, cellX = 2, cellY = 0)
        val state = PhoneWorkspaceState(1, listOf(a1, a2, a3))

        val merged = PhoneWorkspaceDragOps.moveSwapOrMerge(state, "a1", 0, 1, 0, cols = 4, rows = 5, preferFolderMerge = true)
        val folder = merged.items.filterIsInstance<PhoneGridItem.FolderTile>().single()
        assertEquals(listOf("pkg.b", "pkg.a"), folder.packages)

        val extended = PhoneWorkspaceDragOps.moveSwapOrMerge(merged, "a3", 0, 1, 0, cols = 4, rows = 5, preferFolderMerge = true)
        val folder2 = extended.items.filterIsInstance<PhoneGridItem.FolderTile>().single()
        assertEquals(listOf("pkg.b", "pkg.a", "pkg.c"), folder2.packages)
    }

    @Test
    fun moveSwapOrMergeAvoidsCorruptingMultiCellWidget() {
        val w1 = PhoneGridItem.WidgetTile("w1", 9, "pkg/.W", page = 0, cellX = 1, cellY = 1, spanX = 2, spanY = 2)
        val a1 = PhoneGridItem.AppTile("a1", "pkg.a", page = 0, cellX = 0, cellY = 0)
        val state = PhoneWorkspaceState(1, listOf(w1, a1))

        val next = PhoneWorkspaceDragOps.moveSwapOrMerge(state, "a1", 0, 1, 1, cols = 4, rows = 5, preferFolderMerge = false)
        val widgetAfter = next.items.filterIsInstance<PhoneGridItem.WidgetTile>().single()
        val appAfter = next.items.first { it.id == "a1" }

        assertEquals(1 to 1, widgetAfter.cellX to widgetAfter.cellY)
        assertTrue(PhoneWorkspaceOps.isAreaFree(listOf(widgetAfter), 0, appAfter.cellX, appAfter.cellY, 1, 1, 4, 5))
    }

    @Test
    fun reorderDockSlotSwapsAndClampsIndices() {
        val dock = listOf(
            PhoneDockItem.App("pkg.0"),
            PhoneDockItem.App("pkg.1"),
            PhoneDockItem.Empty,
            PhoneDockItem.App("pkg.3"),
        )
        val state = PhoneWorkspaceState(1, emptyList(), dock).normalized()

        val swapped = PhoneWorkspaceDragOps.reorderDockSlot(state, 0, 3, maxDockSlots = 4)
        assertEquals(PhoneDockItem.App("pkg.3"), swapped.dock[0])
        assertEquals(PhoneDockItem.App("pkg.0"), swapped.dock[3])

        val clamped = PhoneWorkspaceDragOps.reorderDockSlot(swapped, -5, 99, maxDockSlots = 4)
        assertEquals(PhoneDockItem.App("pkg.0"), clamped.dock[0])
        assertEquals(PhoneDockItem.App("pkg.3"), clamped.dock[3])
    }

    @Test
    fun moveDockItemToHomeHandlesAppFolderAndShortcut() {
        val dock = listOf(
            PhoneDockItem.App("pkg.app"),
            PhoneDockItem.Folder("f_dock", "Comm", listOf("pkg.m1", "pkg.m2"), swipeFirstApp = true),
            PhoneDockItem.Shortcut("pkg.sc", "sc1", "Compose", "intent://compose"),
            PhoneDockItem.Empty,
        )
        var state = PhoneWorkspaceState(1, emptyList(), dock).normalized()

        state = PhoneWorkspaceDragOps.moveDockItemToHome(state, 0, 0, cols = 4, rows = 5)
        state = PhoneWorkspaceDragOps.moveDockItemToHome(state, 1, 0, cols = 4, rows = 5)
        state = PhoneWorkspaceDragOps.moveDockItemToHome(state, 2, 0, cols = 4, rows = 5)

        assertEquals(PhoneDockItem.Empty, state.dock[0])
        assertEquals(PhoneDockItem.Empty, state.dock[1])
        assertEquals(PhoneDockItem.Empty, state.dock[2])
        assertEquals(1, state.items.filterIsInstance<PhoneGridItem.AppTile>().size)
        val folder = state.items.filterIsInstance<PhoneGridItem.FolderTile>().single()
        assertEquals("Comm", folder.title)
        assertTrue(folder.swipeFirstApp)
        val shortcut = state.items.filterIsInstance<PhoneGridItem.ShortcutTile>().single()
        assertEquals("Compose", shortcut.label)
    }
}
