// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.ecosystem.platform.PixelHapticsEngine
import kotlinx.coroutines.launch
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.roundToInt

private val DIACRITIC_RE = Regex("\\p{M}+")
private val WORD_SPLIT_RE = Regex("\\s+")

/** Accent-insensitive word-AND list matching. */
fun matchesFindInList(query: String, vararg fields: String): Boolean {
    val normQuery = foldAccents(query.trim())
    if (normQuery.isEmpty()) return true
    val words = normQuery.split(WORD_SPLIT_RE).filter { it.isNotEmpty() }
    if (words.isEmpty()) return true
    val haystack = fields.joinToString(" ") { foldAccents(it) }
    return words.all { haystack.contains(it) }
}

private fun foldAccents(input: String): String =
    DIACRITIC_RE.replace(Normalizer.normalize(input, Normalizer.Form.NFD), "").lowercase()

/** Smooth scroll velocity proportional to pointer proximity to LazyColumn edges (Queue Edit mode). */
fun computeEdgeAutoScrollDelta(
    pointerY: Float,
    containerHeight: Float,
    edgeThresholdPx: Float = 140f,
    maxSpeedPx: Float = 24f,
): Float {
    if (containerHeight <= 0f || edgeThresholdPx <= 0f) return 0f
    return when {
        pointerY < edgeThresholdPx -> -maxSpeedPx * (1f - (pointerY / edgeThresholdPx).coerceIn(0f, 1f))
        pointerY > containerHeight - edgeThresholdPx -> {
            val dist = containerHeight - pointerY
            maxSpeedPx * (1f - (dist / edgeThresholdPx).coerceIn(0f, 1f))
        }
        else -> 0f
    }
}

@Composable
fun FindInListBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String = "Find in list…",
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        placeholder = { Text(placeholder, fontSize = 13.sp) },
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Rounded.Close, contentDescription = "Clear filter")
                }
            }
        },
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
fun SwipeToQueueRow(
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val offsetX = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val view = LocalView.current
    val threshold = 130f

    Box(modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))) {
        if (offsetX.value > 8f) {
            Row(
                Modifier
                    .matchParentSize()
                    .background(Color(0xFF0EA5E9).copy(alpha = (offsetX.value / threshold).coerceIn(0.2f, 0.9f)))
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = "Add to queue", tint = Color.White)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .pointerInput(Unit) {
                    var armed = false
                    var firedHaptic = false
                    detectHorizontalDragGestures(
                        onDragStart = {
                            armed = false
                            firedHaptic = false
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            val dx = offsetX.value + dragAmount
                            if (dx > 0f && abs(dx) > 6f) {
                                change.consume()
                                val clamped = dx.coerceIn(0f, threshold * 1.4f)
                                scope.launch { offsetX.snapTo(clamped) }
                                armed = clamped >= threshold
                                if (armed && !firedHaptic) {
                                    firedHaptic = true
                                    PixelHapticsEngine.elasticTick(ctx, view)
                                }
                            }
                        },
                        onDragEnd = {
                            if (armed) onQueue()
                            scope.launch { offsetX.animateTo(0f, spring(dampingRatio = 0.65f, stiffness = 420f)) }
                        },
                        onDragCancel = {
                            scope.launch { offsetX.animateTo(0f, spring(dampingRatio = 0.65f, stiffness = 420f)) }
                        },
                    )
                },
        ) {
            content()
        }
    }
}

@Composable
fun SwipeToPinLibraryRow(
    pinned: Boolean,
    onTogglePin: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val offsetX = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val view = LocalView.current
    val threshold = 130f

    Box(modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))) {
        if (offsetX.value > 8f) {
            Row(
                Modifier
                    .matchParentSize()
                    .background(Color(0xFF10B981).copy(alpha = (offsetX.value / threshold).coerceIn(0.2f, 0.9f)))
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.PushPin, contentDescription = if (pinned) "Unpin" else "Pin", tint = Color.White)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .pointerInput(pinned) {
                    var armed = false
                    var firedHaptic = false
                    detectHorizontalDragGestures(
                        onDragStart = {
                            armed = false
                            firedHaptic = false
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            val dx = offsetX.value + dragAmount
                            if (dx > 0f && abs(dx) > 6f) {
                                change.consume()
                                val clamped = dx.coerceIn(0f, threshold * 1.4f)
                                scope.launch { offsetX.snapTo(clamped) }
                                armed = clamped >= threshold
                                if (armed && !firedHaptic) {
                                    firedHaptic = true
                                    PixelHapticsEngine.elasticTick(ctx, view)
                                }
                            }
                        },
                        onDragEnd = {
                            if (armed) onTogglePin()
                            scope.launch { offsetX.animateTo(0f, spring(dampingRatio = 0.65f, stiffness = 420f)) }
                        },
                        onDragCancel = {
                            scope.launch { offsetX.animateTo(0f, spring(dampingRatio = 0.65f, stiffness = 420f)) }
                        },
                    )
                },
        ) {
            content()
        }
    }
}
