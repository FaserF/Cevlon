// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import de.faserf.designsystem.lyrics.LyricLine
import de.faserf.mediahub.R
import de.faserf.mediahub.state.BedtimeSchedulePolicy
import de.faserf.mediahub.state.BestPartDetector
import de.faserf.mediahub.ui.ReplayPosterData
import de.faserf.mediahub.ui.ReplayPosterRenderer
import java.io.File
import java.util.Calendar

/** Compact helper chips for Best-Part chorus jump, A-B loop ±1s nudge, and 9:16 Replay poster share. */
@Composable
fun ImmersivePlayerParityControlsRow(
    lyrics: List<LyricLine>,
    positionMs: Long,
    durationMs: Long,
    abStartMs: Long?,
    abEndMs: Long?,
    onSeekMs: (Long) -> Unit,
    onSetAbStartMs: (Long?) -> Unit,
    onSetAbEndMs: (Long?) -> Unit,
    onShareReplayPoster: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bestPartMs = remember(lyrics) {
        BestPartDetector.fromLyricsLines(lyrics.map { it.startMs to it.text })
    }
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (bestPartMs != null) {
            item(key = "best_part") {
                AssistChip(
                    onClick = { onSeekMs(bestPartMs) },
                    leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(14.dp)) },
                    label = { Text(stringResource(R.string.mediahub_best_part), fontSize = 11.sp) },
                )
            }
        }
        item(key = "ab_toggle") {
            AssistChip(
                onClick = {
                    when {
                        abStartMs == null -> onSetAbStartMs(positionMs)
                        abEndMs == null -> onSetAbEndMs(positionMs.coerceAtLeast(abStartMs + 1_000L))
                        else -> {
                            onSetAbStartMs(null)
                            onSetAbEndMs(null)
                        }
                    }
                },
                label = {
                    Text(
                        when {
                            abStartMs == null -> "A-B"
                            abEndMs == null -> "Set B"
                            else -> "Clear A-B"
                        },
                        fontSize = 11.sp,
                    )
                },
            )
        }
        if (abStartMs != null) {
            item(key = "a_minus") {
                AssistChip(onClick = { onSetAbStartMs((abStartMs - 1_000L).coerceAtLeast(0L)) }, label = { Text("A-1s", fontSize = 10.sp) })
            }
            item(key = "a_plus") {
                AssistChip(onClick = { onSetAbStartMs((abStartMs + 1_000L).coerceAtMost(durationMs.coerceAtLeast(1_000L))) }, label = { Text("A+1s", fontSize = 10.sp) })
            }
        }
        if (abEndMs != null && abStartMs != null) {
            item(key = "b_minus") {
                AssistChip(onClick = { onSetAbEndMs((abEndMs - 1_000L).coerceAtLeast(abStartMs + 1_000L)) }, label = { Text("B-1s", fontSize = 10.sp) })
            }
            item(key = "b_plus") {
                AssistChip(onClick = { onSetAbEndMs((abEndMs + 1_000L).coerceAtMost(durationMs.coerceAtLeast(abStartMs + 1_000L))) }, label = { Text("B+1s", fontSize = 10.sp) })
            }
        }
        item(key = "poster") {
            AssistChip(
                onClick = onShareReplayPoster,
                leadingIcon = { Icon(Icons.Rounded.Share, null, modifier = Modifier.size(14.dp)) },
                label = { Text(stringResource(R.string.mediahub_poster), fontSize = 11.sp) },
            )
        }
    }
}

/** Dedicated Podcast transport bar swapping Previous/Next for -15s / +30s skip buttons. */
@Composable
fun PodcastSkipTransportRow(
    positionMs: Long,
    durationMs: Long,
    bedtime: BedtimeSchedulePolicy,
    onSeekMs: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cal = Calendar.getInstance()
    val minuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    val bedtimeActive = bedtime.isActive(minuteOfDay)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AssistChip(
            onClick = { onSeekMs((positionMs - 15_000L).coerceAtLeast(0L)) },
            leadingIcon = { Icon(Icons.Rounded.Replay10, null, modifier = Modifier.size(14.dp)) },
            label = { Text("-15s", fontSize = 11.sp) },
        )
        AssistChip(
            onClick = {
                val target = if (durationMs > 0L) (positionMs + 30_000L).coerceAtMost(durationMs) else positionMs + 30_000L
                onSeekMs(target)
            },
            leadingIcon = { Icon(Icons.Rounded.Forward30, null, modifier = Modifier.size(14.dp)) },
            label = { Text("+30s", fontSize = 11.sp) },
        )
        if (bedtimeActive) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(Icons.Rounded.Bedtime, "Bedtime active", tint = Color(0xFF93C5FD), modifier = Modifier.size(14.dp))
                Text(stringResource(R.string.mediahub_quiet_window), color = Color(0xFF93C5FD), fontSize = 11.sp)
            }
        }
    }
}

/** Helper to render and launch Android share sheet for a 9:16 PNG Replay Poster. */
@Composable
fun rememberReplayPosterSharer(data: ReplayPosterData): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(context, data, scope) {
        {
            scope.launch {
                runCatching {
                    val file = withContext(Dispatchers.IO) {
                        val bytes = ReplayPosterRenderer.renderPngBytes(data)
                        val outDir = File(context.cacheDir, "share").apply { mkdirs() }
                        File(outDir, "cevlon-replay.png").apply { writeBytes(bytes) }
                    }
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "image/png"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val chooser = Intent.createChooser(intent, "Share Replay Poster").apply {
                        if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(chooser)
                }.onFailure { err ->
                    de.faserf.common.FaserfLogger.w("ReplayPoster", "Failed sharing replay poster", err)
                }
            }
        }
    }
}
