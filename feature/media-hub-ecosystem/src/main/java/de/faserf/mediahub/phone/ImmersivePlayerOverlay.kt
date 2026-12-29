package de.faserf.mediahub.phone

import androidx.compose.animation.core.Animatable
import de.faserf.designsystem.motion.PredictiveBackSlideHandler
import de.faserf.designsystem.motion.predictiveBackSlide
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Tv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import de.faserf.ecosystem.platform.PixelHapticsEngine
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.designsystem.audio.FaserfWaveformScrubber
import de.faserf.designsystem.audio.WaveformSkipSegment
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.lyrics.SweptKaraokeLyricsView
import de.faserf.designsystem.media.BeatSyncFluidBackdrop
import de.faserf.designsystem.media.ExpressiveWavyScrubber
import de.faserf.designsystem.media.MorphingPlayPauseButton
import de.faserf.designsystem.media.SignalPathFidelityBadge
import de.faserf.designsystem.media.WordByWordLyricsPanel
import de.faserf.designsystem.motion.GlyphSwap
import de.faserf.designsystem.motion.pauseShrink
import de.faserf.designsystem.palette.AmbientMeshBackdrop
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.PlayerVisualMode
import de.faserf.mediahub.controller.addCurrentTrackBookmark
import de.faserf.mediahub.controller.adjustLyricsOffsetBy
import de.faserf.mediahub.controller.deleteTrackBookmark
import de.faserf.mediahub.controller.openArtistCrossLink
import de.faserf.mediahub.controller.refreshSignalPath
import de.faserf.mediahub.controller.sendUniversalHandoff
import de.faserf.mediahub.controller.setAdaptiveDrcEnabled
import de.faserf.mediahub.controller.setMusicHapticsEnabled
import de.faserf.mediahub.controller.setReplayGainMode
import de.faserf.mediahub.controller.setSampleRateCapHz
import de.faserf.mediahub.controller.setSurroundDownmixEnabled
import de.faserf.mediahub.controller.setUsbBitPerfectPreferred
import de.faserf.mediahub.controller.startTogetherForCurrentTrack
import de.faserf.mediahub.controller.watchCurrentTrackVideo
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

private enum class ActivePlayerSheet { NONE, LYRICS, QUEUE, RELATED, AUDIO_LAB, TOGETHER, SIGNAL_PATH }

/**
 * Fullscreen morphing Pixel 17 phone player hosted inside `MorphingPlayerSheetHost`.
 */
