// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.ContinueItem
import app.flick.tv.backup.BackupPreview
import app.flick.tv.profiles.Profile
import app.flick.tv.settings.SettingsPage
import app.flick.tv.ui.components.RemotePress
import app.flick.tv.ui.components.TvSettingRow
import app.flick.tv.ui.theme.FlickColors
import de.faserf.common.SmartFeedCard
import kotlinx.coroutines.delay

internal sealed interface HomePanel {
    data object Settings : HomePanel
    data object AllApps : HomePanel
    data object Profiles : HomePanel
    data object HomeAssistantControls : HomePanel
    data object Wallpaper : HomePanel
    data object Weather : HomePanel
    data object HomeAssistantSetup : HomePanel
    data object HomeText : HomePanel
    data class HomeEntities(val fromControls: Boolean = false) : HomePanel
    data object Integration : HomePanel
    data object Theme : HomePanel
    data object Backup : HomePanel
    data object ManageProfiles : HomePanel
    data object ProfileStartup : HomePanel
    data object TvStandby : HomePanel
    data class EditProfile(val profile: Profile) : HomePanel
    data class Pin(val profile: Profile) : HomePanel
    data class AppOptions(val app: AppEntry, val fromAllApps: Boolean = false) : HomePanel
    data class ContinueOptions(val item: ContinueItem) : HomePanel
}

@Composable
internal fun BoxScope.FlickPanelAndOverlayLayer(
    panel: HomePanel?,
    retainedPanel: HomePanel?,
    panelVisibility: MutableTransitionState<Boolean>,
    layoutDirection: LayoutDirection,
    state: HomeState,
    actions: HomeActions,
    settingsPage: SettingsPage,
    onSettingsPageChange: (SettingsPage) -> Unit,
    allAppsScroll: LazyGridState,
    focusedAllApp: String?,
    onFocusedApp: (String?) -> Unit,
    favorites: List<String>,
    byPackage: Map<String, AppEntry>,
    displayedApps: List<AppEntry>,
    onOpenPanel: (HomePanel) -> Unit,
    onClosePanel: () -> Unit,
    onStartMove: (String, String, List<String>) -> Unit,
    onRemoveContinue: (String, ContinueItem) -> Unit,
    onOpenUnifiedSettings: (() -> Unit)? = null,
) {
    AnimatedVisibility(
        visibleState = panelVisibility,
        enter = slideInHorizontally(tween(200, easing = LinearOutSlowInEasing)) { if (layoutDirection == LayoutDirection.Rtl) -it else it },
        exit = slideOutHorizontally(tween(160, easing = FastOutLinearInEasing)) { if (layoutDirection == LayoutDirection.Rtl) -it else it },
        modifier = Modifier.align(Alignment.CenterEnd).onPreviewKeyEvent { panel == null || panel.isOverlay() },
    ) {
        val displayed = panel?.takeUnless { it.isOverlay() } ?: retainedPanel
        if (displayed == HomePanel.Settings) {
            LaunchedEffect(displayed) {
                onClosePanel()
                onOpenUnifiedSettings?.invoke()
            }
        } else {
            HomePanels(displayed, state, actions, onClose = { if (panel == displayed) onClosePanel() }, onPanel = { if (panel == displayed) onOpenPanel(it) })
        }
    }
    panel?.takeIf { it.isOverlay() }?.let { overlay ->
        HomeOverlays(
            overlay,
            state,
            actions,
            allAppsScroll,
            isCurrent = { panel === overlay },
            onClose = { if (panel === overlay) onClosePanel() },
            onAppOptionsBack = {
                (overlay as? HomePanel.AppOptions)?.let { m ->
                    val d = appOptionsBackDestination(panel, m)
                    if (d !== panel) {
                        if (d == null) onClosePanel() else onOpenPanel(d)
                    }
                }
            },
            onPanel = { dest -> if (panel === overlay) onOpenPanel(dest) },
            onMove = { app ->
                if (panel === overlay) {
                    onStartMove("app:${app.packageName}", app.packageName, favorites.filter(byPackage::containsKey))
                }
            },
            onRemoveContinue = {
                if (panel === overlay) {
                    (overlay as? HomePanel.ContinueOptions)?.item?.let { item ->
                        val idx = state.continueItems.indexOfFirst { it.id == item.id }
                        val nextFocus = (state.continueItems.getOrNull(idx + 1) ?: state.continueItems.getOrNull(idx - 1))?.let { "show:${it.id}" }
                            ?: displayedApps.firstOrNull()?.let { "app:${it.packageName}" }
                            ?: "all-apps"
                        onRemoveContinue(nextFocus, item)
                    }
                }
            },
            focusedApp = focusedAllApp,
            onFocusedApp = onFocusedApp,
        )
    }
}

