package de.faserf.mediahub.tv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.clearPlaybackQueue
import de.faserf.mediahub.controller.setAbLoopPoint
import de.faserf.mediahub.controller.updateAudioLab

/**
 * 10-foot TV controls for Sleep Timer, A-B Loop, Vocal Suppression, and Queue clear
 * with explicit active-state badges, focus rings, and `>= 14sp` typography.
 */
@Composable
fun TvAudioLabParityRow(controller: FaserfPlaybackController, modifier: Modifier = Modifier) {
    val ui by controller.uiState.collectAsState()
    val abLoop = ui.audioLab.abLoop
    val abActive = abLoop.startMs != null || abLoop.endMs != null
    val abLabel = when {
        abLoop.startMs != null && abLoop.endMs != null -> "A-B Loop: ON (Reset)"
        abLoop.startMs != null -> "A-B Start Set (Reset)"
        else -> "A-B Reset"
    }
    LazyRow(
        modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(listOf(0, 15, 30, 45, 60), key = { "sleep_$it" }) { mins ->
            val sel = ui.sleepTimerMinutes == mins
            val label = when {
                mins == 0 -> "Sleep Off"
                sel -> "Sleep ${mins}m ON"
                else -> "${mins}m"
            }
            TvLabChip(
                label = label,
                active = sel && mins > 0,
                activeColor = M3ExpressiveTokens.AccentPositive,
                onClick = { controller.setSleepTimerMinutes(mins) },
            )
        }
        item(key = "vocal_cut") {
            TvLabChip(
                label = if (ui.audioLab.vocalSuppress) "Vocal Cut: ON" else "Vocal Cut: OFF",
                active = ui.audioLab.vocalSuppress,
                activeColor = M3ExpressiveTokens.AccentPrimary,
                onClick = { controller.updateAudioLab { it.copy(vocalSuppress = !it.vocalSuppress) } },
            )
        }
        item(key = "ab_reset") {
            TvLabChip(
                label = abLabel,
                active = abActive,
                activeColor = M3ExpressiveTokens.AccentSecondary,
                onClick = { controller.setAbLoopPoint(clear = true) },
            )
        }
        item(key = "clear_queue") {
            TvLabChip(
                label = "Clear Queue",
                active = false,
                activeColor = M3ExpressiveTokens.AccentDanger,
                labelColor = M3ExpressiveTokens.AccentDanger,
                bgOverride = M3ExpressiveTokens.AccentDanger.copy(alpha = 0.22f),
                onClick = { controller.clearPlaybackQueue() },
            )
        }
    }
}

@Composable
private fun TvLabChip(
    label: String,
    active: Boolean,
    activeColor: Color,
    labelColor: Color = if (active) M3ExpressiveTokens.SurfaceBase else Color.White,
    bgOverride: Color? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) TvPlayerHudTokens.FOCUS_SCALE else 1.0f,
        animationSpec = tween(130),
        label = "tvLabChipScale",
    )
    val shape = RoundedCornerShape(12.dp)
    val bg = when {
        focused -> Color.White
        bgOverride != null -> bgOverride
        active -> activeColor
        else -> M3ExpressiveTokens.SurfaceContainerHigh
    }
    Box(
        modifier = Modifier
            .heightIn(min = TvPlayerHudTokens.FOCUS_TARGET_MIN_DP.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .faserfFocus(shape)
            .clip(shape)
            .background(bg)
            .border(BorderStroke(if (focused) TvPlayerHudTokens.FOCUS_BORDER_DP.dp else 1.dp, if (focused) Color.White else Color.Transparent), shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (focused) M3ExpressiveTokens.SurfaceBase else labelColor,
            fontSize = TvPlayerHudTokens.CONTROL_LABEL_MIN_SP.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
