// SPDX-License-Identifier: MIT
package app.flick.tv.phone.search

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import app.flick.tv.apps.AppEntry
import app.flick.tv.phone.PhoneDrawerMotion
import app.flick.tv.phone.PhoneSearchEngine
import app.flick.tv.phone.PhoneSearchIndex
import app.flick.tv.phone.PhoneSystemActions
import de.faserf.search.SearchResultKind
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchPersonalizer
import de.faserf.search.UniversalSearchState
import java.util.Locale

/** Explicitly draggable top grab handle closing the drawer/search sheet cleanly even while scrolled. */
@Composable
internal fun PhoneDrawerDragHandle(
    motion: PhoneDrawerMotion,
    onDismissKeyboard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(motion) {
                var velY = 0f
                detectVerticalDragGestures(
                    onDragStart = { onDismissKeyboard() },
                    onVerticalDrag = { _, dragAmount ->
                        velY = dragAmount * 24f
                        motion.snapDrag(dragAmount)
                    },
                    onDragEnd = { motion.settle(velY) },
                    onDragCancel = { motion.settle(0f) },
                )
            }
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.width(42.dp).height(4.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)),
        )
    }
}

internal enum class DrawerSwipeDownAction {
    DISMISS_KEYBOARD_AND_SEARCH,
    CLOSE_DRAWER,
}

internal fun resolveDrawerSwipeDownAction(
    imeVisible: Boolean,
    searchQuery: String,
    hasScopeFilter: Boolean,
): DrawerSwipeDownAction =
    if (imeVisible || searchQuery.isNotBlank() || hasScopeFilter) {
        DrawerSwipeDownAction.DISMISS_KEYBOARD_AND_SEARCH
    } else {
        DrawerSwipeDownAction.CLOSE_DRAWER
    }

/**
 * Allows swiping down on the search bar, category chips, or app suggestions:
 * - If keyboard or search is active, dismisses the keyboard & clears search.
 * - Otherwise smoothly drags/closes the App Drawer without blocking taps or horizontal scrolls.
 */
internal fun Modifier.drawerSwipeDownDismiss(
    motion: PhoneDrawerMotion,
    isSearchOrKeyboardActive: () -> Boolean,
    onDismissKeyboardAndSearch: () -> Unit,
): Modifier = composed {
    val curActive by rememberUpdatedState(isSearchOrKeyboardActive)
    val curDismiss by rememberUpdatedState(onDismissKeyboardAndSearch)
    this.pointerInput(motion) {
        val slopPx = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var totalDx = 0f
            var totalDy = 0f
            var lockedAction: DrawerSwipeDownAction? = null
            var velY = 0f
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val ch = event.changes.firstOrNull { it.id == down.id }
                    if (ch == null || !ch.pressed) {
                        if (lockedAction != null) ch?.consume()
                        break
                    }
                    val delta = ch.positionChange()
                    totalDx += delta.x
                    totalDy += delta.y
                    if (lockedAction == null) {
                        if (abs(totalDx) > slopPx && abs(totalDx) >= abs(totalDy)) break
                        if (totalDy < -slopPx && abs(totalDy) > abs(totalDx)) break
                        if (totalDy > slopPx && totalDy > abs(totalDx) * 1.25f) {
                            val action = if (curActive()) {
                                DrawerSwipeDownAction.DISMISS_KEYBOARD_AND_SEARCH
                            } else {
                                DrawerSwipeDownAction.CLOSE_DRAWER
                            }
                            lockedAction = action
                            ch.consume()
                            if (action == DrawerSwipeDownAction.DISMISS_KEYBOARD_AND_SEARCH) {
                                curDismiss()
                            } else {
                                velY = delta.y * 24f
                                motion.snapDrag(delta.y)
                            }
                        }
                    } else if (lockedAction == DrawerSwipeDownAction.DISMISS_KEYBOARD_AND_SEARCH) {
                        ch.consume()
                    } else {
                        ch.consume()
                        velY = delta.y * 24f
                        motion.snapDrag(delta.y)
                    }
                }
            } finally {
                if (lockedAction == DrawerSwipeDownAction.CLOSE_DRAWER) {
                    motion.settle(velY)
                }
            }
        }
    }
}

internal sealed interface SearchSubmitDecision {
    data class RunTopHit(val item: UniversalSearchItem) : SearchSubmitDecision
    data class LaunchApp(val app: AppEntry) : SearchSubmitDecision
    data class WebAiSearch(val query: String) : SearchSubmitDecision
    data object None : SearchSubmitDecision
}

