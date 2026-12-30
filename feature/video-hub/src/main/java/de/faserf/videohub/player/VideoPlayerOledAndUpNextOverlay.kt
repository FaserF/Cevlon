// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.videohub.R
import de.faserf.videohub.VideoHubDesign
import kotlin.math.ceil

/** Pure-JVM countdown state logic for cancelable autoplay "Up Next" transitions. */
object VideoAutoplayCountdown {
    const val DEFAULT_TOTAL_SEC = 5

    fun remainingSeconds(elapsedMs: Long, totalSec: Int = DEFAULT_TOTAL_SEC): Int {
        val safeTotal = totalSec.coerceAtLeast(0)
        val remainingMs = (safeTotal * 1_000L - elapsedMs.coerceAtLeast(0L)).coerceAtLeast(0L)
        return ceil(remainingMs / 1_000.0).toInt().coerceIn(0, safeTotal)
    }

    fun shouldAutoAdvance(remainingSec: Int, cancelled: Boolean): Boolean =
        !cancelled && remainingSec <= 0
}

/** Non-consuming OLED dimming scrim drawn over the video surface. */
@Composable
internal fun VideoOledDimScrim(alpha: Float, modifier: Modifier = Modifier) {
    val clamped = VideoPlayerP2Helpers.clampOledDimAlpha(alpha)
    if (clamped > 0.01f) {
        Box(modifier = modifier.fillMaxSize().background(Color.Black.copy(alpha = clamped)))
    }
}

/** Cancelable bottom-end "Up Next" countdown pill shown on `STATE_ENDED` when a queue item exists. */
@Composable
internal fun VideoUpNextCountdownPill(
    nextTitle: String,
    secondsRemaining: Int,
    onPlayNow: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.padding(20.dp),
        shape = RoundedCornerShape(16.dp),
        color = VideoHubDesign.SurfaceElevated.copy(alpha = 0.94f),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Up Next in ${secondsRemaining.coerceAtLeast(0)}s",
                color = VideoHubDesign.AccentTeal,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (nextTitle.isNotBlank()) {
                Text(
                    text = nextTitle,
                    color = Color.White,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onPlayNow) { Text(stringResource(R.string.videohub_play_now), fontSize = 12.sp) }
                OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.video_cancel), fontSize = 12.sp) }
            }
        }
    }
}
