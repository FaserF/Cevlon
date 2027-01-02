// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import android.content.ContextWrapper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import de.faserf.designsystem.adaptive.AdaptiveViewportCalculator
import de.faserf.designsystem.adaptive.AdaptiveViewportMetrics
import de.faserf.designsystem.adaptive.FoldableHingePosture

private const val PHONE_WIDGET_HOST_ID = 0xFA5E

/** Encapsulates AppWidgetHost lifecycle and bind-permission result plumbing for [PixelPhoneShell]. */
@Composable
fun rememberPhoneWidgetBinder(
    context: Context,
    workspaceStore: PhoneWorkspaceStore,
    gridColumns: Int,
    gridRows: Int,
    currentPageIndex: () -> Int,
): Pair<AppWidgetHost, (AppWidgetProviderInfo, Int, Int) -> Unit> {
    val widgetHost = remember(context) { AppWidgetHost(context, PHONE_WIDGET_HOST_ID) }
    DisposableEffect(widgetHost) {
        runCatching { widgetHost.startListening() }
        onDispose { runCatching { widgetHost.stopListening() } }
    }
    var pendingBindWidget by remember { mutableStateOf<Triple<Int, AppWidgetProviderInfo, Pair<Int, Int>>?>(null) }
    val bindLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val pending = pendingBindWidget ?: return@rememberLauncherForActivityResult
        pendingBindWidget = null
        if (res.resultCode == Activity.RESULT_OK) {
            val (wid, info, spans) = pending
            val (p, x, y) = PhoneWorkspaceOps.findFirstFreeSlot(
                workspaceStore.current,
                spans.first,
                spans.second,
                gridColumns,
                gridRows,
            )
            val tile = PhoneGridItem.WidgetTile("w_$wid", wid, info.provider.flattenToShortString(), p, x, y, spans.first, spans.second)
            workspaceStore.update { it.copy(pageCount = maxOf(it.pageCount, p + 1), items = it.items + tile) }
        } else {
            runCatching { widgetHost.deleteAppWidgetId(pending.first) }
        }
    }

    val placeWidget: (AppWidgetProviderInfo, Int, Int) -> Unit = remember(context, widgetHost, workspaceStore, gridColumns, gridRows) {
        { info, sx, sy ->
            val wid = widgetHost.allocateAppWidgetId()
            val bound = runCatching {
                AppWidgetManager.getInstance(context).bindAppWidgetIdIfAllowed(wid, info.provider)
            }.getOrDefault(false)
            if (bound) {
                val (p, x, y) = PhoneWorkspaceOps.findFirstFreeSlot(
                    workspaceStore.current,
                    sx,
                    sy,
                    gridColumns,
                    gridRows,
                    currentPageIndex().coerceAtLeast(0),
                )
                val tile = PhoneGridItem.WidgetTile("w_$wid", wid, info.provider.flattenToShortString(), p, x, y, sx, sy)
                workspaceStore.update { it.copy(pageCount = maxOf(it.pageCount, p + 1), items = it.items + tile) }
            } else {
                pendingBindWidget = Triple(wid, info, sx to sy)
                bindLauncher.launch(
                    Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, wid)
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                    },
                )
            }
        }
    }
    return widgetHost to placeWidget
}

/** Downward drag trigger on the bottom dock/QSB pill for Android-style one-handed reachability. */
fun Modifier.oneHandPullDownTrigger(
    enabled: Boolean,
    sensitivity: PhoneGestureSensitivity = PhoneGestureSensitivity.BALANCED,
    allowedBoundsInRoot: Rect? = null,
    onPullDown: () -> Unit,
): Modifier {
    if (!enabled) return this
    return pointerInput(sensitivity, allowedBoundsInRoot) {
        val spec = PhoneGestureArbitrator.specFor(sensitivity)
        val thresholdPx = spec.oneHandPullDownDp * density
        var totalDx = 0f
        var totalDy = 0f
        var fired = false
        detectVerticalDragGestures(
            onDragStart = { startOffset ->
                totalDx = 0f; totalDy = 0f; fired = false
                if (allowedBoundsInRoot != null && (allowedBoundsInRoot.isEmpty || startOffset.y < 0f || startOffset.y > size.height)) {
                    fired = true
                }
            },
            onDragCancel = { totalDx = 0f; totalDy = 0f; fired = false },
            onDragEnd = { totalDx = 0f; totalDy = 0f; fired = false },
            onVerticalDrag = { change, dragAmount ->
                if (fired) return@detectVerticalDragGestures
                totalDx += change.position.x - change.previousPosition.x
                totalDy += dragAmount
                if (totalDy > thresholdPx && kotlin.math.abs(totalDy) > kotlin.math.abs(totalDx) * spec.verticalDomRatio) {
                    fired = true
                    onPullDown()
                    change.consume()
                }
            },
        )
    }
}

/**
 * Resolves the effective back-target including one-handed reachability reset so System Back
 * unwinds reachability cleanly before navigating between pages.
 */
fun resolveEffectivePhoneBackTarget(
    hasPopup: Boolean,
    hasFolder: Boolean,
    hasSheet: Boolean,
    isDrawerOpen: Boolean,
    isEditOrResize: Boolean,
    isOneHandPulledDown: Boolean,
    currentPage: Int,
    homePage: Int = 1,
): PhoneBackTarget {
    val base = resolvePhoneBackTarget(
        hasPopup = hasPopup,
        hasFolder = hasFolder,
        hasSheet = hasSheet,
        isDrawerOpen = isDrawerOpen,
        isEditOrResize = isEditOrResize,
        currentPage = if (isOneHandPulledDown) homePage else currentPage,
        homePage = homePage,
    )
    if (base != PhoneBackTarget.NONE) return base
    return if (currentPage != homePage) PhoneBackTarget.NON_HOME_PAGE else PhoneBackTarget.NONE
}

