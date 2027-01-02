// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.ActivePlaybackState
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.attachVideoSurface
import de.faserf.desktop.state.cancelNextEpisodeCountdown
import de.faserf.desktop.state.formatVideoTimestamp
import de.faserf.desktop.state.seekAbsolute
import de.faserf.desktop.state.skipCurrentIntroOrSponsor
import de.faserf.desktop.state.toggleAudioVideoMode
import de.faserf.desktop.state.togglePipMode
import de.faserf.desktop.state.toggleStatsOverlay
import java.awt.GraphicsEnvironment
import java.util.Locale

/**
 * Native embedded `libmpv` video plane + full Desktop player overlay with PiP mini-window toggle,
 * trickplay/storyboard scrub preview, SponsorBlock/intro skip, next-episode countdown, stats overlay,
 * keyboard shortcuts (`J/K/L`, `Space`, `,/.`, `[/]`, `S`, `F`, `M`), and 1-tap Audio ↔ Video switch.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopPlayerOverlay(
    playback: ActivePlaybackState,
    controller: DesktopAppController,
    onToggleFullscreen: () -> Unit = {},
) {
    val appState by controller.state.collectAsState()
    val videoState by controller.videoController.state.collectAsState()
    var showControlsSheet by remember { mutableStateOf(false) }
    var scrubbingSec by remember { mutableStateOf<Double?>(null) }
    val mediaKey = playback.streamUrl.ifBlank { playback.title }
    var transform by remember(mediaKey) { mutableStateOf(VideoTransformState()) }
    var chromeVisible by remember { mutableStateOf(true) }
    var lastActivityMs by remember { mutableLongStateOf(System.nanoTime() / 1_000_000L) }
    val clickArbiter = remember { ClickArbiter() }
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val latestController by rememberUpdatedState(controller)
    val latestToggleFullscreen by rememberUpdatedState(onToggleFullscreen)

    LaunchedEffect(mediaKey) {
        latestController.mpvHost.setProperty("video-zoom", "0.0")
        latestController.mpvHost.setProperty("video-rotate", "0")
        latestController.mpvHost.runCommand(listOf("vf", "remove", VideoTransformState.HFLIP_FILTER_LABEL))
    }
    LaunchedEffect(playback.pipMode) {
        runCatching { focusRequester.requestFocus() }
    }
    LaunchedEffect(lastActivityMs, playback.paused, playback.pipMode, showControlsSheet, scrubbingSec) {
        chromeVisible = true
        if (playback.paused || showControlsSheet || scrubbingSec != null || playback.pipMode) return@LaunchedEffect
        delay(4_000L)
        chromeVisible = false
    }

    val containerModifier = if (playback.pipMode) {
        Modifier
            .fillMaxSize()
            .padding(20.dp)
    } else {
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    }

    Box(modifier = containerModifier) {
        val playerBoxModifier = if (playback.pipMode) {
            Modifier
                .align(Alignment.BottomEnd)
                .size(width = 440.dp, height = 264.dp)
                .clip(RoundedCornerShape(16.dp))
                .border(1.dp, DesktopColors.BorderStrong, RoundedCornerShape(16.dp))
                .background(Color.Black)
        } else {
            Modifier.fillMaxSize()
        }

        Box(
            modifier = playerBoxModifier
                .focusRequester(focusRequester)
                .focusable()
                .pointerInput(playback.pipMode) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.type == PointerEventType.Move || ev.type == PointerEventType.Press) {
                                lastActivityMs = System.nanoTime() / 1_000_000L
                            }
                        }
                    }
                }
                .onPreviewKeyEvent { event ->
                    lastActivityMs = System.nanoTime() / 1_000_000L
                    val combo = formatKeyCombo(event) ?: return@onPreviewKeyEvent false
                    if (!isPreviewPhaseHotkey(combo)) return@onPreviewKeyEvent false
                    val action = resolvePlayerOverlayAction(combo, appState.preferences.hotkeys) ?: return@onPreviewKeyEvent false
                    dispatchPlayerKeyAction(action, playback, controller, onToggleFullscreen)
                }
                .onKeyEvent { event ->
                    val combo = formatKeyCombo(event) ?: return@onKeyEvent false
                    if (isPreviewPhaseHotkey(combo)) return@onKeyEvent false
                    val action = resolvePlayerOverlayAction(combo, appState.preferences.hotkeys) ?: return@onKeyEvent false
                    dispatchPlayerKeyAction(action, playback, controller, onToggleFullscreen)
                },
        ) {
            val videoTapModifier = Modifier.fillMaxSize().pointerInput(playback.pipMode) {
                var pendingClickJob: Job? = null
                try {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val freshPrimary = ev.type == PointerEventType.Press &&
                                ev.buttons.isPrimaryPressed &&
                                ev.changes.any { it.pressed && !it.previousPressed }
                            if (freshPrimary && !playback.pipMode) {
                                val now = System.nanoTime() / 1_000_000L
                                lastActivityMs = now
                                if (clickArbiter.registerClick(now)) {
                                    pendingClickJob?.cancel()
                                    pendingClickJob = null
                                    latestToggleFullscreen()
                                } else {
                                    pendingClickJob?.cancel()
                                    pendingClickJob = scope.launch {
                                        delay(270L)
                                        if (clickArbiter.consumePending(now)) latestController.togglePause()
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    pendingClickJob?.cancel()
                }
            }
            Box(modifier = videoTapModifier) {
            val dcompHost = LocalDirectCompositionHost.current
            val parentHwnd = LocalDirectCompositionNativeHandle.current
            val isWindowsHost = remember { System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true) }
            if (!playback.isAudioOnly && dcompHost && isWindowsHost && parentHwnd != 0L) {
                DirectCompositionMpvChildHost(
                    parentHwnd = parentHwnd,
                    modifier = Modifier.fillMaxSize(),
                    onHwndReady = { hwnd -> controller.attachVideoSurface(hwnd) },
                )
            } else if (!playback.isAudioOnly && !GraphicsEnvironment.isHeadless() && !dcompHost) {
                EmbeddedMpvVideoPlane(
                    modifier = Modifier.fillMaxSize(),
                    onHwndReady = { hwnd -> controller.attachVideoSurface(hwnd) },
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize().background(DesktopColors.Backdrop),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = playback.statusMessage.ifBlank {
                                if (dcompHost && !isWindowsHost) "Video surface unavailable on headless/non-Windows host"
                                else tr("desk_player_engine_status")
                            },
                            color = DesktopColors.TextMuted,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = if (playback.isAudioOnly) "Audio Mode Active" else playback.streamUrl,
                            color = DesktopColors.TextSubtle,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            }

            // Top chrome bar (removed from composition when hidden so controls aren't hit-testable/focusable)
            if (chromeVisible) Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(DesktopColors.Overlay)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = playback.title,
                        style = if (playback.pipMode) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleLarge,
                        color = DesktopColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!playback.pipMode) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            AssistChip(onClick = controller::cycleShaderPreset, label = { Text(tr("desk_player_shader", playback.shaderPreset.label)) })
                            AssistChip(onClick = controller::toggleHdrOutput, label = { Text(if (playback.hdrActive) tr("desk_player_hdr_auto") else tr("desk_player_sdr")) })
                            AssistChip(onClick = controller::toggleAudioPassthrough, label = { Text(if (playback.passthroughActive) tr("desk_player_wasapi") else tr("desk_player_pcm")) })
                            AssistChip(onClick = { showControlsSheet = !showControlsSheet }, label = { Text("${playback.qualityPreset.uppercase(Locale.US)} · ${"%.2fx".format(Locale.US, playback.speed)}") })
                            AssistChip(
                                onClick = {
                                    val next = transform.nextZoom()
                                    transform = next
                                    next.toMpvProperties().forEach { (k, v) -> controller.mpvHost.setProperty(k, v) }
                                },
                                label = { Text("${transform.zoom}x") },
                            )
                            AssistChip(
                                onClick = {
                                    val next = transform.rotateNext()
                                    transform = next
                                    next.toMpvProperties().forEach { (k, v) -> controller.mpvHost.setProperty(k, v) }
                                },
                                label = { Text("${transform.rotationDeg}°") },
                            )
                            AssistChip(
                                onClick = {
                                    val next = transform.toggleFlip()
                                    transform = next
                                    controller.mpvHost.runCommand(next.hflipCommand())
                                },
                                label = { Text(if (transform.flipHorizontal) "Flipped" else "Flip") },
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = controller::toggleAudioVideoMode) {
                        Icon(
                            imageVector = if (playback.isAudioOnly) Icons.Default.Movie else Icons.Default.Headphones,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (playback.isAudioOnly) "Watch Video" else "Listen in Music")
                    }
                    IconButton(onClick = controller::toggleStatsOverlay) {
                        Icon(Icons.Default.Info, contentDescription = "Stats for Nerds", tint = if (playback.statsVisible) DesktopColors.Accent else DesktopColors.TextPrimary)
                    }
                    IconButton(onClick = controller::togglePipMode) {
                        Icon(Icons.Default.PictureInPictureAlt, contentDescription = "Picture in Picture", tint = if (playback.pipMode) DesktopColors.Accent else DesktopColors.TextPrimary)
                    }
                    IconButton(onClick = { showControlsSheet = !showControlsSheet }) {
                        Icon(Icons.Default.Tune, contentDescription = "Player Settings", tint = if (showControlsSheet) DesktopColors.Accent else DesktopColors.TextPrimary)
                    }
                    if (!playback.pipMode) {
                        de.faserf.desktop.ui.handoff.HandoffActionButton(
                            compact = true,
                            onClick = {
                                controller.openHandoff(
                                    de.faserf.cast.handoff.UniversalHandoffPayload(
                                        kind = de.faserf.cast.handoff.HandoffContentKind.CINEMA_VIDEO,
                                        title = playback.title,
                                        streamUrl = playback.streamUrl,
                                        positionMs = (playback.positionSeconds * 1000.0).toLong(),
                                        isPlaying = !playback.paused,
                                    ),
                                )
                            },
                        )
                    }
                    IconButton(onClick = controller::stopPlayback) {
                        Icon(Icons.Default.Close, contentDescription = tr("desk_close"), tint = DesktopColors.TextPrimary)
                    }
                }
            }

            // Stats for Nerds HUD
            if (playback.statsVisible) {
                Surface(
                    modifier = Modifier.align(Alignment.TopStart).padding(top = 84.dp, start = 16.dp),
                    color = DesktopColors.Overlay,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(tr("desk_ui_stats_nerds"), color = DesktopColors.Accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Text(playback.statsSummary.ifBlank { "Engine active · HW=${controller.mpvHost.attachedHwnd}" }, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.labelSmall)
                        Text("Pos: ${formatVideoTimestamp(playback.positionSeconds)} / ${formatVideoTimestamp(playback.durationSeconds)} · Speed ${playback.speed}x", color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            // Intro / SponsorBlock Skip CTA
            playback.introSkipTargetSec?.let { target ->
                Button(
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 24.dp, bottom = 128.dp),
                    onClick = controller::skipCurrentIntroOrSponsor,
                ) {
                    Icon(Icons.Default.SkipNext, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Skip Segment → ${formatVideoTimestamp(target)}")
                }
            }

            // Netflix-style Up-Next Overlay
            playback.nextEpisodeTitle?.let { nextTitle ->
                val left = (playback.nextEpisodeCountdownSec ?: 10).coerceIn(0, 10)
                DesktopUpNextOverlay(
                    visible = true,
                    nextTitle = nextTitle,
                    countdownSec = left,
                    countdownProgress = ((10 - left) / 10f).coerceIn(0f, 1f),
                    onPlayNow = { controller.seekAbsolute(playback.durationSeconds) },
                    onWatchCredits = controller::cancelNextEpisodeCountdown,
                )
            }

            // Bottom transport & scrubber bar
            if (chromeVisible) GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(12.dp),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val duration = playback.durationSeconds.coerceAtLeast(1.0)
                    val shownPos = scrubbingSec ?: playback.positionSeconds
                    if (scrubbingSec != null) {
                        val previewFrame = videoState.activeVideo?.storyboardFrames?.firstOrNull() ?: playback.trickplayPreviewUrl
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Preview ${formatVideoTimestamp(shownPos)}", color = DesktopColors.Accent, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                            if (!previewFrame.isNullOrBlank()) {
                                Text(tr("desk_ui_storyboard_ready"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    val sbMarkers = remember(videoState.activeVideo?.sponsorSegments, duration) {
                        mapSponsorSegmentsToBar(
                            videoState.activeVideo?.sponsorSegments.orEmpty().map { Triple(it.startSec, it.endSec, it.category) },
                            duration,
                        )
                    }
                    if (sbMarkers.isNotEmpty()) {
                        val sbAccent = DesktopColors.Accent
                        val sbOutro = DesktopColors.AccentSecondary
                        val sbWarn = DesktopColors.Warning
                        androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))) {
                            drawRect(Color.White.copy(alpha = 0.14f))
                            sbMarkers.forEach { m ->
                                val color = when (m.category.lowercase()) {
                                    "intro" -> sbAccent
                                    "outro" -> sbOutro
                                    else -> sbWarn
                                }
                                drawRect(
                                    color = color,
                                    topLeft = androidx.compose.ui.geometry.Offset(size.width * m.startRatio, 0f),
                                    size = androidx.compose.ui.geometry.Size(size.width * (m.endRatio - m.startRatio).coerceAtLeast(0.01f), size.height),
                                )
                            }
                        }
                    }
                    Slider(
                        value = (shownPos / duration).toFloat().coerceIn(0f, 1f),
                        onValueChange = { frac -> scrubbingSec = frac * duration },
                        onValueChangeFinished = {
                            scrubbingSec?.let(controller::seekAbsolute)
                            scrubbingSec = null
                        },
                        modifier = Modifier.fillMaxWidth().height(26.dp),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        IconButton(onClick = { controller.seekBy(-10.0) }) {
                            Icon(Icons.Default.FastRewind, contentDescription = tr("desk_rewind"), tint = DesktopColors.TextPrimary)
                        }
                        IconButton(onClick = controller::togglePause) {
                            Icon(if (playback.paused) Icons.Default.PlayArrow else Icons.Default.Pause, contentDescription = if (playback.paused) tr("desk_play") else tr("desk_pause"), tint = DesktopColors.Accent)
                        }
                        IconButton(onClick = { controller.seekBy(10.0) }) {
                            Icon(Icons.Default.FastForward, contentDescription = tr("desk_forward"), tint = DesktopColors.TextPrimary)
                        }
                        IconButton(onClick = controller::toggleMute) {
                            Icon(if (playback.muted) Icons.Default.VolumeOff else Icons.Default.VolumeUp, contentDescription = tr("desk_mute"), tint = DesktopColors.TextPrimary)
                        }
                        Text(tr("desk_volume_pct", playback.volume.toInt()), color = DesktopColors.TextPrimary, style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.weight(1f))
                        if (playback.statsSummary.isNotBlank()) {
                            Text(
                                playback.statsSummary.take(48),
                                color = DesktopColors.AccentSecondary,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        if (playback.abLoopStartSec != null) {
                            Text(
                                "A-B: ${formatVideoTimestamp(playback.abLoopStartSec)}–${playback.abLoopEndSec?.let(::formatVideoTimestamp) ?: "…"}",
                                color = DesktopColors.Warning,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        Text(
                            "${formatVideoTimestamp(shownPos)} / ${formatVideoTimestamp(playback.durationSeconds)}",
                            color = DesktopColors.TextMuted,
                            style = MaterialTheme.typography.labelMedium,
                        )
                        IconButton(onClick = onToggleFullscreen) {
                            Icon(Icons.Default.Fullscreen, contentDescription = "Fullscreen", tint = DesktopColors.TextPrimary)
                        }
                    }
                }
            }

            if (showControlsSheet && !playback.pipMode) {
                DesktopPlayerControlsSheet(
                    playback = playback,
                    controller = controller,
                    onDismiss = { showControlsSheet = false },
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 16.dp),
                )
            }
        }
    }
}
