// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.apps.AppEntry
import de.faserf.designsystem.adaptive.CellLayoutMetrics
import de.faserf.designsystem.launcher.AdaptiveAppIconRenderer
import de.faserf.designsystem.launcher.CountBadgePill
import de.faserf.designsystem.launcher.ExpressiveFolderPreviewGrid
import de.faserf.designsystem.launcher.ExpressiveFolderTile
import de.faserf.designsystem.launcher.TileBoundsHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val PhoneWallpaperTextShadow = Shadow(
    color = Color(0xCC000000),
    offset = Offset(0f, 1.5f),
    blurRadius = 5f,
)

fun phoneShapeFor(shape: PhoneIconShape): Shape =
    AdaptiveAppIconRenderer.toComposeShape(PhoneIconCache.toLauncherShape(shape))

@Composable
fun rememberCachedPhoneIcon(
    entry: AppEntry,
    shape: PhoneIconShape,
    themed: Boolean,
    iconPackPackage: String = "",
): ImageBitmap? {
    val context = LocalContext.current
    val bgTint = MaterialTheme.colorScheme.secondaryContainer.toArgb()
    val fgTint = MaterialTheme.colorScheme.onSecondaryContainer.toArgb()
    val key = remember(
        entry.packageName,
        entry.componentName,
        entry.userSerial,
        entry.icon != null,
        entry.artwork != null,
        shape,
        themed,
        bgTint,
        fgTint,
        iconPackPackage,
    ) {
        PhoneIconCache.cacheKeyFor(entry, shape, themed, bgTint, fgTint)
    }
    var bitmap by remember(key, iconPackPackage) { mutableStateOf(if (iconPackPackage.isBlank()) PhoneIconCache.peek(key) else null) }
    LaunchedEffect(key, iconPackPackage) {
        if (bitmap == null) {
            bitmap = withContext(Dispatchers.Default) {
                PhoneIconCache.getOrRender(context, entry, shape, themed, bgTint, fgTint, iconPackPackage = iconPackPackage)
            }
        }
    }
    return bitmap
}

