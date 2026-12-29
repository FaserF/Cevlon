// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import java.util.concurrent.ConcurrentHashMap

/**
 * Coordinates upward-swipe gestures between Home Grid / Dock tiles (Folders with
 * `swipeFirstApp` and Icons with `swipeShortcutId`) and the parent [phoneHomeGestures]
 * App Drawer detector so swiping up on a tile launches its action instead of opening the Drawer.
 */
@Stable
class HomeTileSwipeCoordinator {
    private val swipeCapableBounds = ConcurrentHashMap<String, Rect>()

    @Volatile
    var isTileSwipeActive: Boolean = false
        private set

    fun registerSwipeableTile(tileKey: String, boundsInRoot: Rect?) {
        if (boundsInRoot == null || boundsInRoot.isEmpty) {
            swipeCapableBounds.remove(tileKey)
        } else {
            swipeCapableBounds[tileKey] = boundsInRoot
        }
    }

    fun unregister(tileKey: String) {
        swipeCapableBounds.remove(tileKey)
    }

    fun isInsideSwipeableTile(rootPoint: Offset): Boolean =
        swipeCapableBounds.values.any { it.contains(rootPoint) }

    fun claimTileSwipe() {
        isTileSwipeActive = true
    }

    fun releaseTileSwipe() {
        isTileSwipeActive = false
    }
}

val LocalTileSwipeCoordinator = compositionLocalOf<HomeTileSwipeCoordinator?> { null }