/**
 * Controlled vertical D-Pad pacer:
 * - Taps (`repeatCount == 0`) enforce [tapCooldownMs] anti-bounce (220ms default matching hardware debouncer).
 * - Held repeats (`repeatCount > 0`) allow 1 row step every [repeatIntervalMs] (200ms default).
 * - Tracks BOTH wall-clock [nowMs] and hardware `eventTimeMs` deltas, plus a single-flight transition
 *   lock bounded by [transitionLockMaxMs] so mid-scroll bounces never skip rows.
 */
internal class TvVerticalDpadPacer(
    private val tapCooldownMs: Long = 220L,
    private val repeatIntervalMs: Long = 200L,
    private val transitionLockMaxMs: Long = 450L,
    private val nowMs: () -> Long = { android.os.SystemClock.uptimeMillis() },
) {
    private var lastAcceptedMs: Long = Long.MIN_VALUE
    private var lastAcceptedEventTimeMs: Long = Long.MIN_VALUE
    private var transitionStartedMs: Long = Long.MIN_VALUE
    private var transitionInFlight: Boolean = false

    fun evaluate(
        key: Key,
        isKeyDown: Boolean,
        repeatCount: Int,
        eventTimeMs: Long = 0L,
    ): de.faserf.designsystem.dpad.DpadKeyDecision {
        if (!isKeyDown || (key != Key.DirectionUp && key != Key.DirectionDown)) {
            return de.faserf.designsystem.dpad.DpadKeyDecision.IGNORE
        }
        val now = nowMs()
        if (transitionInFlight) {
            if (transitionStartedMs != Long.MIN_VALUE && (now - transitionStartedMs) in 0 until transitionLockMaxMs) {
                return de.faserf.designsystem.dpad.DpadKeyDecision.CONSUME_SUPPRESSED
            }
            transitionInFlight = false
        }
        val requiredGap = if (repeatCount > 0) repeatIntervalMs else tapCooldownMs
        val tooSoonWall = lastAcceptedMs != Long.MIN_VALUE && (now - lastAcceptedMs) in 0 until requiredGap
        val tooSoonHw = eventTimeMs > 0L && lastAcceptedEventTimeMs != Long.MIN_VALUE &&
            (eventTimeMs - lastAcceptedEventTimeMs) in 0 until requiredGap
        if (tooSoonWall || tooSoonHw) {
            return de.faserf.designsystem.dpad.DpadKeyDecision.CONSUME_SUPPRESSED
        }
        lastAcceptedMs = now
        if (eventTimeMs > 0L) lastAcceptedEventTimeMs = eventTimeMs
        return de.faserf.designsystem.dpad.DpadKeyDecision.ALLOW
    }

    fun markTransition(eventTimeMs: Long = 0L) {
        lastAcceptedMs = nowMs()
        if (eventTimeMs > 0L) lastAcceptedEventTimeMs = eventTimeMs
    }

    fun beginTransition() {
        val now = nowMs()
        lastAcceptedMs = now
        transitionStartedMs = now
        transitionInFlight = true
    }

    fun endTransition() {
        transitionInFlight = false
        transitionStartedMs = Long.MIN_VALUE
    }
}

