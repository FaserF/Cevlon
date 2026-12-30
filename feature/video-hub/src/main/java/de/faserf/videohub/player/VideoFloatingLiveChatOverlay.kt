// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.videoengine.VideoLiveChatMessage
import de.faserf.videohub.VideoHubDesign

/** Pure-JVM rolling deduplicated buffer for non-blocking floating live chat. */
object VideoLiveChatBuffer {
    const val DEFAULT_MAX_COUNT = 20

    fun rollingWindow(
        messages: List<VideoLiveChatMessage>,
        maxCount: Int = DEFAULT_MAX_COUNT,
    ): List<VideoLiveChatMessage> {
        if (messages.isEmpty() || maxCount <= 0) return emptyList()
        val deduped = LinkedHashMap<String, VideoLiveChatMessage>(messages.size)
        for (msg in messages) {
            deduped.remove(msg.id)
            deduped[msg.id] = msg
        }
        val list = deduped.values.toList()
        return if (list.size <= maxCount) list else list.subList(list.size - maxCount, list.size)
    }
}

/**
 * Translucent, non-focusable, non-clickable floating live chat overlay that lets users follow
 * stream chat without stealing D-Pad focus or touch gestures from video playback.
 */
@Composable
internal fun VideoFloatingLiveChatOverlay(
    messages: List<VideoLiveChatMessage>,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!visible || messages.isEmpty()) return
    val tail = VideoLiveChatBuffer.rollingWindow(messages, VideoLiveChatBuffer.DEFAULT_MAX_COUNT).takeLast(6)
    Column(
        modifier = modifier
            .padding(start = 12.dp)
            .width(280.dp)
            .heightIn(max = 220.dp)
            .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        tail.forEach { msg ->
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = msg.author,
                        color = VideoHubDesign.AccentTeal,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (msg.superChatAmount.isNotBlank()) {
                        Text(
                            text = msg.superChatAmount,
                            color = VideoHubDesign.AccentAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Text(
                    text = msg.message,
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
