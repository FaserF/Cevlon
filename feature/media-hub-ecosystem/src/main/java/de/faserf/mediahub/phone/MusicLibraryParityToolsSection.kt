// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.mediahub.R
import de.faserf.mediahub.controller.DiagnosticDigest
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.PlaylistMerge
import de.faserf.mediahub.controller.PlaylistPortability
import de.faserf.mediahub.service.PlaybackCachePreferences

/** Preload/purge/stop-on-close toggles, Exportify CSV/M3U/JSON portability, and masked diagnostic share. */
@Composable
fun PreloadAndPlaybackPrefsCard(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var preloadEnabled by remember { mutableStateOf(PlaybackCachePreferences.isPreloadingEnabled(ctx)) }
    var preloadCount by remember { mutableIntStateOf(PlaybackCachePreferences.getPreloadCount(ctx)) }
    var purgeEnabled by remember { mutableStateOf(PlaybackCachePreferences.isPostPlayPurgeEnabled(ctx)) }
    var keepPlaying by remember { mutableStateOf(PlaybackCachePreferences.isKeepPlayingWhenClosed(ctx)) }
    var miniLyricSp by remember { mutableIntStateOf(PlaybackCachePreferences.getMiniLyricFontSp(ctx)) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.media_preloading_playback), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.media_preload_upcoming), color = Color(0xFFE2E8F0), fontSize = 12.sp)
            Switch(checked = preloadEnabled, onCheckedChange = {
                preloadEnabled = it
                PlaybackCachePreferences.setPreloadingEnabled(ctx, it)
            })
        }
        if (preloadEnabled) {
            Text("Upcoming track count: $preloadCount", color = Color(0xFF94A3B8), fontSize = 11.sp)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..10).forEach { n ->
                    FilterChip(
                        selected = preloadCount == n,
                        onClick = {
                            preloadCount = n
                            PlaybackCachePreferences.setPreloadCount(ctx, n)
                        },
                        label = { Text("$n", fontSize = 11.sp) },
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.media_purge_played_cache), color = Color(0xFFE2E8F0), fontSize = 12.sp)
            Switch(checked = purgeEnabled, onCheckedChange = {
                purgeEnabled = it
                PlaybackCachePreferences.setPostPlayPurgeEnabled(ctx, it)
            })
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.media_stop_on_close), color = Color(0xFFE2E8F0), fontSize = 12.sp)
            Switch(checked = !keepPlaying, onCheckedChange = { stopOnClose ->
                keepPlaying = !stopOnClose
                PlaybackCachePreferences.setKeepPlayingWhenClosed(ctx, !stopOnClose)
            })
        }
        Text("Under-cover lyric size: ${miniLyricSp}sp", color = Color(0xFF94A3B8), fontSize = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(13 to "Small", 15 to "Medium", 18 to "Large").forEach { (sp, label) ->
                FilterChip(
                    selected = miniLyricSp == sp,
                    onClick = {
                        miniLyricSp = sp
                        PlaybackCachePreferences.setMiniLyricFontSp(ctx, sp)
                    },
                    label = { Text(label, fontSize = 11.sp) },
                )
            }
        }
    }
}

@Composable
fun PortabilityAndDiagnosticsCard(
    controller: FaserfPlaybackController,
    onStatus: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val ui = controller.uiState.value
    val tracks = ui.queue.ifEmpty { ui.libraryTracks }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.media_playlist_portability), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = {
                val csv = PlaylistPortability.exportCsv(tracks)
                clipboard.setText(AnnotatedString(csv))
                onStatus("Exported ${tracks.size} track(s) as Exportify CSV")
            }) { Text(stringResource(R.string.media_csv_export), fontSize = 11.sp) }
            OutlinedButton(onClick = {
                val m3u = PlaylistPortability.exportM3u(tracks)
                clipboard.setText(AnnotatedString(m3u))
                onStatus("Exported ${tracks.size} track(s) as M3U")
            }) { Text(stringResource(R.string.media_m3u_export), fontSize = 11.sp) }
            OutlinedButton(onClick = {
                val json = PlaylistPortability.exportJson("Cevlon Queue", tracks)
                clipboard.setText(AnnotatedString(json))
                onStatus("Exported ${tracks.size} track(s) as JSON")
            }) { Text(stringResource(R.string.media_json_export), fontSize = 11.sp) }
            OutlinedButton(onClick = {
                val raw = clipboard.getText()?.text.orEmpty()
                val parsed = PlaylistPortability.parseExportifyCsv(raw)
                val plan = PlaylistMerge.plan(
                    existing = tracks.map { it.uri.ifBlank { it.id } },
                    incoming = parsed.map { it.uri.ifBlank { it.title } },
                )
                onStatus("Parsed ${parsed.size} CSV track(s): ${plan.fresh.size} new, ${plan.duplicateCount} duplicate(s)")
            }) { Text(stringResource(R.string.media_csv_check), fontSize = 11.sp) }
        }
        OutlinedButton(onClick = {
            val diagLines = ui.diagnosticsRows.map { "${it.first}: ${it.second}" } +
                listOf("status: ${ui.statusMessage}", "queue_size: ${ui.queue.size}")
            val report = DiagnosticDigest.buildReport(
                mapOf(
                    "diagnostics" to diagLines,
                    "playback" to listOf("track=${ui.track?.title.orEmpty()}", "playing=${ui.isPlaying}"),
                ),
            )
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Cevlon Music Diagnostic Report")
                putExtra(Intent.EXTRA_TEXT, report)
            }
            ctx.startActivity(Intent.createChooser(send, "Share Diagnostic Report"))
            onStatus("Prepared masked diagnostic report (${report.length} chars)")
        }) { Text(stringResource(R.string.media_export_diagnostic_report), fontSize = 11.sp) }
    }
}
