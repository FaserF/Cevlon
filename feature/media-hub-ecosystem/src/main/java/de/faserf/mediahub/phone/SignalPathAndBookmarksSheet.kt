// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import de.faserf.mediahub.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.mediacore.engine.ReplayGainMode
import de.faserf.mediacore.engine.SignalPathReport
import de.faserf.mediahub.controller.AudioBookmark
import de.faserf.mediahub.controller.addCurrentTrackBookmark
import de.faserf.mediahub.controller.deleteTrackBookmark
import de.faserf.mediahub.controller.setAdaptiveDrcEnabled
import de.faserf.mediahub.controller.setReplayGainMode
import de.faserf.mediahub.controller.setSampleRateCapHz
import de.faserf.mediahub.controller.setSurroundDownmixEnabled
import de.faserf.mediahub.controller.setUsbBitPerfectPreferred

/**
 * Shared Phone & TV inspector dialog for:
 * - End-to-end Signal Path (`Source -> Sample Rate -> DSP -> Clock -> Output`)
 * - ReplayGain mode, Adaptive DRC, Phone Music Haptics & USB Bit-Perfect toggles
 * - Audio / Podcast Bookmarks (add at current position, jump, delete)
 */
@Composable
fun SignalPathAndBookmarksDialog(
    report: SignalPathReport,
    replayGainMode: ReplayGainMode,
    adaptiveDrcEnabled: Boolean,
    musicHapticsEnabled: Boolean,
    usbBitPerfectPreferred: Boolean,
    surroundDownmixEnabled: Boolean = true,
    sampleRateCapHz: Int = 0,
    bookmarks: List<AudioBookmark>,
    currentPositionMs: Long,
    isTv: Boolean,
    onSetReplayGainMode: (ReplayGainMode) -> Unit,
    onToggleAdaptiveDrc: (Boolean) -> Unit,
    onToggleMusicHaptics: (Boolean) -> Unit,
    onToggleUsbBitPerfect: (Boolean) -> Unit,
    onToggleSurroundDownmix: (Boolean) -> Unit = {},
    onSetSampleRateCapHz: (Int) -> Unit = {},
    onAddBookmark: () -> Unit,
    onSeekBookmark: (Long) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    onDismiss: () -> Unit,
    diagnosticsRows: List<Pair<String, String>> = emptyList(),
    statsSlot: (@Composable () -> Unit)? = null,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xF00F172A))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text(report.verdictTitle, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("${report.verdictSubtitle} · Score ${report.fidelityScore}/100", color = Color(0xFF94A3B8), fontSize = 12.sp)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.let { if (isTv) it.faserfFocus(RoundedCornerShape(50), accent = Color.White) else it }) {
                    Icon(Icons.Rounded.Close, "Close", tint = Color.White)
                }
            }
            LazyColumn(modifier = Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (statsSlot != null) {
                    item { statsSlot() }
                }
                if (diagnosticsRows.isNotEmpty()) {
                    item {
                        Column(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.06f)).padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(stringResource(R.string.mediahub_exoplayer_diagnostics), color = Color(0xFF7DD3FC), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            diagnosticsRows.forEach { (k, v) ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(k, color = Color(0xFF94A3B8), fontSize = 10.sp)
                                    Text(v, color = Color.White, fontSize = 10.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                }
                items(report.checks, key = { it.stage }) { check ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = if (check.passed) Icons.Rounded.CheckCircle else Icons.Rounded.Info,
                            contentDescription = null,
                            tint = if (check.passed) Color(0xFF34D399) else Color(0xFFFBBF24),
                            modifier = Modifier.size(18.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(check.stage, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(check.detail, color = Color(0xFFCBD5E1), fontSize = 11.sp)
                        }
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.mediahub_replay_gain), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ReplayGainMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = replayGainMode == mode,
                                    onClick = { onSetReplayGainMode(mode) },
                                    label = { Text(mode.label, fontSize = 11.sp) },
                                    modifier = Modifier.let { if (isTv) it.faserfFocus(RoundedCornerShape(10.dp), accent = Color.White) else it },
                                )
                            }
                        }
                        SettingToggleRow(stringResource(R.string.mediahub_adaptive_drc), adaptiveDrcEnabled, isTv, onToggleAdaptiveDrc)
                        if (!isTv) {
                            SettingToggleRow(stringResource(R.string.mediahub_music_haptics), musicHapticsEnabled, false, onToggleMusicHaptics)
                        }
                        SettingToggleRow(stringResource(R.string.mediahub_usb_dac_bit_perfect), usbBitPerfectPreferred, isTv, onToggleUsbBitPerfect)
                        SettingToggleRow(stringResource(R.string.mediahub_surround_downmix), surroundDownmixEnabled, isTv, onToggleSurroundDownmix)
                        Text(stringResource(R.string.mediahub_sample_rate_cap), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val offLabel = stringResource(R.string.mediahub_off)
                            listOf(0 to offLabel, 48_000 to "48 kHz", 96_000 to "96 kHz").forEach { (hz, label) ->
                                FilterChip(
                                    selected = sampleRateCapHz == hz,
                                    onClick = { onSetSampleRateCapHz(hz) },
                                    label = { Text(label, fontSize = 11.sp) },
                                    modifier = Modifier.let { if (isTv) it.faserfFocus(RoundedCornerShape(10.dp), accent = Color.White) else it },
                                )
                            }
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.mediahub_bookmarks_count, bookmarks.size), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Button(onClick = onAddBookmark, modifier = Modifier.let { if (isTv) it.faserfFocus(RoundedCornerShape(50), accent = Color.White) else it }) {
                            Icon(Icons.Rounded.BookmarkAdd, null, modifier = Modifier.size(16.dp))
                            Text(" ${formatTime(currentPositionMs)}", fontSize = 11.sp)
                        }
                    }
                }
                items(bookmarks, key = { it.id }) { bm ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.07f))
                            .let { if (isTv) it.faserfFocus(RoundedCornerShape(10.dp), accent = Color.White) else it }
                            .clickable { onSeekBookmark(bm.positionMs) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(formatTime(bm.positionMs), color = Color(0xFF60A5FA), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(bm.note.ifBlank { bm.title }, color = Color.White, fontSize = 11.sp)
                        }
                        IconButton(onClick = { onDeleteBookmark(bm.id) }) {
                            Icon(Icons.Rounded.Delete, "Delete bookmark", tint = Color(0xFFF87171), modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    label: String,
    checked: Boolean,
    isTv: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .let { if (isTv) it.faserfFocus(RoundedCornerShape(10.dp), accent = Color.White) else it }
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = Color(0xFFE2E8F0), fontSize = 12.sp)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun formatTime(ms: Long): String {
    val sec = (ms / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(sec / 60L, sec % 60L)
}

@androidx.compose.runtime.Composable
internal fun TvSignalPathDialogHost(
    controller: de.faserf.mediahub.controller.FaserfPlaybackController,
    ui: de.faserf.mediahub.controller.NativePlayerUiState,
    onDismiss: () -> Unit,
) {
    val pos by controller.positionMsFlow.collectAsState()
    SignalPathAndBookmarksDialog(
        report = ui.signalPathReport, replayGainMode = ui.replayGainMode,
        adaptiveDrcEnabled = ui.adaptiveDrcEnabled, musicHapticsEnabled = false,
        usbBitPerfectPreferred = ui.usbBitPerfectPreferred, surroundDownmixEnabled = ui.surroundDownmixEnabled,
        sampleRateCapHz = ui.sampleRateCapHz, bookmarks = ui.activeTrackBookmarks,
        currentPositionMs = pos, isTv = true, diagnosticsRows = ui.diagnosticsRows,
        onSetReplayGainMode = { controller.setReplayGainMode(it) },
        onToggleAdaptiveDrc = { controller.setAdaptiveDrcEnabled(it) },
        onToggleMusicHaptics = {}, onToggleUsbBitPerfect = { controller.setUsbBitPerfectPreferred(it) },
        onToggleSurroundDownmix = { controller.setSurroundDownmixEnabled(it) },
        onSetSampleRateCapHz = { controller.setSampleRateCapHz(it) },
        onAddBookmark = { controller.addCurrentTrackBookmark() },
        onSeekBookmark = { ms -> controller.seekToMs(ms); onDismiss() },
        onDeleteBookmark = { controller.deleteTrackBookmark(it) },
        onDismiss = onDismiss,
    )
}
