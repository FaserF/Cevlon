// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import kotlin.math.abs

private val EditGlassSurface = Color(0xD90B1220)
private val EditGlassCard = Color(0x22FFFFFF)
private val EditGlassBorder = Color(0x30FFFFFF)
private val EditGlassText = Color(0xFFF8FAFC)
private val EditGlassMuted = Color(0xB8CBD5E1)
private val EditGlassAccent = Color(0xFF93C5FD)

internal sealed interface PageIndicatorTapAction {
    data class SelectPage(val index: Int) : PageIndicatorTapAction
    data object TogglePageManager : PageIndicatorTapAction
    data object NoOp : PageIndicatorTapAction
}

internal fun resolvePageIndicatorIndex(xPx: Float, widthPx: Float, totalPages: Int): Int {
    if (totalPages <= 1 || widthPx <= 0f) return 0
    val fraction = (xPx / widthPx).coerceIn(0f, 0.9999f)
    return (fraction * totalPages).toInt().coerceIn(0, totalPages - 1)
}

internal fun resolvePageIndicatorTapAction(
    tappedIndex: Int,
    currentIndex: Int,
    totalPages: Int,
    hasPageManager: Boolean,
): PageIndicatorTapAction = when {
    totalPages <= 1 -> if (hasPageManager) PageIndicatorTapAction.TogglePageManager else PageIndicatorTapAction.NoOp
    tappedIndex != currentIndex -> PageIndicatorTapAction.SelectPage(tappedIndex)
    hasPageManager -> PageIndicatorTapAction.TogglePageManager
    else -> PageIndicatorTapAction.NoOp
}

/**
 * Interactive iOS-style page indicator capsule for the Phone launcher:
 * - Tap inactive icon/dot to jump, tap active or long-press to toggle Page Manager
 * - Drag or hold-and-slide horizontally to scrub across pages with haptic ticks
 */
@Composable
fun PhonePageIndicatorRow(
    pageCount: Int,
    defaultHomePage: Int,
    currentPagerPage: Int,
    onSelectPagerPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
    hasMinusOne: Boolean = true,
    editMode: Boolean = false,
    onScrubPagerPage: ((Int) -> Unit)? = null,
    onTogglePageManager: (() -> Unit)? = null,
) {
    val view = LocalView.current
    val minusOneOffset = if (hasMinusOne) 1 else 0
    val total = (pageCount + minusOneOffset).coerceAtLeast(if (hasMinusOne) 2 else 1)
    val clampedHome = defaultHomePage.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
    val homePagerIdx = clampedHome + minusOneOffset

    var isPressed by remember { mutableStateOf(false) }
    var isScrubbing by remember { mutableStateOf(false) }
    var pillWidthPx by remember { mutableStateOf(0f) }

    val curTotal by rememberUpdatedState(total); val curPage by rememberUpdatedState(currentPagerPage)
    val curWidthPx by rememberUpdatedState(pillWidthPx); val curOnSelect by rememberUpdatedState(onSelectPagerPage)
    val curOnScrub by rememberUpdatedState(onScrubPagerPage); val curOnToggle by rememberUpdatedState(onTogglePageManager)

    val pillBg by animateColorAsState(
        targetValue = when { isScrubbing -> Color(0x52FFFFFF); isPressed -> Color(0x3DFFFFFF); editMode -> Color(0x38FFFFFF); else -> Color(0x1E000000) },
        label = "page_ind_pill_bg",
    )
    val pillBorder by animateColorAsState(if (isScrubbing || isPressed || editMode) Color(0x66FFFFFF) else Color(0x28FFFFFF), label = "page_ind_pill_border")
    val pillScale by animateFloatAsState(when { isScrubbing -> 1.12f; isPressed -> 1.06f; else -> 1f }, label = "page_ind_pill_scale")

    Box(modifier = modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
        Row(
            modifier = Modifier
                .graphicsLayer { scaleX = pillScale; scaleY = pillScale }
                .clip(CircleShape)
                .background(pillBg)
                .border(1.dp, pillBorder, CircleShape)
                .onSizeChanged { pillWidthPx = it.width.toFloat() }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        down.consume(); isPressed = true
                        val startX = down.position.x
                        val dragThreshold = viewConfiguration.touchSlop * 0.6f
                        var lastScrubbed = curPage; var released = false; var scrubbing = false
                        try {
                            val timedOut = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                while (true) {
                                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                    if (ch == null || !ch.pressed) { ch?.consume(); released = true; break }
                                    if (!scrubbing && abs(ch.position.x - startX) > dragThreshold) { scrubbing = true; isScrubbing = true }
                                    if (scrubbing) {
                                        ch.consume()
                                        val idx = resolvePageIndicatorIndex(ch.position.x, curWidthPx, curTotal)
                                        if (idx != lastScrubbed) { lastScrubbed = idx; PhoneHaptics.tick(view); (curOnScrub ?: curOnSelect)(idx) }
                                    }
                                }
                                false
                            } ?: true
                            if (released && !scrubbing) {
                                val idx = resolvePageIndicatorIndex(startX, curWidthPx, curTotal)
                                when (resolvePageIndicatorTapAction(idx, curPage, curTotal, curOnToggle != null)) {
                                    is PageIndicatorTapAction.SelectPage -> { PhoneHaptics.tick(view); curOnSelect(idx) }
                                    PageIndicatorTapAction.TogglePageManager -> { PhoneHaptics.gestureSnap(view); curOnToggle?.invoke() }
                                    PageIndicatorTapAction.NoOp -> Unit
                                }
                            } else if (timedOut && !scrubbing) {
                                PhoneHaptics.gestureSnap(view)
                                while (true) {
                                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                                    if (ch == null || !ch.pressed) { ch?.consume(); if (!scrubbing) curOnToggle?.invoke(); break }
                                    if (!scrubbing && abs(ch.position.x - startX) > dragThreshold) { scrubbing = true; isScrubbing = true }
                                    if (scrubbing) {
                                        ch.consume()
                                        val idx = resolvePageIndicatorIndex(ch.position.x, curWidthPx, curTotal)
                                        if (idx != lastScrubbed) { lastScrubbed = idx; PhoneHaptics.tick(view); (curOnScrub ?: curOnSelect)(idx) }
                                    }
                                }
                            }
                        } finally { isPressed = false; isScrubbing = false }
                    }
                }
                .padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(total) { pagerIdx ->
                val selected = currentPagerPage == pagerIdx
                val tint by animateColorAsState(if (selected) Color.White else Color(0x88FFFFFF), label = "page_ind_tint")
                val dotW by animateDpAsState(if (selected) 14.dp else 6.dp, label = "page_ind_dot_w")
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 3.dp, vertical = 2.dp)) {
                    when {
                        hasMinusOne && pagerIdx == 0 -> Icon(
                            imageVector = Icons.Rounded.Explore,
                            contentDescription = "Discover",
                            tint = tint,
                            modifier = Modifier.size(if (selected) 13.dp else 11.dp),
                        )
                        pagerIdx == homePagerIdx -> Icon(
                            imageVector = Icons.Rounded.Home,
                            contentDescription = stringResource(R.string.phone_pages_home_badge),
                            tint = tint,
                            modifier = Modifier.size(if (selected) 14.dp else 11.dp),
                        )
                        else -> Box(modifier = Modifier.size(width = dotW, height = 6.dp).clip(CircleShape).background(tint))
                    }
                }
            }
        }
    }
}