@Composable
fun PhoneAdaptiveIconTile(
    entry: AppEntry,
    config: PhoneLauncherConfig,
    showLabel: Boolean,
    badgeCount: Int = 0,
    isAiSuggestion: Boolean = false,
    iconSize: Dp = (62f * config.iconScale).dp,
    cellMetrics: CellLayoutMetrics? = null,
    onClick: (Rect?) -> Unit,
    onLongClick: ((Rect?) -> Unit)? = null,
    onDragStart: ((Offset) -> Unit)? = null,
    onDragMove: ((Offset) -> Unit)? = null,
    onDragEnd: (() -> Unit)? = null,
    onSwipeUp: ((Rect?) -> Unit)? = null,
    fillCellWidth: Boolean = false,
    labelColor: Color? = null,
    themedOverride: Boolean? = null,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val useThemed = themedOverride ?: config.themedIcons
    val bitmap = rememberCachedPhoneIcon(entry, config.iconShape, useThemed, config.iconPackPackage)
    val shape = remember(config.iconShape) { phoneShapeFor(config.iconShape) }
    val boundsHolder = remember { TileBoundsHolder() }
    var tileBounds by remember { mutableStateOf<Rect?>(null) }
    val swipeCoordinator = LocalTileSwipeCoordinator.current
    val swipeCoordKey = remember(entry.packageName, entry.userSerial) {
        "app:${entry.userSerial}:${entry.packageName}:${System.identityHashCode(boundsHolder)}"
    }
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.91f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium),
        label = "iconPressScale",
    )
    val resolvedIconSize = cellMetrics?.iconSizeDp?.dp ?: iconSize
    val resolvedTileWidth = cellMetrics?.tileWidthDp?.dp ?: if (showLabel) 76.dp else (resolvedIconSize + 4.dp)
    val resolvedLabelSp = cellMetrics?.labelSp ?: 11.5f

    androidx.compose.runtime.DisposableEffect(swipeCoordKey, config.swipeOnIconEnabled && onSwipeUp != null, tileBounds) {
        if (config.swipeOnIconEnabled && onSwipeUp != null) {
            swipeCoordinator?.registerSwipeableTile(swipeCoordKey, tileBounds)
        } else {
            swipeCoordinator?.unregister(swipeCoordKey)
        }
        onDispose { swipeCoordinator?.unregister(swipeCoordKey) }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = modifier
            .then(if (fillCellWidth) Modifier.fillMaxWidth() else Modifier.width(resolvedTileWidth))
            .onPlaced { coords ->
                if (coords.isAttached) {
                    val r = coords.boundsInRoot()
                    boundsHolder.rect = r
                    tileBounds = r
                }
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .phoneTilePointerGestures(
                key1 = entry.packageName,
                key2 = entry.userSerial,
                onPressedChange = { pressed = it },
                onTap = {
                    PhoneHaptics.tick(view)
                    onClick(boundsHolder.rect)
                },
                onLongPress = onLongClick?.let { cb ->
                    {
                        PhoneHaptics.longPress(view)
                        cb(boundsHolder.rect)
                    }
                },
                onDragStart = onDragStart,
                onDragMove = onDragMove,
                onDragEnd = onDragEnd,
            )
            .let { mod ->
                if (config.swipeOnIconEnabled && onSwipeUp != null) {
                    val spec = PhoneGestureArbitrator.specFor(config.gestureSensitivity)
                    mod.pointerInput(entry.packageName, config.gestureSensitivity, "swipeUp") {
                        val thresholdPx = spec.iconSwipeUpDp * density
                        awaitEachGesture {
                            try {
                                val down = awaitFirstDown(
                                    requireUnconsumed = false,
                                    pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial,
                                )
                                var totalDx = 0f
                                var totalDy = 0f
                                var fired = false
                                while (true) {
                                    val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                    val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) break
                                    if (fired) {
                                        ch.consume()
                                        continue
                                    }
                                    if (ch.isConsumed) break
                                    totalDx += ch.position.x - ch.previousPosition.x
                                    totalDy += ch.position.y - ch.previousPosition.y
                                    if (totalDy < -thresholdPx && kotlin.math.abs(totalDy) > kotlin.math.abs(totalDx) * spec.verticalDomRatio) {
                                        fired = true
                                        swipeCoordinator?.claimTileSwipe()
                                        PhoneHaptics.tick(view)
                                        onSwipeUp(boundsHolder.rect)
                                        ch.consume()
                                    }
                                }
                            } finally {
                                swipeCoordinator?.releaseTileSwipe()
                            }
                        }
                    }
                } else mod
            }
            .padding(vertical = 1.dp),
    ) {
        Box(modifier = Modifier.size(resolvedIconSize), contentAlignment = Alignment.Center) {
            val useLiveClock = config.liveClockIconEnabled &&
                config.iconPackPackage.isBlank() &&
                isDynamicClockApp(entry)
            val useLiveCalendar = config.liveClockIconEnabled &&
                config.iconPackPackage.isBlank() &&
                isDynamicCalendarApp(entry)
            if (useLiveClock) {
                DynamicClockIcon(
                    shape = shape,
                    themed = useThemed,
                    size = resolvedIconSize,
                    contentDesc = entry.name,
                    modifier = if (isAiSuggestion && config.dockSuggestionRingEnabled) {
                        Modifier.border(2.5.dp, MaterialTheme.colorScheme.tertiaryContainer, shape)
                    } else Modifier,
                )
            } else if (useLiveCalendar) {
                DynamicCalendarIcon(
                    shape = shape,
                    themed = useThemed,
                    size = resolvedIconSize,
                    contentDesc = entry.name,
                    modifier = if (isAiSuggestion && config.dockSuggestionRingEnabled) {
                        Modifier.border(2.5.dp, MaterialTheme.colorScheme.tertiaryContainer, shape)
                    } else Modifier,
                )
            } else Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape)
                    .let { m ->
                        // No dark backing plate behind rendered adaptive icons!
                        if (bitmap == null) m.background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f))
                        else m
                    }
                    .let { m ->
                        if (isAiSuggestion && config.dockSuggestionRingEnabled) {
                            m.border(2.5.dp, MaterialTheme.colorScheme.tertiaryContainer, shape)
                        }
                        else m
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = entry.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = if (entry.isArchived) 0.72f else 1f },
                    )
                } else {
                    de.faserf.designsystem.glass.InstantArtworkPlaceholder(
                        title = entry.name.replace('-', ' ').filter { it.isLetterOrDigit() || it.isWhitespace() }.ifBlank { entry.name },
                        accentSeed = entry.packageName,
                        isBanner = false,
                        isLoading = true,
                        shape = shape,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            if (entry.isWorkProfile) {
                if (config.workProfileMode == PhoneWorkProfileMode.DUPLICATE) {
                    DuplicateAppBadge(
                        ringColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                } else {
                    de.faserf.designsystem.launcher.WorkProfileBadge(
                        ringColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            }
            if (entry.isArchived) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(Color(0xDD0F172A))
                        .border(1.dp, Color(0x66FFFFFF), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CloudDownload,
                        contentDescription = "Archived",
                        tint = Color(0xFFBAE6FD),
                        modifier = Modifier.size(11.dp),
                    )
                }
            }
            if (config.showNotificationDots && config.badgeStyle != PhoneBadgeStyle.OFF && badgeCount > 0) {
                if (config.badgeStyle == PhoneBadgeStyle.DOT) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .border(1.dp, MaterialTheme.colorScheme.surface, CircleShape),
                    )
                } else {
                    CountBadgePill(
                        count = badgeCount,
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.align(Alignment.TopEnd),
                    )
                }
            }
        }
        if (showLabel) {
            Text(
                text = entry.name,
                style = TextStyle(
                    color = labelColor ?: Color.White,
                    fontSize = resolvedLabelSp.sp,
                    lineHeight = (resolvedLabelSp + 2.5f).sp,
                    letterSpacing = (-0.1).sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    shadow = if (labelColor == null) PhoneWallpaperTextShadow else null,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 3.dp),
            )
        }
    }
}