@Composable
fun ImmersivePlayerOverlay(
    controller: FaserfPlaybackController,
    tier: FaserfGlassTier,
    onCollapse: () -> Unit,
    onCastClick: (() -> Unit)? = null,
) {
    val ui by controller.uiState.collectAsState()
    val context = LocalContext.current
    val view = LocalView.current
    var activeSheet by remember { mutableStateOf(ActivePlayerSheet.NONE) }
    val sheetBackProgress = remember { Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(ui.track?.id) { controller.refreshSignalPath() }

    PredictiveBackSlideHandler(progress = sheetBackProgress, enabled = activeSheet != ActivePlayerSheet.NONE) {
        activeSheet = ActivePlayerSheet.NONE
    }

    Box(modifier = Modifier.fillMaxSize()) {
        BeatSyncFluidBackdrop(
            primaryColor = ui.palette.meshStops.firstOrNull() ?: Color(0xFF4F46E5),
            secondaryColor = ui.palette.meshStops.getOrElse(1) { Color(0xFF0EA5E9) },
            beatEnergy = ui.beatEnergy,
            isTv = false,
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top bar: Collapse + Audio/Video/Canvas toggle
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.20f)).clickable(onClick = onCollapse),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.KeyboardArrowDown, "Collapse", tint = Color.White)
                }
                Row(
                    Modifier.clip(RoundedCornerShape(999.dp)).background(M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.20f)).padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    PlayerVisualMode.entries.forEach { mode ->
                        val active = ui.visualMode == mode
                        Text(
                            mode.name.lowercase().replaceFirstChar { it.uppercase() },
                            color = if (active) M3ExpressiveTokens.SurfaceBase else Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (active) Color.White else Color.Transparent)
                                .clickable {
                                    PixelHapticsEngine.elasticTick(context, view)
                                    controller.setVisualMode(mode)
                                    if (mode == PlayerVisualMode.VIDEO) controller.watchCurrentTrackVideo()
                                }
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.20f))
                        .clickable { onCastClick?.invoke() ?: controller.sendUniversalHandoff("picker") },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Cast, "Handoff or Multi-Room", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }

            // Center hero: Artwork OR Karaoke Lyrics
            if (activeSheet == ActivePlayerSheet.LYRICS) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 14.dp)) {
                    LiveKaraokeLyricsPane(controller = controller, lines = ui.lyrics)
                }
            } else {
                de.faserf.designsystem.media.FaserfConstrainedHeroArtwork(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    widthFraction = 0.88f,
                    verticalPadding = 12.dp,
                    artworkModifier = Modifier
                        .pauseShrink(ui.isPlaying)
                        .clip(RoundedCornerShape(24.dp))
                        .background(FaserfDarkColors.Surface2),
                ) {
                    if (!ui.track?.artworkUrl.isNullOrBlank()) {
                        val artCtx = LocalContext.current
                        val artUrl = ui.track?.artworkUrl.orEmpty()
                        AsyncImage(
                            model = remember(artUrl, artCtx) { ImageRequest.Builder(artCtx).data(artUrl).size(720, 720).build() },
                            contentDescription = ui.track?.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            // Track Info + Scrubber + Transport + Sheet Dock
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            ui.track?.title?.ifBlank { "Nothing Playing" } ?: "Nothing Playing",
                            color = Color.White,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            listOfNotNull(
                                ui.track?.artist?.takeIf { it.isNotBlank() },
                                ui.codecBadge.takeIf { it.isNotBlank() },
                            ).joinToString("  •  "),
                            color = M3ExpressiveTokens.OnSurfaceMuted.copy(alpha = 0.80f),
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clickable { controller.openArtistCrossLink() },
                        )
                    }
                    val liked = ui.track?.id?.let { it in ui.likedTrackIds } == true
                    Box(
                        modifier = Modifier.size(48.dp).clip(CircleShape).clickable {
                            PixelHapticsEngine.confirmWave(context, view)
                            controller.toggleLikeTrack()
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = if (liked) "Unlike" else "Like",
                            tint = if (liked) M3ExpressiveTokens.AccentDanger else Color(0xCCCBD5E1),
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
                LiveElasticScrubber(
                    controller = controller,
                    durationMs = ui.durationMs,
                    activeColor = Color.White,
                    seed = ui.track?.id ?: "phone-track",
                    skipSegments = ui.sponsorSegments.map {
                        WaveformSkipSegment(
                            startMs = it.startMs,
                            endMs = it.endMs,
                            label = it.category,
                        )
                    },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.Shuffle,
                        "Shuffle",
                        tint = if (ui.shuffle) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.OnSurfaceMuted.copy(alpha = 0.60f),
                        modifier = Modifier.size(24.dp).clickable { PixelHapticsEngine.elasticTick(context, view); controller.toggleShuffle() },
                    )
                    Icon(Icons.Default.SkipPrevious, "Previous", tint = Color.White, modifier = Modifier.size(36.dp).clickable { PixelHapticsEngine.elasticTick(context, view); controller.skipPrevious() })
                    MorphingPlayPauseButton(
                        isPlaying = ui.isPlaying,
                        onClick = { PixelHapticsEngine.springDetent(context, view); controller.togglePlayPause() },
                        size = 66.dp,
                        accentColor = Color.White,
                        contentColor = M3ExpressiveTokens.SurfaceBase,
                        isTv = false,
                    )
                    Icon(Icons.Default.SkipNext, "Next", tint = Color.White, modifier = Modifier.size(36.dp).clickable { PixelHapticsEngine.elasticTick(context, view); controller.skipNext() })
                    Icon(
                        if (ui.repeatMode == "one") Icons.Default.RepeatOne else Icons.Default.Repeat,
                        "Repeat",
                        tint = if (ui.repeatMode != "off") M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.OnSurfaceMuted.copy(alpha = 0.60f),
                        modifier = Modifier.size(24.dp).clickable { PixelHapticsEngine.elasticTick(context, view); controller.cycleRepeatMode() },
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                    DockSheetBtn(Icons.Default.Lyrics, "Lyrics", activeSheet == ActivePlayerSheet.LYRICS) {
                        activeSheet = if (activeSheet == ActivePlayerSheet.LYRICS) ActivePlayerSheet.NONE else ActivePlayerSheet.LYRICS
                    }
                    DockSheetBtn(Icons.Default.QueueMusic, "Up Next", activeSheet == ActivePlayerSheet.QUEUE) {
                        activeSheet = ActivePlayerSheet.QUEUE
                    }
                    DockSheetBtn(Icons.Default.AutoAwesome, "Related", activeSheet == ActivePlayerSheet.RELATED) {
                        activeSheet = ActivePlayerSheet.RELATED
                    }
                    DockSheetBtn(Icons.Default.Equalizer, "Audio Lab", activeSheet == ActivePlayerSheet.AUDIO_LAB) {
                        activeSheet = ActivePlayerSheet.AUDIO_LAB
                    }
                    DockSheetBtn(Icons.Default.Groups, "Together", activeSheet == ActivePlayerSheet.TOGETHER) {
                        controller.startTogetherForCurrentTrack()
                        activeSheet = ActivePlayerSheet.TOGETHER
                    }
                }
                if (ui.statusMessage.isNotBlank()) {
                    Text(
                        ui.statusMessage,
                        color = FaserfDarkColors.Info,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                }
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    SignalPathFidelityBadge(
                        label = ui.signalPathReport.badgeLabel,
                        isBitPerfect = ui.signalPathReport.isBitPerfect,
                        score = ui.signalPathReport.fidelityScore,
                        onClick = {
                            controller.refreshSignalPath()
                            activeSheet = ActivePlayerSheet.SIGNAL_PATH
                        },
                        isTv = false,
                    )
                }
            }
        }

        if (activeSheet != ActivePlayerSheet.NONE && activeSheet != ActivePlayerSheet.LYRICS) {
            Box(modifier = Modifier.fillMaxSize().predictiveBackSlide(sheetBackProgress)) {
                when (activeSheet) {
                    ActivePlayerSheet.QUEUE -> PhoneQueueSheet(controller) { activeSheet = ActivePlayerSheet.NONE }
                    ActivePlayerSheet.RELATED -> PhoneRelatedTracksSheet(controller) { activeSheet = ActivePlayerSheet.NONE }
                    ActivePlayerSheet.AUDIO_LAB -> AudioLabSheet(controller) { activeSheet = ActivePlayerSheet.NONE }
                    ActivePlayerSheet.TOGETHER -> TogetherRoomSheet(controller) { activeSheet = ActivePlayerSheet.NONE }
                    ActivePlayerSheet.SIGNAL_PATH -> {
                        val pos by controller.positionMsFlow.collectAsState()
                        SignalPathAndBookmarksDialog(
                            report = ui.signalPathReport,
                            replayGainMode = ui.replayGainMode,
                            adaptiveDrcEnabled = ui.adaptiveDrcEnabled,
                            musicHapticsEnabled = ui.musicHapticsEnabled,
                            usbBitPerfectPreferred = ui.usbBitPerfectPreferred,
                            surroundDownmixEnabled = ui.surroundDownmixEnabled,
                            sampleRateCapHz = ui.sampleRateCapHz,
                            bookmarks = ui.activeTrackBookmarks,
                            currentPositionMs = pos,
                            isTv = false,
                            onSetReplayGainMode = controller::setReplayGainMode,
                            onToggleAdaptiveDrc = controller::setAdaptiveDrcEnabled,
                            onToggleMusicHaptics = controller::setMusicHapticsEnabled,
                            onToggleUsbBitPerfect = controller::setUsbBitPerfectPreferred,
                            onToggleSurroundDownmix = controller::setSurroundDownmixEnabled,
                            onSetSampleRateCapHz = controller::setSampleRateCapHz,
                            onAddBookmark = { controller.addCurrentTrackBookmark() },
                            onSeekBookmark = { ms -> controller.seekToMs(ms); activeSheet = ActivePlayerSheet.NONE },
                            onDeleteBookmark = controller::deleteTrackBookmark,
                            onDismiss = { activeSheet = ActivePlayerSheet.NONE },
                            statsSlot = { MusicStatsForNerdsHud(controller = controller) },
                        )
                    }
                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun LiveElasticScrubber(
    controller: FaserfPlaybackController,
    durationMs: Long,
    activeColor: Color,
    seed: String,
    skipSegments: List<WaveformSkipSegment>,
) {
    val pos by controller.positionMsFlow.collectAsState()
    val ui by controller.uiState.collectAsState()
    ExpressiveWavyScrubber(
        positionMs = pos,
        durationMs = durationMs,
        isPlaying = ui.isPlaying,
        onSeekMs = controller::seekToMs,
        accentColor = activeColor,
        isTv = false,
    )
}

@Composable
private fun LiveKaraokeLyricsPane(
    controller: FaserfPlaybackController,
    lines: List<de.faserf.designsystem.lyrics.LyricLine>,
) {
    val ui by controller.uiState.collectAsState()
    val pos by controller.positionMsFlow.collectAsState()
    val ctx = LocalContext.current
    if (ui.wordByWordLines.isNotEmpty()) {
        WordByWordLyricsPanel(
            lines = ui.wordByWordLines,
            positionMs = pos,
            offsetMs = ui.lyricsOffsetMs,
            onSeekMs = controller::seekToMs,
            onAdjustOffsetMs = controller::adjustLyricsOffsetBy,
            onShareLine = { quote ->
                LyricShareCardHelper.shareQuote(ctx, quote, ui.track?.title.orEmpty(), ui.track?.artist.orEmpty())
            },
            isTv = false,
        )
    } else {
        SweptKaraokeLyricsView(
            lines = lines,
            positionMs = pos,
            onSeekMs = controller::seekToMs,
        )
    }
}

@Composable
private fun DockSheetBtn(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable(onClick = onClick).padding(8.dp),
    ) {
        Icon(icon, label, tint = if (active) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.OnSurfaceMuted.copy(alpha = 0.80f), modifier = Modifier.size(22.dp))
        Text(label, color = if (active) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.OnSurfaceMuted.copy(alpha = 0.80f), fontSize = 11.sp)
    }
}
