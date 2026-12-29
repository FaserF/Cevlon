// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sun.jna.Native
import de.faserf.cinemaproto.api.StreamQualityPreset
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.state.ActivePlaybackState
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopVideoSettings
import de.faserf.desktop.state.applyLiveMpvConf
import de.faserf.desktop.state.clearAbLoop
import de.faserf.desktop.state.cycleSubtitleTrack
import de.faserf.desktop.state.formatVideoTimestamp
import de.faserf.desktop.state.frameStep
import de.faserf.desktop.state.seekAbsolute
import de.faserf.desktop.state.selectAudioTrack
import de.faserf.desktop.state.selectQualityPreset
import de.faserf.desktop.state.selectSecondarySubtitleTrack
import de.faserf.desktop.state.selectShaderPreset
import de.faserf.desktop.state.selectSubtitleTrack
import de.faserf.desktop.state.setAbLoopPoint
import de.faserf.desktop.state.setAudioDelay
import de.faserf.desktop.state.setPlaybackSpeed
import de.faserf.desktop.state.setSleepTimer
import de.faserf.desktop.state.setSubtitleDelay
import de.faserf.desktop.state.toggleAudioVideoMode
import de.faserf.desktop.state.toggleDeinterlace
import de.faserf.desktop.state.togglePipMode
import de.faserf.desktop.state.toggleStatsOverlay
import java.awt.Canvas
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.util.Locale
import de.faserf.desktop.i18n.tr

private enum class ControlsSheetTab(val label: String) {
    QUALITY("Quality"),
    TRACKS("Audio & Subs"),
    VIDEO("Shaders & MPV"),
    TOOLS("Chapters & Tools"),
}

