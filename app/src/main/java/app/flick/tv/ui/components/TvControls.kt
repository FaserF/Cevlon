package app.flick.tv.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.ui.theme.FlickColors
import app.flick.tv.ui.theme.TvLayout
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.motion.rememberEffectiveMotionMode
import de.faserf.tokens.FaserfMotionMode

/**
 * Projectivy-grade zero-FBO focus surface:
 * - Unfocused cards render with ZERO `graphicsLayer`, ZERO `zIndex`, and ZERO `border`
 *   (eliminates 25–30 Skia OpenGL ES Scratch RenderTargets per frame on Mali-G31).
 * - Only the single focused card receives scale + border + elevated zIndex.
 */
@Composable
fun TvFocusSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onFocusChanged: ((Boolean) -> Unit)? = null,
    shape: Shape = RoundedCornerShape(TvLayout.CardRadius),
    interactionSource: MutableInteractionSource? = null,
    containerColor: Color = FlickColors.Surface,
    focusedContainerColor: Color = FlickColors.FocusBackground,
    focusedContentColor: Color = FlickColors.FocusForeground,
    focusedScale: Float = 1.06f,
    focusedBorderColor: Color = FlickColors.FocusBackground,
    focusedBorderWidth: Dp = 2.dp,
    @Suppress("UNUSED_PARAMETER") focusedGlowColor: Color = Color.Transparent,
    @Suppress("UNUSED_PARAMETER") focusedGlowElevation: Dp = 6.dp,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val interactions = interactionSource ?: remember { MutableInteractionSource() }
    val motionMode = rememberEffectiveMotionMode()
    var isFocused by remember { mutableStateOf(false) }
    val isPressed by interactions.collectIsPressedAsState()
    val bgColor = if (isFocused) focusedContainerColor else containerColor
    val contentColor = if (isFocused) focusedContentColor else FlickColors.Foreground
    val targetScale = when {
        !isFocused -> 1f
        isPressed && FaserfMotionMode.allowsFunctionalFeedback(motionMode) -> focusedScale * 0.96f
        else -> focusedScale
    }
    val animScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = when (motionMode) {
            FaserfMotionMode.FULL -> spring(dampingRatio = 0.68f, stiffness = 560f)
            FaserfMotionMode.SUBTLE -> spring(dampingRatio = 0.85f, stiffness = 480f)
            FaserfMotionMode.REDUCED -> snap()
        },
        label = "tv_focus_scale",
    )

    // Keep one stable modifier chain so RenderNodes are never torn down/reallocated on focus flips.
    val focusMod = modifier
        .zIndex(if (isFocused) 10f else 0f)
        .graphicsLayer {
            scaleX = animScale
            scaleY = animScale
        }
        .clip(shape)
        .background(bgColor)
        .then(if (isFocused) Modifier.border(focusedBorderWidth, focusedBorderColor, shape) else Modifier)
        .onFocusChanged { fs ->
            val f = fs.isFocused
            if (isFocused != f) isFocused = f
            onFocusChanged?.invoke(f)
        }
        .semantics { role = Role.Button }
        .let { m -> if (enabled) m.tvRemoteInput(interactions, onClick, onLongClick) else m }
        .clickable(enabled = enabled, interactionSource = interactions, indication = null, onClick = onClick)
        .focusable(enabled = enabled, interactionSource = interactions)

    Box(modifier = focusMod) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            content()
        }
    }
}

/** Visible icon only; the name remains available to accessibility services. */
@Composable
fun TvAction(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    TvFocusSurface(
        onClick = onClick,
        onLongClick = onLongClick,
        enabled = enabled,
        modifier = modifier.size(TvLayout.TopActionSize).semantics { contentDescription = label },
        shape = CircleShape,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.align(Alignment.Center).size(18.dp))
    }
}

/**
 * Unified dark-glass TV filter pill.
 * Uses translucent dark fills and accent borders across inactive, active, and D-Pad focused states
 * so filter bars blend into the launcher UI without jarring solid white focus slabs.
 */
@Composable
fun TvFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accentColor: Color = M3Theme.colorScheme.primary,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    focusedScale: Float = 1.05f,
    content: @Composable RowScope.() -> Unit,
) {
    val shape = RoundedCornerShape(999.dp)
    val cs = M3Theme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) accentColor.copy(alpha = 0.30f) else cs.surfaceContainer.copy(alpha = 0.42f),
            contentColor = if (selected) cs.onSurface else cs.onSurface.copy(alpha = 0.86f),
            focusedContainerColor = if (selected) accentColor.copy(alpha = 0.46f) else cs.surfaceContainerHighest.copy(alpha = 0.88f),
            focusedContentColor = cs.onSurface,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                BorderStroke(1.dp, if (selected) accentColor.copy(alpha = 0.90f) else M3ExpressiveTokens.GlassHairline),
                shape = shape,
            ),
            focusedBorder = Border(BorderStroke(1.5.dp, accentColor), shape = shape),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = focusedScale),
    ) {
        Row(
            modifier = Modifier.padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            content = content,
        )
    }
}

/** Convenience overload for plain-text TV filter chips. */
@Composable
fun TvFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accentColor: Color = M3Theme.colorScheme.primary,
    fontSize: TextUnit = 11.sp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    focusedScale: Float = 1.05f,
) {
    TvFilterChip(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        accentColor = accentColor,
        contentPadding = contentPadding,
        focusedScale = focusedScale,
    ) {
        Text(
            text = label,
            fontSize = fontSize,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}