/** Ensures non-explicit Enter submission only auto-launches safe direct entities (never YouTube/Spotify/synthetic links). */
internal fun isSafeTopHitForSubmit(
    searchQuery: String,
    universalState: UniversalSearchState,
    topItem: UniversalSearchItem,
): Boolean {
    val trimmed = searchQuery.trim()
    if (trimmed.isEmpty()) return false
    if (!universalState.parsed.raw.trim().equals(trimmed, ignoreCase = true)) return false
    if (universalState.parsed.isExplicitCommand) return true
    val syntheticId = topItem.id.startsWith("music:ytm:") ||
        topItem.id.startsWith("music:spotify:") ||
        topItem.id.startsWith("store:")
    if (syntheticId) return false
    return when (topItem.kind) {
        SearchResultKind.APP,
        SearchResultKind.CALCULATOR_CONVERTER,
        SearchResultKind.HA_DEVICE,
        SearchResultKind.HA_SCENE_SCRIPT,
        SearchResultKind.HA_AREA,
        SearchResultKind.LAUNCHER_SETTING,
        SearchResultKind.CONTACT,
        SearchResultKind.APP_SHORTCUT,
        SearchResultKind.PLUGIN_HIT,
        -> true
        else -> false
    }
}

/** Pure JVM resolver for keyboard IME Enter submission (guards against stale async state). */
internal fun resolveUniversalSearchSubmit(
    searchQuery: String,
    universalState: UniversalSearchState,
    topApp: AppEntry?,
    searchPool: List<AppEntry> = emptyList(),
    excludedPackages: Set<String> = emptySet(),
    searchIndex: PhoneSearchIndex? = null,
): SearchSubmitDecision {
    val trimmed = searchQuery.trim()
    if (trimmed.isEmpty()) return SearchSubmitDecision.None
    val stateMatchesQuery = universalState.parsed.raw.trim().equals(trimmed, ignoreCase = true)
    val topItem = universalState.topHit
    if (topItem != null && isSafeTopHitForSubmit(trimmed, universalState, topItem)) {
        return SearchSubmitDecision.RunTopHit(topItem)
    }
    val effectiveTopApp = when {
        stateMatchesQuery && topApp != null -> topApp
        searchPool.isNotEmpty() -> PhoneSearchEngine.search(
            query = trimmed,
            apps = searchPool,
            hiddenPackages = excludedPackages,
            homeControls = emptyList(),
            precomputed = searchIndex,
        ).apps.firstOrNull()
        else -> null
    }
    if (effectiveTopApp != null && PhoneSearchEngine.isStrongAppMatch(trimmed, effectiveTopApp)) {
        return SearchSubmitDecision.LaunchApp(effectiveTopApp)
    }
    val fallbackQuery = if (stateMatchesQuery) universalState.parsed.cleanQuery.ifBlank { trimmed } else trimmed
    return SearchSubmitDecision.WebAiSearch(fallbackQuery)
}

/** Handles keyboard IME Enter submission: runs Top Hit, strong app match, or Google AI Search. */
internal fun handleUniversalSearchSubmit(
    context: Context,
    searchQuery: String,
    universalState: UniversalSearchState,
    topApp: AppEntry?,
    personalizer: UniversalSearchPersonalizer,
    onRecentsUpdated: (List<String>) -> Unit,
    onHideKeyboard: () -> Unit,
    onLaunchApp: (AppEntry) -> Unit,
    searchPool: List<AppEntry> = emptyList(),
    excludedPackages: Set<String> = emptySet(),
    searchIndex: PhoneSearchIndex? = null,
) {
    when (
        val decision = resolveUniversalSearchSubmit(
            searchQuery = searchQuery,
            universalState = universalState,
            topApp = topApp,
            searchPool = searchPool,
            excludedPackages = excludedPackages,
            searchIndex = searchIndex,
        )
    ) {
        is SearchSubmitDecision.RunTopHit -> {
            val topItem = decision.item
            personalizer.recordSelection(topItem, searchQuery)
            onRecentsUpdated(personalizer.recentQueries())
            if (topItem.kind != SearchResultKind.HA_DEVICE && topItem.kind != SearchResultKind.LAUNCHER_SETTING) {
                onHideKeyboard()
            }
            topItem.onPrimaryAction()
        }
        is SearchSubmitDecision.LaunchApp -> {
            onHideKeyboard()
            onLaunchApp(decision.app)
        }
        is SearchSubmitDecision.WebAiSearch -> {
            onHideKeyboard()
            PhoneSystemActions.openWebSearch(context, decision.query)
        }
        SearchSubmitDecision.None -> Unit
    }
}

@Composable
internal fun PhoneDrawerVaultHost(
    openVaultKind: de.faserf.designsystem.launcher.AppVaultKind?,
    allApps: List<AppEntry>,
    config: app.flick.tv.phone.PhoneLauncherConfig,
    prefsStore: app.flick.tv.phone.PhoneLauncherPrefsStore,
    onLaunchApp: (AppEntry, androidx.compose.ui.geometry.Rect?) -> Unit,
    onDismiss: () -> Unit,
) {
    openVaultKind?.let { kind ->
        app.flick.tv.phone.PhoneAppVaultModal(
            kind = kind,
            allApps = allApps,
            config = config,
            onLaunchApp = onLaunchApp,
            onUpdatePackages = { next ->
                prefsStore.update { cur ->
                    if (kind == de.faserf.designsystem.launcher.AppVaultKind.HIDDEN) cur.copy(hiddenPackages = next)
                    else cur.copy(lockedPackages = next)
                }
            },
            onToggleHiddenAuth = { req -> prefsStore.update { it.copy(hiddenAppsAuthRequired = req) } },
            onDismiss = onDismiss,
        )
    }
}