/** Side drawer inside [DesktopPlayerOverlay] for quality switching, dual subs, delays, shaders, live `mpv.conf`, chapters, A-B loop & sleep timer. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopPlayerControlsSheet(
    playback: ActivePlaybackState,
    controller: DesktopAppController,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var tab by remember { mutableStateOf(ControlsSheetTab.QUALITY) }
    var mpvConfText by remember(playback.mpvConfDraft) { mutableStateOf(playback.mpvConfDraft.ifBlank { "hwdec=auto-safe\ninterpolation=no\ntarget-peak=auto" }) }

    GlassCard(modifier = modifier.width(410.dp).heightIn(max = 560.dp)) {
        Column(modifier = Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(tr("desk_ui_player_controls"), color = DesktopColors.TextPrimary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = onDismiss) { Text(tr("desk_vid_done")) }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ControlsSheetTab.entries.forEach { t ->
                    ProviderPill(t.label, tab == t) { tab = t }
                }
            }
            HorizontalDivider(color = DesktopColors.Border)

            when (tab) {
                ControlsSheetTab.QUALITY -> {
                    Text(tr("desk_ui_stream_quality"), color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!playback.videoId.isNullOrBlank()) {
                            DesktopVideoSettings.QUALITY_OPTIONS.forEach { q ->
                                ProviderPill(q.uppercase(Locale.US), playback.qualityPreset.equals(q, true)) {
                                    controller.selectQualityPreset(q)
                                }
                            }
                        } else {
                            StreamQualityPreset.entries.forEach { preset ->
                                ProviderPill(preset.label, playback.qualityPreset.equals(preset.wireName, true)) {
                                    controller.selectQualityPreset(preset.wireName)
                                }
                            }
                        }
                    }
                    Text("Playback Speed (${"%.2fx".format(Locale.US, playback.speed)})", color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0).forEach { sp ->
                            ProviderPill("${sp}x", kotlin.math.abs(playback.speed - sp) < 0.02) {
                                controller.setPlaybackSpeed(sp)
                            }
                        }
                    }
                }

                ControlsSheetTab.TRACKS -> {
                    Text(tr("desk_ui_audio_track"), color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ProviderPill("Auto", playback.selectedAudioTrackId == null) { controller.selectAudioTrack(null) }
                        playback.audioTracks.forEach { trk ->
                            ProviderPill(trk.displayLabel, playback.selectedAudioTrackId == trk.id || trk.selected) {
                                controller.selectAudioTrack(trk.id)
                            }
                        }
                    }
                    Text(tr("desk_ui_primary_sub"), color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ProviderPill("Off", playback.selectedSubTrackId == null) { controller.selectSubtitleTrack(null) }
                        playback.subtitleTracks.forEach { sub ->
                            ProviderPill(sub.displayLabel, playback.selectedSubTrackId == sub.id || sub.selected) {
                                controller.selectSubtitleTrack(sub.id)
                            }
                        }
                    }
                    Text(tr("desk_ui_secondary_sub"), color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ProviderPill("Off", playback.secondarySubTrackId == null) { controller.selectSecondarySubtitleTrack(null) }
                        playback.subtitleTracks.forEach { sub ->
                            ProviderPill(sub.displayLabel, playback.secondarySubTrackId == sub.id) {
                                controller.selectSecondarySubtitleTrack(sub.id)
                            }
                        }
                    }
                    Text("Audio Delay: ${"%.2fs".format(Locale.US, playback.audioDelaySec)}", color = DesktopColors.TextPrimary, style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = playback.audioDelaySec.toFloat(),
                        onValueChange = { controller.setAudioDelay(it.toDouble()) },
                        valueRange = -5f..5f,
                    )
                    Text("Subtitle Delay: ${"%.2fs".format(Locale.US, playback.subDelaySec)}", color = DesktopColors.TextPrimary, style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = playback.subDelaySec.toFloat(),
                        onValueChange = { controller.setSubtitleDelay(it.toDouble()) },
                        valueRange = -5f..5f,
                    )
                }

                ControlsSheetTab.VIDEO -> {
                    Text(tr("desk_ui_glsl_presets"), color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ShaderPreset.entries.forEach { preset ->
                            ProviderPill(preset.label, playback.shaderPreset == preset) {
                                controller.selectShaderPreset(preset)
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("desk_ui_deinterlace"), color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodySmall)
                        Switch(checked = playback.deinterlace, onCheckedChange = { controller.toggleDeinterlace() })
                    }
                    Text(tr("desk_ui_live_mpv_conf"), color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    OutlinedTextField(
                        value = mpvConfText,
                        onValueChange = { mpvConfText = it },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = { controller.applyLiveMpvConf(mpvConfText) }) {
                        Text(tr("desk_ui_apply_mpv_live"))
                    }
                }

                ControlsSheetTab.TOOLS -> {
                    Text("Chapters (${playback.chapters.size})", color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    if (playback.chapters.isEmpty()) {
                        Text(tr("desk_ui_no_chapters"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            playback.chapters.forEach { ch ->
                                OutlinedButton(onClick = { controller.seekAbsolute(ch.timeSeconds) }) {
                                    Text("${formatVideoTimestamp(ch.timeSeconds)} ${ch.title}")
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = DesktopColors.Border)
                    Text(tr("desk_ui_ab_loop"), color = DesktopColors.Accent, style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { controller.setAbLoopPoint(isStart = true) }) { Text(tr("desk_ui_set_a")) }
                        OutlinedButton(onClick = { controller.setAbLoopPoint(isStart = false) }) { Text(tr("desk_ui_set_b")) }
                        TextButton(onClick = controller::clearAbLoop) { Text(tr("desk_clear")) }
                    }
                    HorizontalDivider(color = DesktopColors.Border)
                    Text(
                        if (playback.sleepTimerMinutes > 0) "Sleep Timer (${playback.sleepTimerMinutes} min active)" else "Sleep Timer",
                        color = DesktopColors.Accent,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0, 15, 30, 45, 60).forEach { min ->
                            ProviderPill(if (min == 0) "Off" else "${min}m", playback.sleepTimerMinutes == min) {
                                controller.setSleepTimer(min)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** `true` when hosted by native `compose-dcomp-host`, where Skiko's AWT `LocalInteropContainer` is absent. */
internal val LocalDirectCompositionHost = staticCompositionLocalOf { false }

/** Native parent Win32 `HWND` supplied by `compose-dcomp-host` (`0L` off Windows or headless). */
internal val LocalDirectCompositionNativeHandle = staticCompositionLocalOf { 0L }

/**
 * Pure JDK 25 FFM Win32 child `HWND` host for embedding `libmpv` inside a `compose-dcomp` window.
 * Creates a `WS_CHILD | WS_VISIBLE | WS_CLIPSIBLINGS` static child window parented to [parentHwnd],
 * syncs bounds from Compose layout coordinates, and destroys it on dispose. Safe no-op off Windows.
 */
@Composable
internal fun DirectCompositionMpvChildHost(
    parentHwnd: Long,
    modifier: Modifier = Modifier,
    onHwndReady: (Long) -> Unit,
) {
    val isWindows = remember { System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true) }
    var childHwnd by remember(parentHwnd) { mutableStateOf(0L) }
    androidx.compose.runtime.DisposableEffect(parentHwnd, isWindows) {
        val created = if (isWindows && parentHwnd != 0L) Win32ChildSurface.create(parentHwnd) else 0L
        childHwnd = created
        if (created != 0L) {
            DesktopLog.i("DirectCompositionMpvChildHost") { "Created child Win32 HWND=$created (parent=$parentHwnd)" }
            onHwndReady(created)
        }
        onDispose {
            if (created != 0L) {
                Win32ChildSurface.destroy(created)
                childHwnd = 0L
            }
        }
    }
    androidx.compose.foundation.layout.Box(
        modifier = if (isWindows && childHwnd != 0L) {
            modifier.onGloballyPositioned { coords ->
                val pos = coords.positionInWindow()
                val sz = coords.size
                if (sz.width > 0 && sz.height > 0) {
                    Win32ChildSurface.move(childHwnd, pos.x.toInt(), pos.y.toInt(), sz.width, sz.height)
                }
            }
        } else {
            modifier
        },
    )
}