@Composable
fun PhoneFolderPreviewTile(
    title: String,
    entries: List<AppEntry>,
    config: PhoneLauncherConfig,
    showLabel: Boolean,
    badgeCount: Int = 0,
    iconSize: Dp = (62f * config.iconScale).dp,
    cellMetrics: CellLayoutMetrics? = null,
    onClick: (Rect?) -> Unit,
    onSwipeUp: ((Rect?) -> Unit)? = null,
    onLongClick: ((Rect?) -> Unit)? = null,
    onDragStart: ((Offset) -> Unit)? = null,
    onDragMove: ((Offset) -> Unit)? = null,
    onDragEnd: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val shape = remember(config.iconShape) { phoneShapeFor(config.iconShape) }
    val boundsHolder = remember { TileBoundsHolder() }
    var folderBounds by remember { mutableStateOf<Rect?>(null) }
    val folderCoordKey = remember(title) { "folder:$title:${System.identityHashCode(boundsHolder)}" }

    val resolvedMetrics = cellMetrics ?: CellLayoutMetrics(
        columns = config.gridColumns,
        rows = config.gridRows,
        dockSlots = config.dockSlots,
        cellWidthDp = 76f,
        cellHeightDp = iconSize.value + 20f,
        tileWidthDp = 76f,
        iconSizeDp = iconSize.value,
        badgeSizeDp = 18f,
        labelSp = 11.5f,
        showLabelFits = showLabel,
        horizontalEdgePaddingDp = 8f,
        targetIconBitmapPx = 192,
    )

    val swipeCoordinator = LocalTileSwipeCoordinator.current
    val swipeModifier = if (onSwipeUp != null) {
        val spec = PhoneGestureArbitrator.specFor(config.gestureSensitivity)
        Modifier.pointerInput(title, config.gestureSensitivity, "folderSwipe") {
            val thresholdPx = (spec.iconSwipeUpDp * 0.85f) * density
            awaitEachGesture {
                try {
                    val down = awaitFirstDown(
                        requireUnconsumed = false,
                        pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial,
                    )
                    var totalDx = 0f
                    var totalDy = 0f
                    var fired = false
                    while (true) {
                        val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        if (fired) {
                            ch.consume()
                            continue
                        }
                        if (ch.isConsumed) break
                        val dx = ch.position.x - ch.previousPosition.x
                        val dy = ch.position.y - ch.previousPosition.y
                        totalDx += dx
                        totalDy += dy
                        if (totalDy < -thresholdPx && kotlin.math.abs(totalDy) > kotlin.math.abs(totalDx) * spec.verticalDomRatio) {
                            fired = true
                            swipeCoordinator?.claimTileSwipe()
                            PhoneHaptics.tick(view)
                            onSwipeUp(boundsHolder.rect)
                            ch.consume()
                        }
                    }
                } finally {
                    swipeCoordinator?.releaseTileSwipe()
                }
            }
        }
    } else Modifier

    androidx.compose.runtime.DisposableEffect(folderCoordKey, onSwipeUp != null, folderBounds) {
        if (onSwipeUp != null) swipeCoordinator?.registerSwipeableTile(folderCoordKey, folderBounds)
        else swipeCoordinator?.unregister(folderCoordKey)
        onDispose { swipeCoordinator?.unregister(folderCoordKey) }
    }

    val dragModifier = if (!config.lockLayout && onDragStart != null && onDragMove != null && onDragEnd != null) {
        Modifier.pointerInput(title, "folderDrag") {
            detectDragGesturesAfterLongPress(
                onDragStart = { off -> PhoneHaptics.longPress(view); onLongClick?.invoke(boundsHolder.rect); onDragStart(off) },
                onDrag = { change, amount -> change.consume(); onDragMove(amount) },
                onDragEnd = { onDragEnd() },
                onDragCancel = { onDragEnd() },
            )
        }
    } else Modifier

    ExpressiveFolderTile(
        label = title,
        metrics = resolvedMetrics,
        badgeCount = if (config.showNotificationDots) badgeCount else 0,
        showLabel = showLabel,
        iconShape = PhoneIconCache.toLauncherShape(config.iconShape),
        boundsHolder = boundsHolder,
        onClick = {
            PhoneHaptics.tick(view)
            onClick(boundsHolder.rect)
        },
        modifier = modifier
            .onPlaced { coords -> if (coords.isAttached) folderBounds = coords.boundsInRoot() }
            .then(dragModifier)
            .then(swipeModifier),
    ) { _ ->
        ExpressiveFolderPreviewGrid(items = entries) { app ->
            val bmp = rememberCachedPhoneIcon(app, config.iconShape, config.themedIcons, config.iconPackPackage)
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(shape),
                )
            }
        }
    }
}