internal fun handleFlickHomeKeyEvent(
    event: KeyEvent,
    panel: HomePanel?,
    moving: String?,
    moveOrder: List<String>,
    byPackageKeys: Set<String>,
    layoutDirection: LayoutDirection,
    child: Boolean,
    backgroundEnabled: Boolean,
    activeRowKey: String,
    visibleRowKeys: List<String>,
    movePress: RemotePress,
    onUserActivity: () -> Unit,
    onOpenSettings: () -> Unit,
    onFocusUp: () -> Boolean,
    onFocusDown: () -> Boolean = { false },
    onMoveToHeader: (() -> Unit)?,
    onMoveOrderChange: (List<String>) -> Unit,
    onCommitMove: () -> Unit,
    suppressVerticalRowJump: Boolean = false,
    verticalNavGuard: de.faserf.designsystem.dpad.DpadNavigationGuard? = null,
    verticalDpadPacer: TvVerticalDpadPacer? = null,
    suppressVerticalUp: Boolean = false,
    suppressVerticalDown: Boolean = false,
): Boolean {
    if (event.type == KeyEventType.KeyDown) onUserActivity()
    if (event.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_SETTINGS) {
        if (panel?.isOverlay() == true) return true
        if (event.type == KeyEventType.KeyDown && !child) onOpenSettings()
        return true
    }
    if (!suppressVerticalRowJump && panel == null && moving == null && backgroundEnabled &&
        (event.key == Key.DirectionUp || event.key == Key.DirectionDown)
    ) {
        if (event.key == Key.DirectionUp && suppressVerticalUp) return false
        if (event.key == Key.DirectionDown && suppressVerticalDown) return false
        if (event.type == KeyEventType.KeyUp) return true
        if (event.type != KeyEventType.KeyDown) return false
        if (verticalDpadPacer != null) {
            val decision = verticalDpadPacer.evaluate(event.key, true, event.nativeKeyEvent.repeatCount, event.nativeKeyEvent.eventTime)
            if (decision == de.faserf.designsystem.dpad.DpadKeyDecision.CONSUME_SUPPRESSED) return true
        } else {
            // Fallback for callers using DpadNavigationGuard directly.
            if (event.nativeKeyEvent.repeatCount > 0) return true
            if (verticalNavGuard != null) {
                val decision = verticalNavGuard.evaluate(
                    key = event.key,
                    isKeyDown = true,
                    repeatCount = event.nativeKeyEvent.repeatCount,
                    handledKeys = setOf(Key.DirectionUp, Key.DirectionDown),
                )
                if (decision == de.faserf.designsystem.dpad.DpadKeyDecision.CONSUME_SUPPRESSED) return true
            }
        }
        if (event.key == Key.DirectionUp) {
            if (onFocusUp()) return true
            val atTopRow = activeRowKey == visibleRowKeys.firstOrNull() ||
                (activeRowKey == JELLYFIN_CHIPS_ROW_KEY && visibleRowKeys.firstOrNull() == "jellyfin_recs")
            if (onMoveToHeader != null && atTopRow) {
                onMoveToHeader()
            }
            // Always consume at vertical boundary so Compose 2D search never jumps unexpectedly.
            return true
        }
        onFocusDown()
        // Always consume at bottom boundary so Compose 2D search never escapes.
        return true
    }
    val pkg = moving ?: return false
    if (panel != null || !backgroundEnabled) return false
    return when {
        event.type == KeyEventType.KeyDown && event.key in listOf(Key.DirectionLeft, Key.DirectionRight) -> {
            val delta = (if (event.key == Key.DirectionLeft) -1 else 1) * (if (layoutDirection == LayoutDirection.Rtl) -1 else 1)
            onMoveOrderChange(HomePolicy.moveFavorite(moveOrder, byPackageKeys, pkg, delta))
            true
        }
        event.key in listOf(Key.DirectionUp, Key.DirectionDown) -> true
        event.nativeKeyEvent.keyCode in listOf(
            android.view.KeyEvent.KEYCODE_ENTER,
            android.view.KeyEvent.KEYCODE_DPAD_CENTER,
            android.view.KeyEvent.KEYCODE_NUMPAD_ENTER,
            android.view.KeyEvent.KEYCODE_BUTTON_A,
            android.view.KeyEvent.KEYCODE_BUTTON_SELECT,
        ) -> {
            val k = event.nativeKeyEvent
            if (event.type == KeyEventType.KeyDown) {
                movePress.down(k.keyCode, k.repeatCount)
            } else if (event.type == KeyEventType.KeyUp && movePress.up(k.keyCode, k.isCanceled) == RemotePress.Release.Click) {
                onCommitMove()
            }
            true
        }
        else -> false
    }
}