private object Win32ChildSurface {
    private const val WS_CHILD = 0x40000000
    private const val WS_VISIBLE = 0x10000000
    private const val WS_CLIPSIBLINGS = 0x04000000
    private const val SWP_NOZORDER = 0x0004
    private const val SWP_NOACTIVATE = 0x0010

    private val linker = java.lang.foreign.Linker.nativeLinker()
    private val user32 by lazy { runCatching { java.lang.foreign.SymbolLookup.libraryLookup("user32", java.lang.foreign.Arena.global()) }.getOrNull() }
    private val kernel32 by lazy { runCatching { java.lang.foreign.SymbolLookup.libraryLookup("kernel32", java.lang.foreign.Arena.global()) }.getOrNull() }
    private val createWindowExW by lazy {
        user32?.find("CreateWindowExW")?.orElse(null)?.let {
            linker.downcallHandle(
                it,
                java.lang.foreign.FunctionDescriptor.of(
                    java.lang.foreign.ValueLayout.ADDRESS,
                    java.lang.foreign.ValueLayout.JAVA_INT,
                    java.lang.foreign.ValueLayout.ADDRESS,
                    java.lang.foreign.ValueLayout.ADDRESS,
                    java.lang.foreign.ValueLayout.JAVA_INT,
                    java.lang.foreign.ValueLayout.JAVA_INT,
                    java.lang.foreign.ValueLayout.JAVA_INT,
                    java.lang.foreign.ValueLayout.JAVA_INT,
                    java.lang.foreign.ValueLayout.JAVA_INT,
                    java.lang.foreign.ValueLayout.ADDRESS,
                    java.lang.foreign.ValueLayout.ADDRESS,
                    java.lang.foreign.ValueLayout.ADDRESS,
                    java.lang.foreign.ValueLayout.ADDRESS,
                ),
            )
        }
    }
    private val setWindowPos by lazy {
        user32?.find("SetWindowPos")?.orElse(null)?.let {
            linker.downcallHandle(
                it,
                java.lang.foreign.FunctionDescriptor.of(
                    java.lang.foreign.ValueLayout.JAVA_INT,
                    java.lang.foreign.ValueLayout.ADDRESS,
                    java.lang.foreign.ValueLayout.ADDRESS,
                    java.lang.foreign.ValueLayout.JAVA_INT,
                    java.lang.foreign.ValueLayout.JAVA_INT,
                    java.lang.foreign.ValueLayout.JAVA_INT,
                    java.lang.foreign.ValueLayout.JAVA_INT,
                    java.lang.foreign.ValueLayout.JAVA_INT,
                ),
            )
        }
    }
    private val destroyWindow by lazy {
        user32?.find("DestroyWindow")?.orElse(null)?.let {
            linker.downcallHandle(
                it,
                java.lang.foreign.FunctionDescriptor.of(java.lang.foreign.ValueLayout.JAVA_INT, java.lang.foreign.ValueLayout.ADDRESS),
            )
        }
    }
    private val getModuleHandleW by lazy {
        kernel32?.find("GetModuleHandleW")?.orElse(null)?.let {
            linker.downcallHandle(
                it,
                java.lang.foreign.FunctionDescriptor.of(java.lang.foreign.ValueLayout.ADDRESS, java.lang.foreign.ValueLayout.ADDRESS),
            )
        }
    }

    fun create(parentHwnd: Long): Long = runCatching {
        val create = createWindowExW ?: return 0L
        val getMod = getModuleHandleW ?: return 0L
        java.lang.foreign.Arena.ofConfined().use { arena ->
            val clsBytes = "STATIC\u0000".toByteArray(Charsets.UTF_16LE)
            val clsSeg = arena.allocate(clsBytes.size.toLong(), 2L).apply { copyFrom(java.lang.foreign.MemorySegment.ofArray(clsBytes)) }
            val hInst = getMod.invokeExact(java.lang.foreign.MemorySegment.NULL) as java.lang.foreign.MemorySegment
            val hwnd = create.invokeExact(
                0,
                clsSeg,
                java.lang.foreign.MemorySegment.NULL,
                WS_CHILD or WS_VISIBLE or WS_CLIPSIBLINGS,
                0, 0, 1, 1,
                java.lang.foreign.MemorySegment.ofAddress(parentHwnd),
                java.lang.foreign.MemorySegment.NULL,
                hInst,
                java.lang.foreign.MemorySegment.NULL,
            ) as java.lang.foreign.MemorySegment
            hwnd.address()
        }
    }.getOrDefault(0L)

