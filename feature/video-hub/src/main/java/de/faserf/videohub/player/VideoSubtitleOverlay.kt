// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Styling preset for Media3 on-screen captions. */
data class VideoCaptionStyle(
    val fontScale: Float = 1.0f,
    val foregroundColor: Color = Color.White,
    val backgroundColor: Color = Color(0x99000000),
    val bottomPaddingDp: Int = 56,
)

/**
 * Deduplicates rolling auto-generated caption cues where consecutive cues repeat
 * the previous cue's trailing line(s).
 */
object VideoCueDeduplicator {
    fun dedupRollingLines(rawLines: List<String>): List<String> {
        val cleaned = rawLines.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.size <= 1) return cleaned
        val out = ArrayList<String>(cleaned.size)
        for (line in cleaned) {
            val prev = out.lastOrNull()
            when {
                prev == null -> out.add(line)
                line == prev -> Unit
                line.startsWith(prev) -> out[out.lastIndex] = line
                prev.endsWith(line) -> Unit
                else -> out.add(line)
            }
        }
        return out
    }
}

/** Compose subtitle overlay rendering live Media3 `onCues` text above a raw `SurfaceView`. */
@Composable
fun VideoSubtitleOverlay(
    cueLines: List<String>,
    style: VideoCaptionStyle = VideoCaptionStyle(),
    controlsVisible: Boolean = false,
    isTv: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val lines = VideoCueDeduplicator.dedupRollingLines(cueLines)
    if (lines.isEmpty()) return
    val baseSp = if (isTv) 22f else 15f
    val bottomOffset = if (controlsVisible) (style.bottomPaddingDp + 72).dp else style.bottomPaddingDp.dp
    Box(
        modifier = modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = bottomOffset),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .background(style.backgroundColor, RoundedCornerShape(6.dp))
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            lines.forEach { line ->
                Text(
                    text = line,
                    color = style.foregroundColor,
                    textAlign = TextAlign.Center,
                    style = TextStyle(
                        fontSize = (baseSp * style.fontScale.coerceIn(0.6f, 2.0f)).sp,
                        fontWeight = FontWeight.Medium,
                        shadow = Shadow(color = Color.Black, offset = Offset(1.5f, 1.5f), blurRadius = 3f),
                    ),
                )
            }
        }
    }
}
