// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.os.Bundle
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.flick.tv.apps.AppEntry
import de.faserf.designsystem.adaptive.AdaptiveViewportMetrics
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.hamqtt.PhoneNotificationBadge
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import de.faserf.common.M3ExpressiveTokens

/**
 * Interactive 2D cell-grid workspace page supporting:
 * - Configurable `columns x rows` cell layout (4x4..8x10)
 * - Live drag-and-drop cell repositioning with spring settle + folder creation ring on icon hover
 * - Double-tap empty space & Long-press empty space hooks
 * - Hosted native Android `AppWidgetHostView` widgets with resize handles
 */
@Composable
fun PhoneWorkspaceGrid(
    pageIndex: Int,
    items: List<PhoneGridItem>,
    appsByPkg: Map<String, AppEntry>,
    badges: Map<String, PhoneNotificationBadge>,
    config: PhoneLauncherConfig,
    widgetHost: AppWidgetHost,
    resizingWidgetId: String?,
    onSetResizingWidget: (String?) -> Unit,
    onResizeWidget: (String, Int, Int) -> Unit,
    onRemoveItem: (String) -> Unit,
    onMoveOrMerge: (String, Int, Int, Int, Boolean) -> Unit,
    onLaunchApp: (AppEntry, Rect?) -> Unit,
    onLaunchShortcut: (PhoneGridItem.ShortcutTile, Rect?) -> Unit,
    onLongPressApp: (AppEntry, PhoneGridItem.AppTile, Rect?) -> Unit,
    onOpenFolder: (PhoneGridItem.FolderTile, Rect?) -> Unit,
    onEmptyLongPress: () -> Unit,
    onEmptyDoubleTap: () -> Unit,
    onDragStateChanged: (Boolean) -> Unit,
    viewportMetrics: AdaptiveViewportMetrics? = null,
    onDropToDock: ((String, Offset) -> Boolean)? = null,
    appsByRef: Map<PhoneAppRef, AppEntry> = emptyMap(),
    onRequestPageShift: ((delta: Int, itemId: String) -> Unit)? = null,
    smartWidgetContext: PhoneSmartWidgetContext = PhoneSmartWidgetContext(),
    onOpenWidgetStudio: ((tile: PhoneGridItem.SmartWidgetTile, initialTab: Int) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val pageItems = remember(items, pageIndex) { items.filter { it.page == pageIndex } }

    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var settlingId by remember { mutableStateOf<String?>(null) }
    val settleAnim = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    var hoverCell by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var hoverIntent by remember { mutableStateOf(DropIntent.MOVE_TO_EMPTY) }
    var edgeHoverDelta by remember { mutableStateOf(0) }
    var gridRootOrigin by remember { mutableStateOf(Offset.Zero) }
    val edgeZonePx = with(density) { 30.dp.toPx() }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                val b = coords.boundsInRoot()
                gridRootOrigin = Offset(b.left, b.top)
            },
    ) {
        val cellW = maxWidth / config.gridColumns
        val cellH = maxHeight / config.gridRows
        val cellWPx = with(density) { cellW.toPx() }.coerceAtLeast(1f)
        val cellHPx = with(density) { cellH.toPx() }.coerceAtLeast(1f)
        val maxWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val curPageItems by rememberUpdatedState(pageItems)
        val curCellWPx by rememberUpdatedState(cellWPx); val curCellHPx by rememberUpdatedState(cellHPx)
        val curCols by rememberUpdatedState(config.gridColumns); val curRows by rememberUpdatedState(config.gridRows)
        val curResizingId by rememberUpdatedState(resizingWidgetId)
        val curOnEmptyLongPress by rememberUpdatedState(onEmptyLongPress)
        val curOnEmptyDoubleTap by rememberUpdatedState(onEmptyDoubleTap)
        val curOnSetResizingWidget by rememberUpdatedState(onSetResizingWidget)
        Box(
            modifier = Modifier.fillMaxSize().pointerInput(pageIndex) {
                detectTapGestures(
                    onTap = { if (curResizingId != null) curOnSetResizingWidget(null) },
                    onDoubleTap = { o -> if (!isOffsetOnOccupiedCell(o, curCellWPx, curCellHPx, curCols, curRows, curPageItems)) curOnEmptyDoubleTap() },
                    onLongPress = { o ->
                        if (!isOffsetOnOccupiedCell(o, curCellWPx, curCellHPx, curCols, curRows, curPageItems)) {
                            PhoneHaptics.longPress(view); curOnEmptyLongPress()
                        }
                    },
                )
            },
        )
        val activeDragId = draggingId
        LaunchedEffect(activeDragId, edgeHoverDelta) {
            if (activeDragId != null && edgeHoverDelta != 0 && onRequestPageShift != null) {
                kotlinx.coroutines.delay(450L)
                val idToMove = activeDragId
                val delta = edgeHoverDelta
                draggingId = null
                dragOffset = Offset.Zero
                hoverCell = null
                edgeHoverDelta = 0
                onDragStateChanged(false)
                onRequestPageShift(delta, idToMove)
            }
        }
        val fitScale = (minOf(cellW.value, cellH.value) / 78f).coerceIn(0.62f, 1.15f)
        val cellMetrics = viewportMetrics?.computeCellMetrics(
            availableWidthDp = maxWidth.value,
            availableHeightDp = maxHeight.value,
            overrideColumns = config.gridColumns,
            overrideRows = config.gridRows,
            overrideDockSlots = config.dockSlots,
            iconScale = config.iconScale,
            compactMargins = config.compactMargins,
            wantsLabels = config.showHomeLabels,
        )
        val spacingPad = when (config.iconSpacing) {
            PhoneIconSpacing.COMPACT -> 0.dp
            PhoneIconSpacing.PIXEL -> 1.dp
            PhoneIconSpacing.SPACIOUS -> 4.dp
        }
        val scaledTileCfg = remember(config, fitScale, cellMetrics) {
            config.copy(
                iconScale = if (cellMetrics != null) config.iconScale else (config.iconScale * fitScale).coerceIn(0.6f, 1.25f),
                showHomeLabels = config.showHomeLabels && cellH.value >= 56f,
            )
        }

        if (draggingId != null && edgeHoverDelta != 0) {
            Box(
                modifier = Modifier
                    .align(if (edgeHoverDelta < 0) Alignment.CenterStart else Alignment.CenterEnd)
                    .size(width = 24.dp, height = maxHeight)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
            )
        }

        // Subtle target indicator: circle for folder merge, rounded frame for swap/move
        hoverCell?.let { (hx, hy) ->
            val isFolderMerge = hoverIntent == DropIntent.MERGE_FOLDER
            val isSwap = hoverIntent == DropIntent.SWAP_OR_SHIFT
            val corner = if (isFolderMerge) 999.dp else 20.dp
            Box(
                modifier = Modifier
                    .offset(x = cellW * hx, y = cellH * hy)
                    .size(cellW, cellH)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(corner))
                    .background(
                        when {
                            isFolderMerge -> MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                            isSwap -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            else -> M3ExpressiveTokens.GlassHairline
                        },
                    )
                    .border(
                        width = if (isFolderMerge) 2.dp else 1.25.dp,
                        color = when {
                            isFolderMerge -> MaterialTheme.colorScheme.primary
                            isSwap -> MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
                            else -> Color(0x66FFFFFF)
                        },
                        shape = RoundedCornerShape(corner),
                    ),
            )
        }

        pageItems.forEach { item ->
            key(item.id) {
            val isDragging = draggingId == item.id
            val isSettling = settlingId == item.id
            val baseX = cellW * item.cellX
            val baseY = cellH * item.cellY
            val tileW = cellW * item.spanX
            val tileH = cellH * item.spanY

            val handleDragMove: (Offset) -> Unit = { delta ->
                dragOffset += delta
                val absX = (item.cellX + 0.5f) * cellWPx + dragOffset.x
                val absY = (item.cellY + 0.5f) * cellHPx + dragOffset.y
                edgeHoverDelta = when {
                    onRequestPageShift == null -> 0
                    absX < edgeZonePx -> -1
                    absX > maxWidthPx - edgeZonePx -> 1
                    else -> 0
                }
                val cx = (absX / cellWPx).toInt().coerceIn(0, config.gridColumns - 1)
                val cy = (absY / cellHPx).toInt().coerceIn(0, config.gridRows - 1)
                val fracX = ((absX / cellWPx) - cx).coerceIn(0f, 1f)
                val fracY = ((absY / cellHPx) - cy).coerceIn(0f, 1f)
                val occupant = pageItems.firstOrNull {
                    it.id != item.id && cx in it.cellX until (it.cellX + it.spanX) && cy in it.cellY until (it.cellY + it.spanY)
                }
                val nextIntent = PhoneWorkspaceDragOps.classifyCellDrop(fracX, fracY, item is PhoneGridItem.AppTile, occupant)
                if (hoverCell != cx to cy || hoverIntent != nextIntent) {
                    if (hoverCell != cx to cy) PhoneHaptics.tick(view)
                    hoverCell = cx to cy
                    hoverIntent = nextIntent
                }
            }
            val handleDragEnd: () -> Unit = {
                edgeHoverDelta = 0
                val target = hoverCell
                val preferMerge = hoverIntent == DropIntent.MERGE_FOLDER
                val releaseOffset = dragOffset
                val droppedToDock = onDropToDock?.invoke(
                    item.id,
                    Offset(
                        x = gridRootOrigin.x + (item.cellX + 0.5f) * cellWPx + releaseOffset.x,
                        y = gridRootOrigin.y + (item.cellY + 0.5f) * cellHPx + releaseOffset.y,
                    ),
                ) == true
                val moved = !droppedToDock && target != null && (target.first != item.cellX || target.second != item.cellY)
                val startSettle = if (moved) {
                    Offset(
                        x = releaseOffset.x - (target.first - item.cellX) * cellWPx,
                        y = releaseOffset.y - (target.second - item.cellY) * cellHPx,
                    )
                } else {
                    releaseOffset
                }
                draggingId = null
                dragOffset = Offset.Zero
                hoverCell = null
                hoverIntent = DropIntent.MOVE_TO_EMPTY
                onDragStateChanged(false)
                if (moved) {
                    onMoveOrMerge(item.id, pageIndex, target.first, target.second, preferMerge)
                }
                if (!droppedToDock) {
                    settlingId = item.id
                    scope.launch {
                        settleAnim.snapTo(startSettle)
                        settleAnim.animateTo(Offset.Zero, FaserfMotion.dragSettle())
                        if (settlingId == item.id) settlingId = null
                    }
                }
            }
            val handleDragStart: (() -> Unit)? = if (config.lockLayout) null else {
                {
                    draggingId = item.id
                    dragOffset = Offset.Zero
                    hoverCell = item.cellX to item.cellY
                    hoverIntent = DropIntent.MOVE_TO_EMPTY
                    onDragStateChanged(true)
                }
            }

            Box(
                modifier = Modifier
                    .zIndex(if (isDragging) 10f else 0f)
                    .offset(x = baseX, y = baseY)
                    .size(tileW, tileH)
                    .padding(spacingPad)
                    .graphicsLayer {
                        if (isDragging) {
                            translationX = dragOffset.x
                            translationY = dragOffset.y
                            scaleX = 1.08f
                            scaleY = 1.08f
                            alpha = 0.94f
                        } else if (isSettling) {
                            translationX = settleAnim.value.x
                            translationY = settleAnim.value.y
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                when (item) {
                    is PhoneGridItem.AppTile -> {
                        val entry = resolveProfileEntry(item.packageName, item.userSerial, appsByRef, appsByPkg)
                        if (entry != null) {
                            PhoneAdaptiveIconTile(
                                entry = entry,
                                config = scaledTileCfg,
                                showLabel = scaledTileCfg.showHomeLabels && (cellMetrics?.showLabelFits ?: true),
                                badgeCount = if (entry.isWorkProfile) 0 else badges[entry.packageName]?.count ?: 0,
                                cellMetrics = cellMetrics,
                                onClick = { rect ->
                                    if (resizingWidgetId != null) onSetResizingWidget(null)
                                    else onLaunchApp(entry, rect)
                                },
                                onLongClick = { rect -> onLongPressApp(entry, item, rect) },
                                onDragStart = handleDragStart?.let { start -> { start() } },
                                onDragMove = handleDragMove,
                                onDragEnd = handleDragEnd,
                                onSwipeUp = if (config.swipeOnIconEnabled && !item.swipeShortcutId.isNullOrBlank()) {
                                    { rect ->
                                        val sc = PhoneShortcuts.loadForPackage(context, entry.packageName)
                                            .firstOrNull { it.id == item.swipeShortcutId }
                                        if (sc != null) PhoneShortcuts.launch(context, sc, view, rect)
                                    }
                                } else null,
                            )
                        }
                    }

                    is PhoneGridItem.ShortcutTile -> {
                        val entry = resolveProfileEntry(item.packageName, item.userSerial, appsByRef, appsByPkg)
                        if (entry != null) {
                            PhoneAdaptiveIconTile(
                                entry = entry.copy(name = item.label.ifBlank { entry.name }),
                                config = config,
                                showLabel = config.showHomeLabels,
                                onClick = { rect -> onLaunchShortcut(item, rect) },
                                onLongClick = { if (!config.lockLayout) onRemoveItem(item.id) },
                                onDragStart = handleDragStart?.let { start -> { start() } },
                                onDragMove = handleDragMove,
                                onDragEnd = handleDragEnd,
                            )
                        }
                    }

                    is PhoneGridItem.FolderTile -> {
                        val entries = item.packages.mapNotNull { resolveEncodedProfileEntry(it, appsByRef, appsByPkg) }
                        val count = entries.sumOf { if (it.isWorkProfile) 0 else badges[it.packageName]?.count ?: 0 }
                        PhoneFolderPreviewTile(
                            title = item.title,
                            entries = entries,
                            config = scaledTileCfg,
                            showLabel = scaledTileCfg.showHomeLabels && (cellMetrics?.showLabelFits ?: true),
                            badgeCount = count,
                            cellMetrics = cellMetrics,
                            onClick = { rect -> onOpenFolder(item, rect) },
                            onDragStart = handleDragStart?.let { start -> { start() } },
                            onDragMove = handleDragMove,
                            onDragEnd = handleDragEnd,
                            onSwipeUp = if (item.swipeFirstApp && entries.isNotEmpty()) {
                                { rect -> onLaunchApp(entries.first(), rect) }
                            } else null,
                        )
                    }

                    is PhoneGridItem.SmartWidgetTile -> {
                        val isResizing = resizingWidgetId == item.id
                        Box(
                            modifier = Modifier.fillMaxSize().longPressOverlayTrigger(item.id, !config.lockLayout && !isResizing) {
                                PhoneHaptics.longPress(view); onSetResizingWidget(item.id)
                            },
                        ) {
                            SmartWidgetGridCard(
                                tile = item,
                                isResizing = isResizing,
                                onClick = { if (isResizing) onSetResizingWidget(null) },
                                widgetContext = smartWidgetContext,
                                onLongClick = { if (!config.lockLayout && !isResizing) { PhoneHaptics.longPress(view); onSetResizingWidget(item.id) } },
                                onExitResize = { onSetResizingWidget(null) },
                                onOpenStudio = onOpenWidgetStudio?.let { cb -> { tab -> cb(item, tab) } },
                            )
                            if (isResizing) {
                                WidgetResizeFrame(
                                    onGrowX = { onResizeWidget(item.id, item.spanX + 1, item.spanY) },
                                    onShrinkX = { onResizeWidget(item.id, item.spanX - 1, item.spanY) },
                                    onGrowY = { onResizeWidget(item.id, item.spanX, item.spanY + 1) },
                                    onShrinkY = { onResizeWidget(item.id, item.spanX, item.spanY - 1) },
                                    onCustomize = onOpenWidgetStudio?.let { cb -> { cb(item, 0); onSetResizingWidget(null) } },
                                    onStack = onOpenWidgetStudio?.let { cb -> { cb(item, 2); onSetResizingWidget(null) } },
                                    onRemove = { onRemoveItem(item.id); onSetResizingWidget(null) },
                                    onDone = { onSetResizingWidget(null) },
                                )
                            }
                        }
                    }

                    is PhoneGridItem.WidgetTile -> {
                        val isResizing = resizingWidgetId == item.id
                        val widgetInfo = remember(item.appWidgetId) {
                            runCatching { AppWidgetManager.getInstance(context).getAppWidgetInfo(item.appWidgetId) }.getOrNull()
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(4.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .longPressOverlayTrigger(item.id, !config.lockLayout && !isResizing) {
                                    PhoneHaptics.longPress(view); onSetResizingWidget(item.id)
                                }
                                .let { mod ->
                                    if (isResizing) mod.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(22.dp))
                                    else mod
                                },
                        ) {
                            if (widgetInfo != null) {
                                val wDp = (tileW.value - 8f).toInt().coerceAtLeast(40)
                                val hDp = (tileH.value - 8f).toInt().coerceAtLeast(40)
                                val lastSizeTag = remember(item.id) { mutableStateOf<Pair<Int, Int>?>(null) }
                                AndroidView(
                                    factory = { ctx ->
                                        widgetHost.createView(ctx, item.appWidgetId, widgetInfo).apply {
                                            setAppWidget(item.appWidgetId, widgetInfo)
                                            setOnLongClickListener {
                                                if (!config.lockLayout && resizingWidgetId != item.id) {
                                                    PhoneHaptics.longPress(view); onSetResizingWidget(item.id)
                                                }
                                                true
                                            }
                                        }
                                    },
                                    update = { hv ->
                                        val targetSize = wDp to hDp
                                        if (lastSizeTag.value != targetSize) {
                                            lastSizeTag.value = targetSize
                                            val opts = Bundle().apply {
                                                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, wDp)
                                                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, wDp)
                                                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, hDp)
                                                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, hDp)
                                                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                                                    putParcelableArrayList(
                                                        AppWidgetManager.OPTION_APPWIDGET_SIZES,
                                                        arrayListOf(android.util.SizeF(wDp.toFloat(), hDp.toFloat())),
                                                    )
                                                }
                                            }
                                            runCatching { hv.updateAppWidgetOptions(opts) }
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else if (item.provider.isNotBlank()) {
                                UnboundOsWidgetBindSlot(
                                    itemId = item.id,
                                    appWidgetId = item.appWidgetId,
                                    provider = item.provider,
                                    widgetHost = widgetHost,
                                    modifier = Modifier.align(Alignment.Center),
                                )
                            } else {
                                Text(
                                    text = "Widget unavailable",
                                    color = Color(0xB3FFFFFF),
                                    fontSize = 12.sp,
                                    modifier = Modifier.align(Alignment.Center),
                                )
                            }
                            if (isResizing) {
                                WidgetResizeFrame(
                                    onGrowX = { onResizeWidget(item.id, item.spanX + 1, item.spanY) },
                                    onShrinkX = { onResizeWidget(item.id, item.spanX - 1, item.spanY) },
                                    onGrowY = { onResizeWidget(item.id, item.spanX, item.spanY + 1) },
                                    onShrinkY = { onResizeWidget(item.id, item.spanX, item.spanY - 1) },
                                    onRemove = { onRemoveItem(item.id); onSetResizingWidget(null) },
                                    onDone = { onSetResizingWidget(null) },
                                )
                            }
                        }
                    }
                }
            }
            }
        }
    }
}
