// SPDX-License-Identifier: MIT
package app.flick.tv.ui

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import de.faserf.designsystem.motion.PredictiveLayerPeekContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow

/**
 * Android 17 true multi-layer Predictive Back ("swipe to preview next layer") container.
 * Delegates rendering directly to centralized [PredictiveLayerPeekContainer] in `compose-designsystem`.
 */
@Composable
fun PredictiveBackScrubContainer(
    enabled: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    maxShiftDp: Float = 28f,
    minScale: Float = 0.90f,
    maxCornerDp: Float = 28f,
    reducedMotion: Boolean = false,
    underneathContent: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val progress = remember { Animatable(0f) }
    var swipeEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }

    PredictiveBackHandler(enabled = enabled) { events: Flow<BackEventCompat> ->
        try {
            events.collect { event ->
                swipeEdge = event.swipeEdge
                progress.snapTo(event.progress.coerceIn(0f, 1f))
            }
            onBack()
            progress.snapTo(0f)
        } catch (_: CancellationException) {
            progress.animateTo(0f, spring(dampingRatio = 0.84f, stiffness = 420f))
        }
    }

    PredictiveLayerPeekContainer(
        progress = progress.value,
        swipeEdge = swipeEdge,
        modifier = modifier,
        reducedMotion = reducedMotion,
        underneathContent = underneathContent,
        foregroundContent = content,
    )
}
