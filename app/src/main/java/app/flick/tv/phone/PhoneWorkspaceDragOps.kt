// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import java.util.UUID
import kotlin.math.abs

/**
 * Pure JVM-testable drag/drop intent classification, smart swap/shift reorder,
 * folder merge dispatch, and dock slot reordering.
 */
enum class DropIntent {
    MOVE_TO_EMPTY,
    MERGE_FOLDER,
    SWAP_OR_SHIFT,
}

object PhoneWorkspaceDragOps {
    fun classifyCellDrop(
        localFracX: Float,
        localFracY: Float,
        isMovingApp: Boolean,
        targetItem: PhoneGridItem?,
    ): DropIntent {
        if (targetItem == null) return DropIntent.MOVE_TO_EMPTY
        val canMerge = isMovingApp &&
            (targetItem is PhoneGridItem.AppTile || targetItem is PhoneGridItem.FolderTile) &&
            localFracX in 0.25f..0.75f &&
            localFracY in 0.25f..0.75f
        return if (canMerge) DropIntent.MERGE_FOLDER else DropIntent.SWAP_OR_SHIFT
    }

    fun moveSwapOrMerge(
        state: PhoneWorkspaceState,
        itemId: String,
        targetPage: Int,
        targetX: Int,
        targetY: Int,
        cols: Int,
        rows: Int,
        preferFolderMerge: Boolean,
    ): PhoneWorkspaceState {
        val moving = state.items.firstOrNull { it.id == itemId } ?: return state
        val tx = targetX.coerceIn(0, (cols - moving.spanX).coerceAtLeast(0))
        val ty = targetY.coerceIn(0, (rows - moving.spanY).coerceAtLeast(0))
        val tp = targetPage.coerceAtLeast(0)

        if (PhoneWorkspaceOps.isAreaFree(state.items, tp, tx, ty, moving.spanX, moving.spanY, cols, rows, ignoreId = itemId)) {
            val moved = relocateItem(moving, tp, tx, ty)
            val nextItems = state.items.map { if (it.id == itemId) moved else it }
            return state.copy(pageCount = maxOf(state.pageCount, tp + 1), items = nextItems).normalized()
        }

        val target = state.items.firstOrNull {
            it.id != itemId && it.page == tp &&
                tx in it.cellX until (it.cellX + it.spanX) &&
                ty in it.cellY until (it.cellY + it.spanY)
        }

        if (preferFolderMerge && moving is PhoneGridItem.AppTile &&
            (target is PhoneGridItem.AppTile || target is PhoneGridItem.FolderTile) &&
            target.cellX == tx && target.cellY == ty
        ) {
            return PhoneWorkspaceOps.moveItemOrMergeFolder(state, itemId, tp, tx, ty, cols, rows)
        }

        // Swap positions cleanly when both items are 1x1 movable tiles.
        val isMoving1x1 = moving.spanX == 1 && moving.spanY == 1
        val isTargetSwappable = target != null &&
            target.spanX == 1 && target.spanY == 1 &&
            (target is PhoneGridItem.AppTile || target is PhoneGridItem.FolderTile || target is PhoneGridItem.ShortcutTile)
        if (isMoving1x1 && isTargetSwappable && target != null) {
            val movedA = relocateItem(moving, tp, target.cellX, target.cellY)
            val movedB = relocateItem(target, moving.page, moving.cellX, moving.cellY)
            val nextItems = state.items.map {
                when (it.id) {
                    moving.id -> movedA
                    target.id -> movedB
                    else -> it
                }
            }
            return state.copy(pageCount = maxOf(state.pageCount, tp + 1), items = nextItems).normalized()
        }

        // Blocked by a widget/multi-cell item: place in nearest free cell on targetPage.
        val nearest = findNearestFreeCell(state.items, tp, tx, ty, moving.spanX, moving.spanY, cols, rows, ignoreId = itemId)
        if (nearest != null) {
            val moved = relocateItem(moving, tp, nearest.first, nearest.second)
            val nextItems = state.items.map { if (it.id == itemId) moved else it }
            return state.copy(pageCount = maxOf(state.pageCount, tp + 1), items = nextItems).normalized()
        }
        return state
    }