@Composable
internal fun FlickHomeEffects(
    state: HomeState,
    actions: HomeActions,
    child: Boolean,
    displayedApps: List<AppEntry>,
    smartFeed: List<SmartFeedCard>,
    panel: HomePanel?,
    panelVisibility: MutableTransitionState<Boolean>,
    windowFocused: Boolean,
    homePlaced: Boolean,
    backgroundEnabled: Boolean,
    hadPanel: Boolean,
    initialHomeFocusPending: Boolean,
    initialAppsAligned: Boolean,
    returnFocus: String,
    moving: String?,
    moveOrder: List<String>,
    resumeToken: Int,
    homeShortcutVersion: Int,
    lastHomeShortcutAtMs: Long,
    homeListState: LazyListState,
    appsScroll: LazyListState,
    continueScroll: LazyListState,
    requesters: Map<String, FocusRequester>,
    onMoveToHeader: (() -> Unit)?,
    onUserActivity: () -> Unit,
    onFocusEntry: () -> Boolean,
    onClosePanel: () -> Unit,
    onOpenPanel: (HomePanel) -> Unit,
    onClearMoving: () -> Unit,
    onClearPanelState: () -> Unit,
    onInitialAppsAligned: () -> Unit,
    onFirstAppFocused: (String) -> Unit,
    onLastHomeShortcutAtMs: (Long) -> Unit,
    hasActiveHomeFocus: Boolean = false,
    userHasNavigated: Boolean = false,
    onInitialHomeFocusConsumed: () -> Unit = {},
    onSnapToTopRow: (() -> Unit)? = null,
) {
    LaunchedEffect(resumeToken, state.homeRequestVersion) {
        if ((resumeToken > 0 || state.homeRequestVersion > 0) && homePlaced && windowFocused && panel == null && backgroundEnabled && !hadPanel) {
            if (resumeToken > 0 && state.homeRequestVersion == 0 && hasActiveHomeFocus) return@LaunchedEffect
            if (System.currentTimeMillis() - lastHomeShortcutAtMs < 600L) return@LaunchedEffect
            withFrameNanos { }
            if (!hasActiveHomeFocus) {
                val restored = returnFocus.isNotBlank() && requesters[returnFocus]?.let { runCatching { it.requestFocus() }.isSuccess } == true
                if (!restored) onFocusEntry()
            }
        }
    }
    LaunchedEffect(initialHomeFocusPending, homePlaced, windowFocused, panel, backgroundEnabled, hadPanel, displayedApps.size, smartFeed.size, state.loading, hasActiveHomeFocus, userHasNavigated) {
        val hasAny = displayedApps.isNotEmpty() || smartFeed.isNotEmpty() || state.continueItems.isNotEmpty()
        if (homePlaced && windowFocused && panel == null && backgroundEnabled && !hadPanel &&
            shouldRunInitialAutoFocus(initialHomeFocusPending, hasActiveHomeFocus, userHasNavigated, state.loading, hasAny)
        ) {
            val target = displayedApps.firstOrNull()?.let { "app:${it.packageName}" }
                ?: smartFeed.firstOrNull()?.let { "feed:${it.id}" }
                ?: state.continueItems.firstOrNull()?.let { "show:${it.id}" } ?: "all-apps"
            if (target.startsWith("app:")) appsScroll.scrollToItem(0)
            val req = requesters[target]
            if (req != null && runCatching { req.requestFocus() }.isSuccess) {
                onInitialHomeFocusConsumed()
            }
        }
    }
    LaunchedEffect(displayedApps.firstOrNull()?.packageName, homePlaced, windowFocused, panel, backgroundEnabled, hadPanel) {
        val firstApp = displayedApps.firstOrNull() ?: return@LaunchedEffect
        if (!initialAppsAligned && homePlaced && windowFocused && panel == null && backgroundEnabled && !hadPanel && !hasActiveHomeFocus && !userHasNavigated) {
            onInitialAppsAligned()
            if (returnFocus.isBlank() || returnFocus == "all-apps") {
                val firstKey = "app:${firstApp.packageName}"
                onFirstAppFocused(firstKey)
                appsScroll.scrollToItem(0)
                withFrameNanos { }
                if (!hasActiveHomeFocus && !userHasNavigated) {
                    runCatching { requesters[firstKey]?.requestFocus() }
                }
            }
        }
    }
    LaunchedEffect(panel, windowFocused, panelVisibility.isIdle, panelVisibility.currentState, panelVisibility.targetState) {
        if (hadPanel && windowFocused && panelVisibility.isIdle && !panelVisibility.currentState && !panelVisibility.targetState && panel == null) {
            displayedApps.indexOfFirst { "app:${it.packageName}" == returnFocus }.takeIf { it >= 0 }?.let { appsScroll.scrollToItem(it) }
            state.continueItems.indexOfFirst { "show:${it.id}" == returnFocus }.takeIf { it >= 0 }?.let { continueScroll.scrollToItem(it) }
            withFrameNanos { }
            if (runCatching { requesters[returnFocus]?.requestFocus() ?: error("missing") }.isFailure) onFocusEntry()
            onClearPanelState()
        }
    }
    LaunchedEffect(moving, moveOrder) {
        val target = moving ?: return@LaunchedEffect
        displayedApps.indexOfFirst { it.packageName == target }.takeIf { it >= 0 }?.let {
            appsScroll.scrollToItem(it)
            withFrameNanos { }
            runCatching { requesters["app:$target"]?.requestFocus() }
        }
    }
    LaunchedEffect(state.settings.activeProfileId, child) { onClosePanel(); onClearMoving() }
    LaunchedEffect(state.backup.preview) { if (state.backup.preview == BackupPreview.Restore) onOpenPanel(HomePanel.Backup) }
    LaunchedEffect(homeShortcutVersion) {
        if (homeShortcutVersion > 0) {
            val now = System.currentTimeMillis()
            val target = resolveHomeButtonTarget(now, lastHomeShortcutAtMs, canFocusTopRow = true)
            onLastHomeShortcutAtMs(now)
            if (panel is HomePanel.Pin) actions.cancelProfileSelection()
            onClosePanel(); onClearMoving(); onUserActivity()
            runCatching { homeListState.scrollToItem(0) }
            runCatching { appsScroll.scrollToItem(0) }
            val firstAppKey = displayedApps.firstOrNull()?.let { "app:${it.packageName}" } ?: "all-apps"
            withFrameNanos { }
            if (target == HomeButtonTarget.TOP_ROW && onSnapToTopRow != null) {
                onSnapToTopRow()
            } else {
                onFirstAppFocused(firstAppKey)
                runCatching { requesters[firstAppKey]?.requestFocus() }
            }
        }
    }
    LaunchedEffect(state.homeRequestVersion) {
        if (state.homeRequestVersion > 0) {
            if (panel is HomePanel.Pin) actions.cancelProfileSelection()
            onClosePanel(); onClearMoving()
        }
    }
}

@Composable
internal fun RecoveryScreen(openAndroidSettings: () -> Unit) {
    Box(Modifier.fillMaxSize().background(FlickColors.Background), contentAlignment = Alignment.Center) {
        Column(Modifier.width(440.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text(stringResource(R.string.ui_setup_unreadable), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.ui_setup_locked_hint), style = MaterialTheme.typography.bodyLarge)
            TvSettingRow("Open Android app settings", icon = Icons.Default.Settings, onClick = openAndroidSettings)
        }
    }
}