    fun move(hwnd: Long, x: Int, y: Int, w: Int, h: Int) {
        val fn = setWindowPos ?: return
        runCatching {
            fn.invokeExact(
                java.lang.foreign.MemorySegment.ofAddress(hwnd),
                java.lang.foreign.MemorySegment.NULL,
                x, y, w.coerceAtLeast(1), h.coerceAtLeast(1),
                SWP_NOZORDER or SWP_NOACTIVATE,
            ) as Int
        }
    }

    fun destroy(hwnd: Long) {
        val fn = destroyWindow ?: return
        runCatching { fn.invokeExact(java.lang.foreign.MemorySegment.ofAddress(hwnd)) as Int }
    }
}

internal fun resolveNativeCanvasHwnd(canvas: Canvas): Long = runCatching {
    if (!canvas.isDisplayable) 0L else Native.getComponentID(canvas)
}.getOrDefault(0L)

@Composable
internal fun EmbeddedMpvVideoPlane(
    modifier: Modifier = Modifier,
    onHwndReady: (Long) -> Unit,
) {
    if (LocalDirectCompositionHost.current) return
    var reportedHwnd by remember { mutableStateOf(0L) }
    val canvas = remember {
        object : Canvas() {
            override fun addNotify() {
                super.addNotify()
                val hwnd = resolveNativeCanvasHwnd(this)
                if (hwnd != 0L && hwnd != reportedHwnd) {
                    reportedHwnd = hwnd
                    DesktopLog.i("EmbeddedMpvVideoPlane") { "Attached native video HWND=$hwnd" }
                    onHwndReady(hwnd)
                }
            }
        }.apply {
            background = java.awt.Color.BLACK
            addComponentListener(
                object : ComponentAdapter() {
                    override fun componentShown(e: ComponentEvent?) {
                        val hwnd = resolveNativeCanvasHwnd(this@apply)
                        if (hwnd != 0L && hwnd != reportedHwnd) {
                            reportedHwnd = hwnd
                            onHwndReady(hwnd)
                        }
                    }
                },
            )
        }
    }
    DisposableEffect(canvas) {
        onDispose { reportedHwnd = 0L }
    }
    SwingPanel(
        modifier = modifier,
        background = Color.Black,
        factory = { canvas },
    )
}

internal fun dispatchPlayerKeyAction(
    action: String,
    playback: ActivePlaybackState,
    controller: DesktopAppController,
    onToggleFullscreen: () -> Unit,
): Boolean {
    when (action) {
        "playPause" -> controller.togglePause()
        "seekBack10" -> controller.seekBy(-10.0)
        "seekForward10" -> controller.seekBy(10.0)
        "seekBack5", "seekBackward" -> controller.seekBy(-5.0)
        "seekForward5", "seekForward" -> controller.seekBy(5.0)
        "frameBack" -> controller.frameStep(forward = false)
        "frameForward" -> controller.frameStep(forward = true)
        "speedDown" -> controller.setPlaybackSpeed(playback.speed - 0.1)
        "speedUp" -> controller.setPlaybackSpeed(playback.speed + 0.1)
        "cycleSubtitles" -> controller.cycleSubtitleTrack()
        "toggleFullscreen" -> onToggleFullscreen()
        "toggleMute" -> controller.toggleMute()
        "volumeUp" -> controller.adjustVolume(5.0)
        "volumeDown" -> controller.adjustVolume(-5.0)
        "toggleStats" -> controller.toggleStatsOverlay()
        "togglePip" -> controller.togglePipMode()
        "setAbLoopA" -> controller.setAbLoopPoint(isStart = true)
        "setAbLoopB" -> controller.setAbLoopPoint(isStart = false)
        "toggleAudioVideo" -> controller.toggleAudioVideoMode()
        "subDelayDown" -> controller.setSubtitleDelay(playback.subDelaySec - 0.05)
        "subDelayUp" -> controller.setSubtitleDelay(playback.subDelaySec + 0.05)
        "audioDelayDown" -> controller.setAudioDelay(playback.audioDelaySec - 0.01)
        "audioDelayUp" -> controller.setAudioDelay(playback.audioDelaySec + 0.01)
        "closePlayer", "back" -> controller.stopPlayback()
        else -> return false
    }
    return true
}