    fun reorderDockSlot(
        state: PhoneWorkspaceState,
        fromIndex: Int,
        toIndex: Int,
        maxDockSlots: Int,
    ): PhoneWorkspaceState {
        val limit = maxDockSlots.coerceIn(4, MAX_DOCK_SLOT_COUNT)
        val from = fromIndex.coerceIn(0, limit - 1)
        val to = toIndex.coerceIn(0, limit - 1)
        if (from == to) return state
        val dock = state.normalized().dock.toMutableList()
        val tmp = dock[from]
        dock[from] = dock[to]
        dock[to] = tmp
        return state.copy(dock = dock).normalized()
    }

    fun moveDockItemToHome(
        state: PhoneWorkspaceState,
        slotIndex: Int,
        targetPage: Int,
        cols: Int,
        rows: Int,
    ): PhoneWorkspaceState {
        val norm = state.normalized()
        if (slotIndex !in norm.dock.indices) return norm
        val item = norm.dock[slotIndex]
        if (item == PhoneDockItem.Empty) return norm
        val dock = norm.dock.toMutableList()
        dock[slotIndex] = PhoneDockItem.Empty
        val cleared = norm.copy(dock = dock)
        return when (item) {
            is PhoneDockItem.App -> PhoneWorkspaceOps.addAppToHome(
                state = cleared,
                packageName = item.packageName,
                cols = cols,
                rows = rows,
                preferredPage = targetPage,
                userSerial = item.userSerial,
            )
            is PhoneDockItem.Shortcut -> PhoneWorkspaceOps.pinShortcutToHome(
                state = cleared,
                packageName = item.packageName,
                shortcutId = item.shortcutId,
                label = item.label,
                intentUri = item.intentUri,
                cols = cols,
                rows = rows,
                preferredPage = targetPage,
                userSerial = item.userSerial,
            )
            is PhoneDockItem.Folder -> {
                val (page, x, y) = PhoneWorkspaceOps.findFirstFreeSlot(cleared, 1, 1, cols, rows, targetPage)
                val folderTile = PhoneGridItem.FolderTile(
                    id = item.id.ifBlank { "folder_${UUID.randomUUID().toString().take(8)}" },
                    title = item.title,
                    packages = item.packages,
                    page = page,
                    cellX = x,
                    cellY = y,
                    swipeFirstApp = item.swipeFirstApp,
                )
                cleared.copy(pageCount = maxOf(cleared.pageCount, page + 1), items = cleared.items + folderTile).normalized()
            }
            PhoneDockItem.Empty -> cleared
        }
    }

    private fun findNearestFreeCell(
        items: List<PhoneGridItem>,
        page: Int,
        originX: Int,
        originY: Int,
        spanX: Int,
        spanY: Int,
        cols: Int,
        rows: Int,
        ignoreId: String?,
    ): Pair<Int, Int>? {
        var best: Pair<Int, Int>? = null
        var bestDist = Int.MAX_VALUE
        for (y in 0..(rows - spanY).coerceAtLeast(0)) {
            for (x in 0..(cols - spanX).coerceAtLeast(0)) {
                if (PhoneWorkspaceOps.isAreaFree(items, page, x, y, spanX, spanY, cols, rows, ignoreId)) {
                    val dist = abs(x - originX) + abs(y - originY)
                    if (dist < bestDist) {
                        bestDist = dist
                        best = x to y
                    }
                }
            }
        }
        return best
    }

    private fun relocateItem(item: PhoneGridItem, page: Int, x: Int, y: Int): PhoneGridItem = when (item) {
        is PhoneGridItem.AppTile -> item.copy(page = page, cellX = x, cellY = y)
        is PhoneGridItem.ShortcutTile -> item.copy(page = page, cellX = x, cellY = y)
        is PhoneGridItem.FolderTile -> item.copy(page = page, cellX = x, cellY = y)
        is PhoneGridItem.WidgetTile -> item.copy(page = page, cellX = x, cellY = y)
        is PhoneGridItem.SmartWidgetTile -> item.copy(page = page, cellX = x, cellY = y)
    }
}
