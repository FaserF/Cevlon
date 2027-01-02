// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.tv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Brightness2
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.audio.WaveformSkipSegment
import de.faserf.designsystem.dpad.ProvideFaserfTvPivotScroll
import de.faserf.designsystem.dpad.rememberIsReducedMotion
import de.faserf.designsystem.glass.TvAntiBandingBackdrop
import de.faserf.designsystem.lyrics.SweptKaraokeLyricsView
import de.faserf.designsystem.media.ArtworkContrastScrim
import de.faserf.designsystem.media.BeatSyncFluidBackdrop
import de.faserf.designsystem.media.ExpressiveWavyScrubber
import de.faserf.designsystem.media.MorphingPlayPauseButton
import de.faserf.designsystem.media.SignalPathFidelityBadge
import de.faserf.designsystem.media.WordByWordLyricsPanel
import de.faserf.designsystem.motion.PredictiveLayerPeekContainer
import de.faserf.designsystem.motion.pauseShrink
import de.faserf.designsystem.motion.rememberPredictiveBackScrubState
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.designsystem.tv.rememberTvGraphicsCapabilityTier
import de.faserf.designsystem.tv.tvAdaptiveGlass
import de.faserf.mediahub.R
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.PlayerVisualMode
import de.faserf.mediahub.controller.adjustLyricsOffsetBy
import de.faserf.mediahub.controller.refreshSignalPath
import de.faserf.mediahub.controller.sendUniversalHandoff
import de.faserf.mediahub.controller.setSongVideoMode
import de.faserf.mediahub.controller.startTogetherForCurrentTrack
import de.faserf.mediahub.phone.MusicStatsForNerdsHud
import de.faserf.mediahub.phone.TvSignalPathDialogHost
import de.faserf.mediahub.ui.InlineMusicVideoSurface
import de.faserf.mediahub.ui.QrCodeImage
import de.faserf.mediahub.ui.SongVideoModeTogglePill
import kotlinx.coroutines.delay

/**
 * 10-foot 2-column `TvNowPlayingScreen`:
 * - Smooth OLED burn-in fade (no jarring blackout cut, preserves focus)
 * - `pauseShrink` spring on artwork + Coil `.crossfade(true)` + [ArtworkContrastScrim]
 * - `AnimatedContent` Lyrics↔Queue swap
 * - SponsorBlock markers + TV D-Pad Left/Right seeking wired in [ExpressiveWavyScrubber]
 */