/**
 * Single unified wallpaper-safe Dark Glass Edit & Page Manager sheet shown while
 * `editMode == true` (QSB is hidden so Edit Mode stays sleek in both Light & Dark OS themes).
 */
@Composable
fun PhoneHomeEditCluster(
    workspace: PhoneWorkspaceState,
    currentWorkspacePage: Int,
    onSelectPage: (Int) -> Unit,
    onAddPage: () -> Unit,
    onMovePage: (from: Int, to: Int) -> Unit,
    onSetDefaultHome: (Int) -> Unit,
    onDeletePage: (pageIndex: Int, moveItemsToAdjacent: Boolean) -> Unit,
    onCompactPage: () -> Unit = {},
    onWallpapers: () -> Unit,
    onWidgets: () -> Unit,
    onHomeSettings: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val counts = remember(workspace.items, workspace.pageCount) {
        IntArray(workspace.pageCount).also { arr ->
            workspace.items.forEach { if (it.page in arr.indices) arr[it.page]++ }
        }
    }
    var pendingDelete by remember { mutableStateOf<Int?>(null) }
    val activeIdx = currentWorkspacePage.coerceIn(0, (workspace.pageCount - 1).coerceAtLeast(0))
    val isActiveHome = activeIdx == workspace.defaultHomePage

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(EditGlassSurface)
            .border(1.dp, EditGlassBorder, RoundedCornerShape(26.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Row 1: Compact page selector chips + inline page actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (idx in 0 until workspace.pageCount) {
                    val selected = idx == activeIdx
                    val isHome = idx == workspace.defaultHomePage
                    val count = counts.getOrElse(idx) { 0 }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .widthIn(min = 48.dp)
                            .clip(CircleShape)
                            .background(if (selected) EditGlassAccent.copy(alpha = 0.24f) else EditGlassCard)
                            .border(1.dp, if (selected) EditGlassAccent else Color.Transparent, CircleShape)
                            .clickable { onSelectPage(idx) }
                            .padding(horizontal = 12.dp),
                    ) {
                        if (isHome) {
                            Icon(Icons.Rounded.Home, contentDescription = null, tint = EditGlassAccent, modifier = Modifier.size(13.dp))
                        }
                        Text(
                            text = "${idx + 1}",
                            color = EditGlassText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        if (count == 0) {
                            Text(
                                text = "· ${stringResource(R.string.phone_pages_empty)}",
                                color = EditGlassMuted,
                                fontSize = 10.sp,
                                maxLines = 1,
                            )
                        }
                    }
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onAddPage),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(EditGlassCard)
                            .border(1.dp, EditGlassAccent.copy(alpha = 0.55f), CircleShape),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.phone_pages_new_page), tint = EditGlassAccent, modifier = Modifier.size(18.dp))
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                PageActionIcon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.phone_pages_move_left), activeIdx > 0) {
                    onMovePage(activeIdx, activeIdx - 1)
                }
                PageActionIcon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.phone_pages_move_right), activeIdx < workspace.pageCount - 1) {
                    onMovePage(activeIdx, activeIdx + 1)
                }
                PageActionIcon(Icons.Rounded.Home, stringResource(R.string.phone_pages_set_home), !isActiveHome, if (isActiveHome) EditGlassAccent else EditGlassText) {
                    onSetDefaultHome(activeIdx)
                }
                PageActionIcon(Icons.Rounded.DeleteOutline, stringResource(R.string.phone_pages_delete), workspace.pageCount > 1, Color(0xFFFCA5A5)) {
                    val c = counts.getOrElse(activeIdx) { 0 }
                    if (c == 0) onDeletePage(activeIdx, false) else pendingDelete = activeIdx
                }
            }
        }

        HorizontalDivider(color = EditGlassBorder.copy(alpha = 0.5f))

        // Row 2: Single clean 5-action edit bar (no duplicate +Page)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassEditAction(Icons.Rounded.Wallpaper, stringResource(R.string.phone_pages_edit_wallpaper), onWallpapers)
            GlassEditAction(Icons.Rounded.Widgets, stringResource(R.string.phone_pages_edit_widgets), onWidgets)
            GlassEditAction(Icons.Rounded.AutoFixHigh, stringResource(R.string.phone_pages_clean_up), onCompactPage)
            GlassEditAction(Icons.Rounded.Tune, stringResource(R.string.phone_pages_edit_settings), onHomeSettings)
            GlassEditAction(Icons.Rounded.Check, stringResource(R.string.phone_pages_edit_done), onDone, accent = true)
        }
    }

    pendingDelete?.let { delIdx ->
        val itemCount = counts.getOrElse(delIdx) { 0 }
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.phone_pages_delete_title, delIdx + 1)) },
            text = { Text(stringResource(R.string.phone_pages_delete_body, itemCount)) },
            confirmButton = {
                TextButton(onClick = { pendingDelete = null; onDeletePage(delIdx, true) }) {
                    Text(stringResource(R.string.phone_pages_delete_move))
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { pendingDelete = null }) {
                        Text(stringResource(android.R.string.cancel))
                    }
                    Spacer(Modifier.width(4.dp))
                    TextButton(onClick = { pendingDelete = null; onDeletePage(delIdx, false) }) {
                        Text(stringResource(R.string.phone_pages_delete_drop), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
        )
    }
}

@Composable
private fun GlassEditAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    accent: Boolean = false,
) {
    val fg = if (accent) EditGlassAccent else EditGlassText
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Icon(icon, contentDescription = label, tint = fg, modifier = Modifier.size(21.dp))
        Text(label, color = if (accent) EditGlassAccent else EditGlassMuted, fontSize = 10.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PageActionIcon(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    tint: Color = EditGlassText,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) tint else tint.copy(alpha = 0.28f),
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * Lightweight dialog triggered from the long-press popup ("Move to page…")
 * to send any pinned Home tile directly to an existing page or a new page.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun PhoneMoveToPageDialog(
    pageCount: Int,
    currentItemPage: Int,
    defaultHomePage: Int,
    onSelectPage: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.phone_pages_move_to_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 6.dp),
            )
            for (p in 0 until pageCount) {
                val isCurrent = p == currentItemPage
                val isHome = p == defaultHomePage
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isCurrent) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .clickable(enabled = !isCurrent) { onSelectPage(p); onDismiss() }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.phone_pages_label_fmt, p + 1),
                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                    )
                    if (isHome) {
                        Icon(Icons.Rounded.Home, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onSelectPage(pageCount); onDismiss() }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.phone_pages_new_page), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