/** Safe helper to read predictive back progress cleanly from Compose lambdas. */
fun readBackProgress(state: State<Float>): Float = state.value.coerceIn(0f, 1f)

/** Resets residual partial drawer drags across Recents/app-switch lifecycle transitions. */
@Composable
fun ObservePhoneLifecycleForRecents(drawerMotion: PhoneDrawerMotion) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, drawerMotion) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP || event == Lifecycle.Event.ON_RESUME) {
                drawerMotion.resetIfPartial()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

/**
 * Computes [AdaptiveViewportMetrics] via [AdaptiveViewportCalculator.computeWithPosture]
 * deriving foldable hinge posture safely without extra Jetpack Window artifacts.
 */
@Composable
fun rememberPhonePostureViewport(
    isTvHardware: Boolean,
    formFactorOverride: String = "auto",
): AdaptiveViewportMetrics {
    val cfg = LocalConfiguration.current
    val density = LocalDensity.current
    return remember(cfg.screenWidthDp, cfg.screenHeightDp, cfg.densityDpi, density.fontScale, isTvHardware, formFactorOverride) {
        AdaptiveViewportCalculator.computeWithPosture(
            widthDp = cfg.screenWidthDp, heightDp = cfg.screenHeightDp, densityDpi = cfg.densityDpi,
            fontScale = density.fontScale, isTvHardware = isTvHardware,
            formFactorOverride = formFactorOverride, foldPosture = FoldableHingePosture.FLAT,
        )
    }
}

/** Animated footer cluster hosting the floating mini-player and unified dark-glass edit controls. */
@Composable
fun PhoneHomeFooterCluster(
    editMode: Boolean,
    playbackController: de.faserf.mediahub.controller.FaserfPlaybackController?,
    glassTier: de.faserf.designsystem.glass.FaserfGlassTier,
    workspace: PhoneWorkspaceState,
    currentWorkspacePage: Int,
    effectiveCols: Int,
    effectiveRows: Int,
    useSideDockRail: Boolean,
    minusOneProgressProvider: () -> Float,
    onExpandPlayer: () -> Unit,
    onSelectPage: (Int) -> Unit,
    onAddPage: () -> Unit,
    onMovePage: (Int, Int) -> Unit,
    onSetDefaultHome: (Int) -> Unit,
    onDeletePage: (Int, Boolean) -> Unit,
    onCompactPage: () -> Unit,
    onWallpapers: () -> Unit,
    onWidgets: () -> Unit,
    onHomeSettings: () -> Unit,
    onDone: () -> Unit,
    dockBlock: @Composable (Boolean) -> Unit,
) {
    androidx.compose.foundation.layout.Column(
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        modifier = androidx.compose.ui.Modifier.graphicsLayer {
            val m = minusOneProgressProvider()
            alpha = (1f - m * 1.15f).coerceIn(0f, 1f)
            translationY = m * 90.dp.toPx()
        },
    ) {
        androidx.compose.animation.AnimatedVisibility(
            visible = playbackController != null && !editMode,
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)) +
                androidx.compose.animation.expandVertically(de.faserf.designsystem.motion.FaserfMotion.spatialStandard()),
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150)) +
                androidx.compose.animation.shrinkVertically(de.faserf.designsystem.motion.FaserfMotion.spatialStandard()),
        ) {
            playbackController?.let { pc ->
                de.faserf.mediahub.phone.ImmersiveMiniPlayer(
                    controller = pc, tier = glassTier,
                    onExpand = onExpandPlayer,
                    modifier = androidx.compose.ui.Modifier.fillMaxWidth(),
                )
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = editMode,
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)) +
                androidx.compose.animation.expandVertically(de.faserf.designsystem.motion.FaserfMotion.spatialStandard()),
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150)) +
                androidx.compose.animation.shrinkVertically(de.faserf.designsystem.motion.FaserfMotion.spatialStandard()),
        ) {
            PhoneHomeEditCluster(
                workspace = workspace, currentWorkspacePage = currentWorkspacePage,
                onSelectPage = onSelectPage, onAddPage = onAddPage, onMovePage = onMovePage,
                onSetDefaultHome = onSetDefaultHome, onDeletePage = onDeletePage, onCompactPage = onCompactPage,
                onWallpapers = onWallpapers, onWidgets = onWidgets, onHomeSettings = onHomeSettings, onDone = onDone,
            )
        }
        if (!useSideDockRail) dockBlock(false)
    }
}

/** Syncs navigation bar icon contrast with the open app drawer surface and restores white icons on Home. */
@Composable
internal fun SyncPhoneNavBarAppearance(drawerOpen: Boolean) {
    val view = LocalView.current
    val context = LocalContext.current
    val isLightSurface = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val wantLightNav = drawerOpen && isLightSurface
    LaunchedEffect(wantLightNav, view, context) {
        val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>().firstOrNull() ?: return@LaunchedEffect
        WindowCompat.getInsetsController(activity.window, view).isAppearanceLightNavigationBars = wantLightNav
    }
    DisposableEffect(view, context) {
        onDispose {
            val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
                .filterIsInstance<Activity>().firstOrNull() ?: return@onDispose
            WindowCompat.getInsetsController(activity.window, view).isAppearanceLightNavigationBars = false
        }
    }
}