@Composable
fun TvNowPlayingScreen(
    controller: FaserfPlaybackController,
    onBack: () -> Unit,
    onToggleAudioOnly: (() -> Unit)? = null,
    handleBack: Boolean = true,
) {
    val ui by controller.uiState.collectAsState()
    val tvTier = rememberTvGraphicsCapabilityTier()
    val artCtx = LocalContext.current
    val perfProfile = remember(artCtx) {
        val am = artCtx.getSystemService(android.app.ActivityManager::class.java)
        val is32Bit = android.os.Build.SUPPORTED_64_BIT_ABIS.isEmpty()
        de.faserf.mediahub.ui.TvDevicePerfProfile.forDevice(am?.isLowRamDevice == true, is32Bit)
    }
    var oledBlackout by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var showSignalPath by remember { mutableStateOf(false) }
    var visibleStatusMsg by remember { mutableStateOf("") }
    var chromeVisible by remember { mutableStateOf(true) }
    var lastActivityMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(ui.statusMessage) {
        visibleStatusMsg = ui.statusMessage
        if (ui.statusMessage.isNotBlank()) {
            delay(4_500L)
            visibleStatusMsg = ""
        }
    }

    LaunchedEffect(ui.track?.id) { controller.refreshSignalPath() }
    LaunchedEffect(lastActivityMs, oledBlackout) {
        if (oledBlackout) return@LaunchedEffect
        chromeVisible = true
        delay(FaserfTvTokens.IdleChromeHideMs)
        chromeVisible = false
    }

    val chromeAlpha by animateFloatAsState(
        targetValue = if (chromeVisible) 1f else 0.14f,
        animationSpec = tween(360),
        label = "tv_now_playing_chrome_alpha",
    )
    val blackoutAlpha by animateFloatAsState(
        targetValue = if (oledBlackout) 1f else 0f,
        animationSpec = tween(550),
        label = "tv_oled_blackout_alpha",
    )

    val overlayFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(50); runCatching { overlayFocusRequester.requestFocus() } }
    BackHandler(enabled = oledBlackout || handleBack) {
        if (oledBlackout) { oledBlackout = false; lastActivityMs = System.currentTimeMillis() } else onBack()
    }
    val backState = rememberPredictiveBackScrubState(enabled = oledBlackout || handleBack) {
        if (oledBlackout) { oledBlackout = false; lastActivityMs = System.currentTimeMillis() } else onBack()
    }

    PredictiveLayerPeekContainer(backState.progress, backState.swipeEdge, reducedMotion = rememberIsReducedMotion()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xF2080C16))
                .focusGroup()
                .onPreviewKeyEvent { ev ->
                    if (ev.type == KeyEventType.KeyDown) {
                        lastActivityMs = System.currentTimeMillis()
                        if (ev.key == Key.Back || ev.key == Key.Escape) {
                            if (oledBlackout) oledBlackout = false else onBack()
                            return@onPreviewKeyEvent true
                        }
                        if (oledBlackout) { oledBlackout = false; return@onPreviewKeyEvent true }
                        if (!chromeVisible) { chromeVisible = true; return@onPreviewKeyEvent true }
                    }
                    false
                },
        ) {
            BeatSyncFluidBackdrop(ui.palette.dominant, ui.palette.vibrant, if (perfProfile.animateBackdrop) ui.beatEnergy else 0f, isTv = true)
            ArtworkContrastScrim(ui.palette.dominant, ui.palette.vibrant)

            ProvideFaserfTvPivotScroll(anchorFraction = 0.35f) {
                if (showSignalPath) TvSignalPathDialogHost(controller, ui) { showSignalPath = false }

                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val isCompactHeight = maxHeight <= 600.dp
                    val artSize = if (isCompactHeight) 168.dp else 220.dp
                    val titleSp = if (isCompactHeight) 26f else TvPlayerHudTokens.TITLE_SP
                    val colGap = if (isCompactHeight) 10.dp else 14.dp
                    val hPad = if (isCompactHeight) 36.dp else FaserfTvTokens.DetailStartDp.dp
                    val vPad = if (isCompactHeight) 20.dp else 36.dp
                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = hPad, vertical = vPad),
                        horizontalArrangement = Arrangement.spacedBy(if (isCompactHeight) 28.dp else 44.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                    Column(Modifier.weight(0.45f), verticalArrangement = Arrangement.spacedBy(colGap), horizontalAlignment = Alignment.Start) {
                        SongVideoModeTogglePill(
                            visualMode = ui.visualMode,
                            includeCanvas = false,
                            isTv = true,
                            onSelect = controller::setSongVideoMode,
                            modifier = Modifier.graphicsLayer { alpha = chromeAlpha },
                            initialFocusRequester = overlayFocusRequester,
                        )
                        if (ui.visualMode == PlayerVisualMode.VIDEO) {
                            InlineMusicVideoSurface(
                                controller = controller,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = if (isCompactHeight) 168.dp else 236.dp)
                                    .aspectRatio(16f / 9f)
                                    .clip(RoundedCornerShape(20.dp)),
                                artworkContent = {
                                    val artUrl = ui.track?.artworkUrl.orEmpty()
                                    if (artUrl.isNotBlank()) {
                                        AsyncImage(
                                            model = remember(artUrl, artCtx, perfProfile.artworkDecodeSizePx) {
                                                ImageRequest.Builder(artCtx).data(artUrl).crossfade(true)
                                                    .size(perfProfile.artworkDecodeSizePx, perfProfile.artworkDecodeSizePx).build()
                                            },
                                            contentDescription = ui.track?.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                },
                            )
                        } else {
                            Box(
                                Modifier
                                    .size(artSize)
                                    .pauseShrink(ui.isPlaying)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(FaserfDarkColors.Surface2),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MusicNote,
                                    contentDescription = null,
                                    tint = Color.White.copy(alpha = 0.28f),
                                    modifier = Modifier.size(artSize * 0.36f),
                                )
                                val artUrl = ui.track?.artworkUrl.orEmpty()
                                if (artUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = remember(artUrl, artCtx, perfProfile.artworkDecodeSizePx) {
                                            ImageRequest.Builder(artCtx).data(artUrl).crossfade(true)
                                                .size(perfProfile.artworkDecodeSizePx, perfProfile.artworkDecodeSizePx).build()
                                        },
                                        contentDescription = ui.track?.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                ui.track?.title?.ifBlank { "Nothing Playing" } ?: "Nothing Playing",
                                color = Color.White, fontSize = titleSp.sp,
                                lineHeight = (titleSp * 1.28f).sp,
                                fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                listOfNotNull(ui.track?.artist?.takeIf { it.isNotBlank() }, ui.codecBadge.takeIf { it.isNotBlank() }).joinToString("  •  "),
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = (if (isCompactHeight) 15f else TvPlayerHudTokens.ARTIST_SP).sp,
                                lineHeight = (if (isCompactHeight) 20f else 26f).sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TvLiveElasticScrubber(
                            controller = controller,
                            durationMs = ui.durationMs,
                            skipSegments = ui.sponsorSegments.map { WaveformSkipSegment(it.startMs, it.endMs, it.category) },
                        )
                        Row(Modifier.graphicsLayer { alpha = chromeAlpha }, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            TvTransportBtn(Icons.Default.Shuffle, if (ui.shuffle) "Shuffle ON" else "Shuffle OFF", controller::toggleShuffle, ui.shuffle)
                            TvTransportBtn(Icons.Default.SkipPrevious, "Previous", controller::skipPrevious)
                            MorphingPlayPauseButton(ui.isPlaying, controller::togglePlayPause, size = if (isCompactHeight) 56.dp else 62.dp, accentColor = M3ExpressiveTokens.AccentPrimary, contentColor = M3ExpressiveTokens.SurfaceBase, isTv = true)
                            TvTransportBtn(Icons.Default.SkipNext, "Next", controller::skipNext)
                            TvTransportBtn(if (ui.repeatMode == "one") Icons.Default.RepeatOne else Icons.Default.Repeat, "Repeat: ${ui.repeatMode}", controller::cycleRepeatMode, ui.repeatMode != "off")
                        }
                        Row(Modifier.graphicsLayer { alpha = chromeAlpha }, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            val liked = ui.track?.id?.let { it in ui.likedTrackIds } == true
                            TvTransportBtn(if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder, if (liked) "Unlike" else "Like", { controller.toggleLikeTrack() }, liked)
                            TvTransportBtn(if (showQueue) Icons.Default.Lyrics else Icons.AutoMirrored.Filled.QueueMusic, "Toggle lyrics or queue", { showQueue = !showQueue })
                            TvTransportBtn(Icons.Default.Brightness2, "OLED Blackout", { oledBlackout = true })
                            onToggleAudioOnly?.let { TvTransportBtn(Icons.Default.Headphones, "Audio Only", it) }
                        }
                        Column(Modifier.graphicsLayer { alpha = chromeAlpha }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (!isCompactHeight) MusicStatsForNerdsHud(controller = controller)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                SignalPathFidelityBadge(ui.signalPathReport.badgeLabel, ui.signalPathReport.isBitPerfect, ui.signalPathReport.fidelityScore, { controller.refreshSignalPath(); showSignalPath = true }, isTv = true)
                                TvPillAction(Icons.Default.PhoneAndroid, stringResource(R.string.media_continue_phone)) { controller.sendUniversalHandoff("phone") }
                                TvPillAction(Icons.Default.QrCode2, stringResource(R.string.mh_together)) { controller.startTogetherForCurrentTrack() }
                            }
                            if (!isCompactHeight) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.tvAdaptiveGlass(tier = tvTier, shape = RoundedCornerShape(12.dp), baseFill = M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.27f)).padding(horizontal = 10.dp, vertical = 8.dp),
                                ) {
                                    val qrPayload = if (ui.togetherRoomCode.isNotBlank()) "faserf-app://music?together=${ui.togetherRoomCode}" else "faserf-app://music"
                                    QrCodeImage(payload = qrPayload, sizeDp = 72.dp)
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(if (ui.togetherRoomCode.isNotBlank()) "Together Room ${ui.togetherRoomCode}" else "Scan QR to join on phone", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        ActionChip(if (ui.visualMode == PlayerVisualMode.VIDEO) "Audio Mode" else "Inline Video") {
                                            controller.setSongVideoMode(if (ui.visualMode == PlayerVisualMode.VIDEO) PlayerVisualMode.AUDIO else PlayerVisualMode.VIDEO)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Right Column: smooth AnimatedContent Lyrics <-> Queue
                    Box(
                        modifier = Modifier.weight(0.55f).fillMaxHeight()
                            .tvAdaptiveGlass(tier = tvTier, shape = RoundedCornerShape(20.dp), baseFill = M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.30f)),
                    ) {
                        AnimatedContent(
                            targetState = showQueue,
                            transitionSpec = { fadeIn(tween(220)).togetherWith(fadeOut(tween(160))) },
                            label = "tv_lyrics_queue_swap",
                        ) { queueMode ->
                            if (queueMode) {
                                LazyColumn(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    itemsIndexed(ui.queue, key = { idx, t -> "${idx}_${t.source}_${t.id}" }) { idx, track ->
                                        Surface(
                                            onClick = { controller.playTrack(track, ui.queue) },
                                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                                            colors = ClickableSurfaceDefaults.colors(
                                                containerColor = if (track.id == ui.track?.id) M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.27f) else M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.20f),
                                                contentColor = Color.White, focusedContainerColor = FaserfTvTokens.FocusFill, focusedContentColor = FaserfTvTokens.FocusInverseText,
                                            ),
                                        ) {
                                            Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                Text("${idx + 1}", fontWeight = FontWeight.Bold)
                                                Column {
                                                    Text(track.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(track.artist, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                        }
                                    }
                                }
                            } else if (ui.lyrics.isEmpty()) {
                                Box(
                                    Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        stringResource(R.string.media_synced_lyrics_hint),
                                        color = Color.White.copy(alpha = 0.72f),
                                        fontSize = 18.sp,
                                        lineHeight = 25.sp,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            } else {
                                TvLiveKaraokeLyrics(controller = controller, lines = ui.lyrics)
                            }
                        }
                    }
                    }
                }
            }

            if (visibleStatusMsg.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 14.dp, start = 24.dp, end = 24.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xE0101828))
                        .border(1.dp, FaserfDarkColors.Info.copy(alpha = 0.50f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 16.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = visibleStatusMsg,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Smooth OLED burn-in fade overlay (preserves focus tree underneath)
            if (blackoutAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = blackoutAlpha }
                        .background(Color.Black)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { // tv-touch-backdrop
                            oledBlackout = false
                        },
                ) {
                    TvAntiBandingBackdrop(dominant = ui.palette.dominant, accent = ui.palette.vibrant, oledBlackout = true)
                }
            }
        }
    }
}

@Composable
private fun TvPillAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.33f), Color.White, FaserfTvTokens.FocusFill, FaserfTvTokens.FocusInverseText),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.22f)), shape = RoundedCornerShape(999.dp)),
            focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, Color.White), shape = RoundedCornerShape(999.dp)),
        ),
    ) {
        Row(Modifier.padding(horizontal = 13.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, label, modifier = Modifier.size(16.dp))
            Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun TvLiveElasticScrubber(controller: FaserfPlaybackController, durationMs: Long, skipSegments: List<WaveformSkipSegment>) {
    val ui by controller.uiState.collectAsState()
    val pos by controller.positionMsFlow.collectAsState()
    ExpressiveWavyScrubber(
        positionMs = pos, durationMs = durationMs, isPlaying = ui.isPlaying,
        onSeekMs = controller::seekToMs, accentColor = M3ExpressiveTokens.AccentPrimary,
        isTv = true, skipSegments = skipSegments,
    )
}

@Composable
private fun TvLiveKaraokeLyrics(controller: FaserfPlaybackController, lines: List<de.faserf.designsystem.lyrics.LyricLine>) {
    val ui by controller.uiState.collectAsState()
    val pos by controller.positionMsFlow.collectAsState()
    if (ui.wordByWordLines.isNotEmpty()) {
        WordByWordLyricsPanel(ui.wordByWordLines, pos, ui.lyricsOffsetMs, controller::seekToMs, controller::adjustLyricsOffsetBy, isTv = true)
    } else {
        SweptKaraokeLyricsView(lines = lines, positionMs = controller.effectiveLyricsClockMs(pos), onSeekMs = controller::seekToMs, baseFontSize = 28.sp)
    }
}

@Composable
private fun TvTransportBtn(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, onClick: () -> Unit, primary: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) TvPlayerHudTokens.FOCUS_SCALE else 1.0f, tween(140), label = "tvTransportBtnScale")
    Surface(
        onClick = onClick, shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (primary) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.48f),
            contentColor = if (primary) M3ExpressiveTokens.SurfaceBase else Color.White,
            focusedContainerColor = FaserfTvTokens.FocusFill, focusedContentColor = FaserfTvTokens.FocusInverseText,
        ),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(TvPlayerHudTokens.FOCUS_BORDER_DP.dp, Color.White), shape = CircleShape)),
        modifier = Modifier.size(if (primary) 60.dp else TvPlayerHudTokens.FOCUS_TARGET_MIN_DP.dp).heightIn(min = TvPlayerHudTokens.FOCUS_TARGET_MIN_DP.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }.onFocusChanged { focused = it.isFocused },
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, desc, modifier = Modifier.size(if (primary) 30.dp else 22.dp))
        }
    }
}
