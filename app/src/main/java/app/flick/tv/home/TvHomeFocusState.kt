// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Isolated focus state holder so D-Pad UP/DOWN/LEFT/RIGHT moves never trigger a
 * `FlickScreen` root recomposition.
 *
 * - [returnFocus], [focusedIndexInRow], [userHasNavigated], and [lastFocusedKeyByRow]
 *   are plain non-snapshot fields (zero recompositions on horizontal navigation).
 * - [activeRowKey] is observed strictly inside each individual row item's composable
 *   scope via `derivedStateOf { focusState.activeRowKey == rowKey }`.
 */
@Stable
internal class TvHomeFocusState(initialRow: String = "your_apps") {
    var activeRowKey: String by mutableStateOf(initialRow)
    var returnFocus: String = ""
    var focusedIndexInRow: Int = 0
    var userHasNavigated: Boolean = false
    var initialFocusDone: Boolean = false
    val lastFocusedKeyByRow: HashMap<String, String> = HashMap()
    private var focusTransitionSeq: Long = 0L

    fun onItemFocused(rowKey: String?, id: String, itemIndex: Int, recordReturn: Boolean) {
        if (rowKey != null) {
            focusTransitionSeq += 1L
            if (activeRowKey != rowKey) activeRowKey = rowKey
            // Never let the right-aligned header utility button overwrite the remembered app tile
            // inside `your_apps`, so returning from Header/Hero restores the last focused app or index 0.
            if (id != "home-assistant") {
                focusedIndexInRow = itemIndex
                lastFocusedKeyByRow[rowKey] = id
            }
            if (initialFocusDone) userHasNavigated = true
        }
        initialFocusDone = true
        if (recordReturn && id != "home-assistant") returnFocus = id
    }

    /**
     * Applies an active-row transition only when [candidate] is non-blank and (when [visibleRowKeys]
     * is supplied) actually visible, preventing races or bounces back to row 0 during async updates.
     */
    fun commitActiveRow(candidate: String, visibleRowKeys: List<String> = emptyList()): Boolean {
        val next = resolveSerializedActiveRowKey(activeRowKey, candidate, visibleRowKeys)
        if (next == activeRowKey) return false
        focusTransitionSeq += 1L
        activeRowKey = next
        return true
    }

    fun transitionCount(): Long = focusTransitionSeq
}

internal fun resolveSerializedActiveRowKey(
    currentRowKey: String,
    candidateRowKey: String,
    visibleRowKeys: List<String>,
): String {
    if (candidateRowKey.isBlank()) return currentRowKey
    if (visibleRowKeys.isNotEmpty() && candidateRowKey !in visibleRowKeys) {
        return if (currentRowKey in visibleRowKeys) currentRowKey else visibleRowKeys.first()
    }
    return candidateRowKey
}

/**
 * Guards cold-start `LaunchedEffect` focus requests so async refreshes (clock, HA, continue
 * watching, hero) never steal focus once a card holds focus or the user has moved.
 */
internal fun shouldRunInitialAutoFocus(
    initialHomeFocusPending: Boolean,
    hasActiveHomeFocus: Boolean,
    userHasNavigated: Boolean,
    isLoading: Boolean,
    hasAnyItems: Boolean,
): Boolean {
    if (!initialHomeFocusPending) return false
    if (hasActiveHomeFocus || userHasNavigated) return false
    if (isLoading && !hasAnyItems) return false
    return true
}
