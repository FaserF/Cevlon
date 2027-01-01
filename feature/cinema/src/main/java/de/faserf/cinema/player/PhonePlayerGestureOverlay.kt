// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.Window
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinema.R
import de.faserf.designsystem.player.ProContentStripDrawer
import de.faserf.designsystem.player.ProContentStripItem
import de.faserf.designsystem.player.ProSkipSegmentButton
import de.faserf.designsystem.player.ProSplitTrackSheet
import de.faserf.designsystem.player.ProTrackOption
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot

/**
 * Unified Phone/Tablet player overlay driven by a single [CinemaTouchGestures] state machine:
 * instant center tap, edge double-tap seek, pinch-vs-tap suppression, fractional volume/brightness
 * side gauges, hold-to-unlock ring, swipe-up chapters strip, HDR-aware scrim, and 4s auto-hide.
 */
@Composable
fun PhonePlayerGestureOverlay(
    state: CinemaPlayerUiState,
    window: Window,
    callbacks: CinemaPlayerCallbacks,
) {
    val context = LocalContext.current
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val gestures = remember { CinemaTouchGestures() }
    val scrubber = remember { CinemaScrubberState() }
    var isScrubbing by remember { mutableStateOf(false) }
    var gestureBanner by remember { mutableStateOf<String?>(null) }
    var bannerSeq by remember { mutableIntStateOf(0) }
    var sideGauge by remember { mutableStateOf<Pair<Boolean, Float>?>(null) } // isLeft(brightness) -> 0..1
    var unlockProgress by remember { mutableFloatStateOf(0f) }
    var showSheet by remember { mutableStateOf(false) }
    var showSplitTracks by remember { mutableStateOf(false) }
    var showContentStrip by remember { mutableStateOf(false) }
    var speedBoostActive by remember { mutableStateOf(false) }
    var priorSpeed by remember { mutableStateOf(state.speed) }
    var rootHeightPx by remember { mutableIntStateOf(1) }
    var brightness by remember { mutableFloatStateOf(window.attributes.screenBrightness.takeIf { it >= 0f } ?: 0.5f) }

    val latestState by androidx.compose.runtime.rememberUpdatedState(state)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var holdJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun applyActions(actions: List<CinemaTouchGestures.Action>) {
        val st = latestState
        actions.forEach { act ->
            when (act) {
                CinemaTouchGestures.Action.ToggleOsd -> callbacks.onToggleOsd()
                CinemaTouchGestures.Action.TogglePlayPause -> callbacks.onTogglePlayPause()
                is CinemaTouchGestures.Action.DoubleTapSeek -> {
                    val delta = (if (act.forward) 1 else -1) * callbacks.seekStepSeconds * 1_000L
                    callbacks.onSeekByMs(delta)
                    gestureBanner = if (act.forward) "+${callbacks.seekStepSeconds}s" else "-${callbacks.seekStepSeconds}s"
                    bannerSeq++
                }
                is CinemaTouchGestures.Action.ScrubPreview -> {
                    isScrubbing = true
                    callbacks.onScrubPreviewMs(act.positionMs)
                    gestureBanner = CinemaPlayerStateLogic.formatTimeMs(act.positionMs)
                }
                is CinemaTouchGestures.Action.ScrubCommit -> {
                    isScrubbing = false
                    callbacks.onSeekToMs(act.positionMs)
                    callbacks.onScrubPreviewMs(null)
                }
                CinemaTouchGestures.Action.ScrubCancel -> {
                    isScrubbing = false
                    callbacks.onScrubPreviewMs(null)
                }
                is CinemaTouchGestures.Action.AdjustBrightness -> {
                    brightness = act.level
                    window.attributes = window.attributes.apply { screenBrightness = brightness }
                    sideGauge = true to brightness
                    gestureBanner = "Brightness ${(brightness * 100).toInt()}%"
                }
                is CinemaTouchGestures.Action.AdjustVolume -> {
                    val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    val target = (act.fraction * maxVol).toInt().coerceIn(0, maxVol)
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                    sideGauge = false to act.fraction
                    gestureBanner = "Volume ${(act.fraction * 100).toInt()}%"
                }
                is CinemaTouchGestures.Action.Zoom -> {
                    callbacks.onSelectZoom(act.percent, st.zoomPreset)
                    gestureBanner = "Zoom ${act.percent}%"
                }
                is CinemaTouchGestures.Action.BoostSpeed -> {
                    if (act.active && !speedBoostActive) {
                        priorSpeed = st.speed; speedBoostActive = true
                        callbacks.onSelectSpeed(2.0); gestureBanner = "2.0x Speed"
                    } else if (!act.active && speedBoostActive) {
                        speedBoostActive = false; callbacks.onSelectSpeed(priorSpeed)
                    }
                }
                is CinemaTouchGestures.Action.HoldUnlockProgress -> unlockProgress = act.progress
                CinemaTouchGestures.Action.Unlocked -> { unlockProgress = 0f; callbacks.onToggleScreenLock(false) }
                CinemaTouchGestures.Action.ClearBanner -> {
                    sideGauge = null
                    if (bannerSeq == 0 || gestureBanner?.endsWith("s") != true) gestureBanner = null
                }
            }
        }
    }

    LaunchedEffect(bannerSeq) {
        if (bannerSeq > 0) {
            delay(850L)
            gestureBanner = null
        }
    }

    LaunchedEffect(state.isOsdVisible, state.isPaused, state.osdInteractionSeq, showSheet, showSplitTracks, showContentStrip, isScrubbing) {
        if (state.isOsdVisible && !state.isPaused && !showSheet && !showSplitTracks && !showContentStrip && !isScrubbing && !state.isInPip) {
            delay(4_000L)
            callbacks.onHideOsd()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { rootHeightPx = it.size.height.coerceAtLeast(1) }
            .pointerInput(state.screenLocked, state.touchGesturesEnabled, state.doubleTapSeekEnabled, state.isLive) {
                awaitPointerEventScope {
                    var isTwoFinger = false
                    try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val st = latestState
                        val active = event.changes.filter { it.pressed }
                        val nowMs = SystemClock.uptimeMillis()
                        when {
                            active.size >= 2 -> {
                                holdJob?.cancel(); holdJob = null
                                val dist = hypot(active[1].position.x - active[0].position.x, active[1].position.y - active[0].position.y)
                                if (!isTwoFinger) {
                                    isTwoFinger = true
                                    applyActions(gestures.onTwoFingerDown(dist, st.zoomPercent, st.screenLocked))
                                } else {
                                    applyActions(gestures.onTwoFingerMove(dist, st.touchGesturesEnabled, st.screenLocked))
                                }
                                active.forEach { it.consume() }
                            }
                            active.size == 1 -> {
                                val p = active[0]
                                if (!p.previousPressed) {
                                    val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                    val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol
                                    applyActions(gestures.onDown(p.position.x, p.position.y, nowMs, st.positionMs, brightness, curVol, st.zoomPercent, st.screenLocked))
                                    holdJob?.cancel()
                                    holdJob = scope.launch {
                                        while (true) {
                                            delay(60L)
                                            val cur = latestState
                                            applyActions(gestures.onLongPressTick(SystemClock.uptimeMillis(), cur.isLive, cur.screenLocked))
                                        }
                                    }
                                } else if (!isTwoFinger) {
                                    applyActions(gestures.onMove(p.position.x, p.position.y, size.width.toFloat(), size.height.toFloat(), st.durationMs, st.isLive, st.touchGesturesEnabled, st.screenLocked))
                                    applyActions(gestures.onLongPressTick(nowMs, st.isLive, st.screenLocked))
                                }
                            }
                            active.isEmpty() -> {
                                holdJob?.cancel(); holdJob = null
                                val last = event.changes.firstOrNull()
                                if (last != null) {
                                    applyActions(gestures.onUp(last.position.x, nowMs, size.width.toFloat(), st.doubleTapSeekEnabled, st.screenLocked))
                                } else {
                                    applyActions(gestures.onCancel())
                                }
                                isTwoFinger = false
                            }
                        }
                    }
                    } finally {
                        holdJob?.cancel()
                        holdJob = null
                        applyActions(gestures.onCancel())
                    }
                }
            },
    ) {
        sideGauge?.let { (isLeft, level) ->
            Box(
                modifier = Modifier
                    .align(if (isLeft) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(horizontal = 24.dp)
                    .width(8.dp)
                    .height(140.dp)
                    .background(Color.White.copy(alpha = 0.25f), RoundedCornerShape(999.dp)),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(level.coerceIn(0.05f, 1f))
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(999.dp)),
                )
            }
        }

        gestureBanner?.let { label ->
            Surface(
                modifier = Modifier.align(Alignment.Center),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.80f),
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    state.trickplayCrop?.let { crop ->
                        TrickplayTilePreview(crop = crop, authHeaders = state.trickplayAuthHeaders, modifier = Modifier.size(144.dp, 81.dp))
                        Spacer(Modifier.height(6.dp))
                    } ?: state.bifFrame?.let { bifFrame ->
                        EmbyBifFramePreview(frame = bifFrame, modifier = Modifier.size(144.dp, 81.dp))
                        Spacer(Modifier.height(6.dp))
                    }
                    Text(label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
        }

        state.sleepWarningRemainingSec?.let { rem ->
            CinemaSleepWarningBanner(
                remainingSec = rem,
                onExtend15m = { callbacks.onSetSleepTimer(15) },
                onCancel = { callbacks.onSetSleepTimer(null) },
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 24.dp),
            )
        }

        state.activeSkip?.let { prompt ->
            ProSkipSegmentButton(
                label = prompt.label,
                autoSkipSeconds = prompt.autoSkipRemainingSeconds,
                onSkip = callbacks.onExecuteSkip,
                onDismiss = callbacks.onDismissSkip,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 104.dp),
            )
        }

        if (state.screenLocked && !state.isInPip) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.85f),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (unlockProgress > 0.01f) {
                        CircularProgressIndicator(progress = { unlockProgress }, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.LockOpen, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    }
                    Text(stringResource(R.string.cinema_screen_locked) + " (hold to unlock)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        if (state.statsVisible && !state.isInPip) {
            CinemaStatsOverlay(
                stats = state.playbackStats,
                engineLabel = state.activeEngineLabel,
                modifier = Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.safeDrawing).padding(start = 16.dp, top = 56.dp),
            )
        }

        AnimatedVisibility(
            visible = state.isOsdVisible && !state.isInPip && !showSheet && !showSplitTracks,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Box(
                modifier = Modifier.fillMaxSize().background(CinemaControlsScrim.verticalBrush(state.isHdrOutput)).windowInsetsPadding(WindowInsets.safeDrawing),
            ) {
                Row(
                    modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = callbacks.onClose) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(state.title, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        state.episodeContinuity?.takeIf { it.badgeLabel.isNotBlank() }?.let { c ->
                            de.faserf.designsystem.media.EpisodeContinuityBadge(milestoneName = c.milestone.name, label = c.badgeLabel)
                        }
                    }
                    IconButton(onClick = { callbacks.onToggleScreenLock(true) }) { Icon(Icons.Rounded.Lock, stringResource(R.string.cinema_lock_screen), tint = Color.White) }
                    IconButton(onClick = callbacks.onStartTogether) { Icon(Icons.Rounded.Groups, "Together Mode", tint = MaterialTheme.colorScheme.primary) }
                    IconButton(onClick = callbacks.onCastCurrent) { Icon(Icons.Rounded.Cast, "Cast / Handoff", tint = Color.White) }
                    IconButton(onClick = { showSplitTracks = !showSplitTracks }) {
                        Icon(Icons.Rounded.Subtitles, "Audio & Subtitles", tint = if (showSplitTracks) MaterialTheme.colorScheme.primary else Color.White)
                    }
                    IconButton(onClick = { showSheet = true }) { Icon(Icons.Rounded.Tune, "Controls", tint = Color.White) }
                    IconButton(onClick = callbacks.onEnterPip) { Icon(Icons.Rounded.PictureInPictureAlt, "PiP", tint = Color.White) }
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .onGloballyPositioned { coords ->
                            callbacks.onControlsHeightChanged((coords.size.height.toDouble() / rootHeightPx.toDouble()).coerceIn(0.0, 0.45))
                        }
                        .pointerInput(state.chapters.size) {
                            if (state.chapters.isEmpty()) return@pointerInput
                            detectVerticalDragGestures { _, dragAmount ->
                                if (dragAmount < -24f) showContentStrip = true
                                else if (dragAmount > 24f) showContentStrip = false
                            }
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    if (showContentStrip && state.chapters.isNotEmpty()) {
                        if (state.chapterTrickplayCrops.any { it != null }) {
                            CinemaChapterThumbnailStrip(
                                chapters = state.chapters,
                                crops = state.chapterTrickplayCrops,
                                authHeaders = state.trickplayAuthHeaders,
                                activePositionMs = state.positionMs,
                                onJumpToChapter = callbacks.onJumpToChapter,
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                        } else {
                            ProContentStripDrawer(
                                title = "Chapters",
                                items = state.chapters.mapIndexed { idx, ch ->
                                    ProContentStripItem(
                                        id = "ph_ch_$idx",
                                        title = ch.name.ifBlank { "Chapter ${idx + 1}" },
                                        badge = CinemaPlayerStateLogic.formatTimeMs(ch.startPositionMs),
                                        active = state.positionMs >= ch.startPositionMs && (idx == state.chapters.lastIndex || state.positionMs < state.chapters[idx + 1].startPositionMs),
                                    )
                                },
                                onSelect = { item ->
                                    item.id.substringAfter("ph_ch_").toIntOrNull()?.let { i ->
                                        if (i in state.chapters.indices) callbacks.onJumpToChapter(state.chapters[i].startPositionMs)
                                    }
                                },
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                        }
                    }
                    if (!state.isLive && state.durationMs > 0L) {
                        val bufferedFrac = if (state.cacheEndMs > 0L) (state.cacheEndMs.toFloat() / state.durationMs).coerceIn(state.progressFraction, 1f) else state.progressFraction
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Slider(
                                value = state.progressFraction,
                                onValueChange = { frac ->
                                    if (!scrubber.dragging) {
                                        scrubber.begin(state.positionMs)
                                        isScrubbing = true
                                    }
                                    val target = (frac * state.durationMs).toLong()
                                    val live = scrubber.update(target, state.durationMs, SystemClock.uptimeMillis())
                                    callbacks.onScrubPreviewMs(scrubber.previewMs)
                                    live?.let(callbacks.onSeekToMs)
                                },
                                onValueChangeFinished = {
                                    isScrubbing = false
                                    callbacks.onSeekToMs(scrubber.commit())
                                    callbacks.onScrubPreviewMs(null)
                                },
                            )
                            val chapterMarkerColor = MaterialTheme.colorScheme.tertiary
                            Canvas(modifier = Modifier.fillMaxWidth().height(4.dp).align(Alignment.Center).padding(horizontal = 10.dp)) {
                                if (bufferedFrac > state.progressFraction) {
                                    drawRoundRect(Color.White.copy(alpha = 0.35f), Offset(size.width * state.progressFraction, 0f), Size(size.width * (bufferedFrac - state.progressFraction), size.height), CornerRadius(2f, 2f))
                                }
                                for (ch in state.chapters) {
                                    val frac = (ch.startPositionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f)
                                    if (frac in 0.01f..0.99f) drawLine(chapterMarkerColor, Offset(size.width * frac, 0f), Offset(size.width * frac, size.height), strokeWidth = 3f)
                                }
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(CinemaPlayerStateLogic.formatTimeMs(state.positionMs), color = Color.White, fontSize = 12.sp)
                        IconButton(onClick = callbacks.onTogglePlayPause) {
                            Icon(if (state.isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, "Play/Pause", tint = Color.White, modifier = Modifier.size(34.dp))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            CinemaTrackAndSyncHelper.formatEndsAtTime(System.currentTimeMillis(), state.positionMs, state.durationMs, state.speed)?.let {
                                Text(stringResource(R.string.cinema_ends_at, it), color = MaterialTheme.colorScheme.primary, fontSize = 11.sp)
                            }
                            state.sleepTimerRemainingMin?.let { Text("${it}m", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp) }
                            Text(
                                state.zoomPreset.label, color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                                modifier = Modifier.clickable {
                                    val nextIdx = (state.zoomPreset.ordinal + 1) % CinemaZoomPreset.entries.size
                                    callbacks.onSelectZoom(state.zoomPercent, CinemaZoomPreset.entries[nextIdx])
                                }.padding(horizontal = 6.dp),
                            )
                        }
                    }
                }
            }
        }

        if (showSplitTracks && !state.isInPip) {
            Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.60f)).padding(16.dp), contentAlignment = Alignment.Center) {
                ProSplitTrackSheet(
                    audioTracks = state.audioTracks.map { tr -> ProTrackOption(tr.id.toString(), tr.title.orEmpty().ifBlank { tr.language.orEmpty().ifBlank { "Track ${tr.id}" } }, listOfNotNull(tr.language?.takeIf { it.isNotBlank() }, tr.codec?.takeIf { it.isNotBlank() }).joinToString(" · "), tr.selected) },
                    subtitleTracks = buildList {
                        add(ProTrackOption("off", "Off", selected = state.subtitleTracks.none { it.selected }))
                        state.subtitleTracks.forEach { tr -> add(ProTrackOption(tr.id.toString(), tr.title.orEmpty().ifBlank { tr.language.orEmpty().ifBlank { "Sub ${tr.id}" } }, listOfNotNull(tr.language?.takeIf { it.isNotBlank() }, tr.codec?.takeIf { it.isNotBlank() }).joinToString(" · "), tr.selected)) }
                    },
                    audioOffsetMs = state.audioOffsetMs,
                    subtitleOffsetMs = state.subtitleOffsetMs,
                    onSelectAudio = { id -> id.toLongOrNull()?.let(callbacks.onSelectAudio) },
                    onSelectSubtitle = { id -> callbacks.onSelectSubtitle(if (id == "off") null else id.toLongOrNull()) },
                    onAudioOffsetChange = callbacks.onSetAudioOffsetMs,
                    onSubtitleOffsetChange = callbacks.onSetSubtitleOffsetMs,
                    onDismiss = { showSplitTracks = false },
                )
            }
        }
        if (showSheet && !state.isInPip) {
            CinemaPlayerSettingsDrawer(state = state, callbacks = callbacks, onDismiss = { showSheet = false })
        }
    }
}
