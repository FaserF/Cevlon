// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.audio.WaveformSkipSegment
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.lyrics.SweptKaraokeLyricsView
import de.faserf.designsystem.media.ArtworkContrastScrim
import de.faserf.designsystem.media.BeatSyncFluidBackdrop
import de.faserf.designsystem.media.ExpressiveWavyScrubber
import de.faserf.designsystem.media.FaserfConstrainedHeroArtwork
import de.faserf.designsystem.media.MorphingPlayPauseButton
import de.faserf.designsystem.media.PullDownPlayerHost
import de.faserf.designsystem.media.SignalPathFidelityBadge
import de.faserf.designsystem.media.WordByWordLyricsPanel
import de.faserf.designsystem.motion.PredictiveBackSlideHandler
import de.faserf.designsystem.motion.pauseShrink
import de.faserf.designsystem.motion.predictiveBackSlide
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.ecosystem.platform.PixelHapticsEngine
import de.faserf.mediacore.sync.MusicSourceProvider
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.PlayerVisualMode
import de.faserf.mediahub.controller.addCurrentTrackBookmark
import de.faserf.mediahub.controller.addTrackToDirectPlaylist
import de.faserf.mediahub.controller.adjustLyricsOffsetBy
import de.faserf.mediahub.controller.createDirectPlaylist
import de.faserf.mediahub.controller.deleteTrackBookmark
import de.faserf.mediahub.controller.openArtistCrossLink
import de.faserf.mediahub.controller.refreshSignalPath
import de.faserf.mediahub.controller.sendUniversalHandoff
import de.faserf.mediahub.controller.setAdaptiveDrcEnabled
import de.faserf.mediahub.controller.setMusicHapticsEnabled
import de.faserf.mediahub.controller.setReplayGainMode
import de.faserf.mediahub.controller.setSampleRateCapHz
import de.faserf.mediahub.controller.setSongVideoMode
import de.faserf.mediahub.controller.setSurroundDownmixEnabled
import de.faserf.mediahub.controller.setUsbBitPerfectPreferred
import de.faserf.mediahub.controller.startTogetherForCurrentTrack
import de.faserf.mediahub.controller.toggleDirectTrackLike
import de.faserf.mediahub.ui.InlineMusicVideoSurface
import de.faserf.mediahub.ui.SongVideoModeTogglePill

private enum class ActivePlayerSheet { NONE, LYRICS, QUEUE, PLAYLIST, AUDIO_LAB, TOGETHER, SIGNAL_PATH }

/**
 * Fullscreen morphing phone player wrapped in [PullDownPlayerHost] with:
 * - Working `CANVAS` ambient breathing artwork backdrop + [ArtworkContrastScrim]
 * - Smooth `AnimatedContent` Artwork↔Lyrics swap
 * - SponsorBlock markers wired into [ExpressiveWavyScrubber]
 * - Marquee title, spring Like bounce, Coil `.crossfade(true)`
 * - Clean 5-icon bottom dock (`Lyrics`, `Queue`, `Playlist`, `Audio Lab`, `Together`)
 */
@OptIn(ExperimentalFoundationApi::class)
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
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var abStartMs by remember(ui.track?.id) { mutableStateOf<Long?>(null) }
    var abEndMs by remember(ui.track?.id) { mutableStateOf<Long?>(null) }
    val sharePoster = rememberReplayPosterSharer(
        de.faserf.mediahub.ui.ReplayPosterData(
            title = ui.track?.title ?: "Your Replay",
            periodLabel = "NOW PLAYING",
            totalPlays = ui.queue.size,
            topTracks = ui.queue.take(5).map { "${it.title} — ${it.artist}" },
            topArtists = ui.queue.map { it.artist }.filter { it.isNotBlank() }.distinct().take(5),
        ),
    )
    val sheetBackProgress = remember { Animatable(0f) }
    val liked = ui.track?.id?.let { it in ui.likedTrackIds } == true
    val likeScale by animateFloatAsState(
        targetValue = if (liked) 1.18f else 1.0f,
        animationSpec = spring(dampingRatio = 0.42f, stiffness = 520f),
        label = "like_bounce",
    )
    val inf = rememberInfiniteTransition(label = "canvas_pulse")
    val canvasBreath by inf.animateFloat(
        initialValue = 1.08f,
        targetValue = 1.20f,
        animationSpec = infiniteRepeatable(tween(6_500, easing = LinearEasing), RepeatMode.Reverse),
        label = "canvas_scale",
    )

    LaunchedEffect(ui.track?.id) { controller.refreshSignalPath() }
    LaunchedEffect(abStartMs, abEndMs) {
        val a = abStartMs ?: return@LaunchedEffect; val b = abEndMs ?: return@LaunchedEffect; if (b <= a) return@LaunchedEffect
        var lastSeekNs = 0L
        controller.positionMsFlow.collect { pos ->
            val nowNs = System.nanoTime()
            if (pos >= b && (nowNs - lastSeekNs) > 800_000_000L) { lastSeekNs = nowNs; controller.seekToMs(a) }
        }
    }
    PredictiveBackSlideHandler(progress = sheetBackProgress, enabled = activeSheet != ActivePlayerSheet.NONE) { activeSheet = ActivePlayerSheet.NONE }

    PullDownPlayerHost(
        onDismiss = onCollapse,
        enabled = activeSheet == ActivePlayerSheet.NONE || activeSheet == ActivePlayerSheet.LYRICS,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            BeatSyncFluidBackdrop(
                primaryColor = ui.palette.meshStops.firstOrNull() ?: Color(0xFF4F46E5),
                secondaryColor = ui.palette.meshStops.getOrElse(1) { Color(0xFF0EA5E9) },
                beatEnergy = ui.beatEnergy,
                isTv = false,
            )
            if (ui.visualMode == PlayerVisualMode.CANVAS && ui.track != null) {
                CanvasVideoBackdrop(
                    trackId = ui.track?.id.orEmpty(),
                    title = ui.track?.title.orEmpty(),
                    artist = ui.track?.artist.orEmpty(),
                    provider = ui.track?.source.orEmpty(),
                    artworkUrl = ui.track?.artworkUrl.orEmpty(),
                    isPlaying = ui.isPlaying,
                    canvasBreath = canvasBreath,
                )
            }
            ArtworkContrastScrim(
                dominantColor = ui.palette.dominant,
                vibrantColor = ui.palette.vibrant,
                isCanvasMode = ui.visualMode == PlayerVisualMode.CANVAS,
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 22.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Top bar: Collapse + Audio/Video/Canvas toggle + Cast
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)).clickable(onClick = onCollapse),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.KeyboardArrowDown, "Collapse", tint = Color.White)
                    }
                    SongVideoModeTogglePill(
                        visualMode = ui.visualMode,
                        includeCanvas = true,
                        isTv = false,
                        onSelect = { mode ->
                            PixelHapticsEngine.elasticTick(context, view)
                            controller.setSongVideoMode(mode)
                        },
                    )
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f))
                            .clickable { onCastClick?.invoke() ?: controller.sendUniversalHandoff("picker") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Cast, "Handoff or Multi-Room", tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }

                // Center hero: smooth AnimatedContent Artwork <-> Lyrics swap
                AnimatedContent(
                    targetState = activeSheet == ActivePlayerSheet.LYRICS,
                    transitionSpec = {
                        (fadeIn(tween(240)) + scaleIn(initialScale = 0.94f))
                            .togetherWith(fadeOut(tween(180)) + scaleOut(targetScale = 0.94f))
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    label = "hero_lyrics_swap",
                ) { showLyrics ->
                    if (showLyrics) {
                        Box(Modifier.fillMaxSize().padding(vertical = 14.dp)) {
                            LiveKaraokeLyricsPane(controller = controller, lines = ui.lyrics)
                        }
                    } else if (ui.visualMode == PlayerVisualMode.VIDEO) {
                        Box(Modifier.fillMaxSize().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                            InlineMusicVideoSurface(
                                controller = controller,
                                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(20.dp)),
                                artworkContent = {
                                    val artUrl = ui.track?.artworkUrl.orEmpty()
                                    if (artUrl.isNotBlank()) {
                                        AsyncImage(
                                            model = remember(artUrl, context) {
                                                ImageRequest.Builder(context).data(artUrl).crossfade(true).size(720, 720).build()
                                            },
                                            contentDescription = ui.track?.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                },
                            )
                        }
                    } else {
                        FaserfConstrainedHeroArtwork(
                            modifier = Modifier.fillMaxSize(),
                            widthFraction = 0.88f,
                            verticalPadding = 12.dp,
                            artworkModifier = Modifier
                                .pauseShrink(ui.isPlaying)
                                .clip(RoundedCornerShape(24.dp))
                                .background(FaserfDarkColors.Surface2),
                        ) {
                            val artUrl = ui.track?.artworkUrl.orEmpty()
                            if (artUrl.isNotBlank()) {
                                AsyncImage(
                                    model = remember(artUrl, context) {
                                        ImageRequest.Builder(context).data(artUrl).crossfade(true).size(720, 720).build()
                                    },
                                    contentDescription = ui.track?.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }
                if (activeSheet != ActivePlayerSheet.LYRICS && ui.visualMode != PlayerVisualMode.CANVAS) {
                    LiveMiniLyricSlot(controller = controller, lines = ui.lyrics) { activeSheet = ActivePlayerSheet.LYRICS }
                }

                // Track Info + Scrubber + Transport + 5-icon Dock
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                ui.track?.title?.ifBlank { "Nothing Playing" } ?: "Nothing Playing",
                                color = Color.White,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                modifier = Modifier.basicMarquee(),
                            )
                            val spectralBadge = de.faserf.mediahub.controller.PerDeviceAudioProfileStore.formatSpectralBadge(ui.spectralReport, ui.codecBadge)
                            Text(
                                listOfNotNull(
                                    ui.track?.artist?.takeIf { it.isNotBlank() },
                                    spectralBadge.takeIf { it.isNotBlank() } ?: ui.codecBadge.takeIf { it.isNotBlank() },
                                ).joinToString("  •  "),
                                color = Color.White.copy(alpha = 0.82f),
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable { controller.openArtistCrossLink() },
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable {
                                    PixelHapticsEngine.confirmWave(context, view)
                                    val t = ui.track
                                    if (t != null) controller.toggleDirectTrackLike(t) else controller.toggleLikeTrack()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                contentDescription = if (liked) "Unlike" else "Like",
                                tint = if (liked) M3ExpressiveTokens.AccentDanger else Color.White.copy(alpha = 0.84f),
                                modifier = Modifier.size(26.dp).graphicsLayer {
                                    scaleX = likeScale
                                    scaleY = likeScale
                                },
                            )
                        }
                    }

                    LiveElasticScrubber(
                        controller = controller,
                        durationMs = ui.durationMs,
                        activeColor = Color.White,
                        skipSegments = ui.sponsorSegments.map {
                            WaveformSkipSegment(startMs = it.startMs, endMs = it.endMs, label = it.category)
                        },
                    )
                    LiveParityTransportSlot(controller = controller, ui = ui, abStartMs = abStartMs, abEndMs = abEndMs, onSetAbStartMs = { abStartMs = it }, onSetAbEndMs = { abEndMs = it }, onSharePoster = sharePoster)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                    Box(Modifier.size(48.dp).clip(CircleShape).clickable { PixelHapticsEngine.elasticTick(context, view); controller.toggleShuffle() }, contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Shuffle, "Shuffle", tint = if (ui.shuffle) M3ExpressiveTokens.AccentPrimary else Color.White.copy(alpha = 0.72f), modifier = Modifier.size(24.dp)) }
                    Box(Modifier.size(48.dp).clip(CircleShape).clickable { PixelHapticsEngine.elasticTick(context, view); controller.skipPrevious() }, contentAlignment = Alignment.Center) { Icon(Icons.Rounded.SkipPrevious, "Previous", tint = Color.White, modifier = Modifier.size(34.dp)) }
                    MorphingPlayPauseButton(isPlaying = ui.isPlaying, onClick = { PixelHapticsEngine.springDetent(context, view); controller.togglePlayPause() }, size = 66.dp, accentColor = Color.White, contentColor = M3ExpressiveTokens.SurfaceBase, isTv = false)
                    Box(Modifier.size(48.dp).clip(CircleShape).clickable { PixelHapticsEngine.elasticTick(context, view); controller.skipNext() }, contentAlignment = Alignment.Center) { Icon(Icons.Rounded.SkipNext, "Next", tint = Color.White, modifier = Modifier.size(34.dp)) }
                    Box(Modifier.size(48.dp).clip(CircleShape).clickable { PixelHapticsEngine.elasticTick(context, view); controller.cycleRepeatMode() }, contentAlignment = Alignment.Center) { Icon(if (ui.repeatMode == "one") Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "Repeat", tint = if (ui.repeatMode != "off") M3ExpressiveTokens.AccentPrimary else Color.White.copy(alpha = 0.72f), modifier = Modifier.size(24.dp)) }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                        DockSheetBtn(Icons.Rounded.Lyrics, "Lyrics", activeSheet == ActivePlayerSheet.LYRICS) { activeSheet = if (activeSheet == ActivePlayerSheet.LYRICS) ActivePlayerSheet.NONE else ActivePlayerSheet.LYRICS }
                        DockSheetBtn(Icons.AutoMirrored.Rounded.QueueMusic, "Queue", activeSheet == ActivePlayerSheet.QUEUE) { activeSheet = ActivePlayerSheet.QUEUE }
                        DockSheetBtn(Icons.AutoMirrored.Rounded.PlaylistAdd, "Playlist", activeSheet == ActivePlayerSheet.PLAYLIST) { if (ui.track != null) activeSheet = ActivePlayerSheet.PLAYLIST }
                        DockSheetBtn(Icons.Rounded.Equalizer, "Audio", activeSheet == ActivePlayerSheet.AUDIO_LAB) { activeSheet = ActivePlayerSheet.AUDIO_LAB }
                        DockSheetBtn(Icons.Rounded.Groups, "Together", activeSheet == ActivePlayerSheet.TOGETHER) { controller.startTogetherForCurrentTrack(); activeSheet = ActivePlayerSheet.TOGETHER }
                    }

                    if (ui.statusMessage.isNotBlank()) {
                        Text(ui.statusMessage, color = FaserfDarkColors.Info, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.CenterHorizontally))
                    }
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        SignalPathFidelityBadge(
                            label = ui.signalPathReport.badgeLabel,
                            isBitPerfect = ui.signalPathReport.isBitPerfect,
                            score = ui.signalPathReport.fidelityScore,
                            onClick = { controller.refreshSignalPath(); activeSheet = ActivePlayerSheet.SIGNAL_PATH },
                            isTv = false,
                        )
                    }
                }
            }

            if (activeSheet != ActivePlayerSheet.NONE && activeSheet != ActivePlayerSheet.LYRICS) {
                Box(modifier = Modifier.fillMaxSize().predictiveBackSlide(sheetBackProgress)) {
                    when (activeSheet) {
                        ActivePlayerSheet.QUEUE -> PhoneQueueSheet(controller) { activeSheet = ActivePlayerSheet.NONE }
                        ActivePlayerSheet.PLAYLIST -> ui.track?.let { tr ->
                            AddToPlaylistSheet(
                                track = tr,
                                playlists = ui.directPlaylists,
                                onSelectPlaylist = { pl -> controller.addTrackToDirectPlaylist(MusicSourceProvider.fromRaw(pl.provider), pl.id, tr) },
                                onCreateNew = { showCreatePlaylist = true },
                                onKeepOffline = { _ -> controller.keepPlaylistTracksOffline(context, listOf(tr)) },
                                onDismiss = { activeSheet = ActivePlayerSheet.NONE },
                            )
                        }
                        ActivePlayerSheet.AUDIO_LAB -> AudioLabSheet(controller) { activeSheet = ActivePlayerSheet.NONE }
                        ActivePlayerSheet.TOGETHER -> TogetherRoomSheet(controller) { activeSheet = ActivePlayerSheet.NONE }
                        ActivePlayerSheet.SIGNAL_PATH -> {
                            val pos by controller.positionMsFlow.collectAsState()
                            SignalPathAndBookmarksDialog(
                                report = ui.signalPathReport, replayGainMode = ui.replayGainMode,
                                adaptiveDrcEnabled = ui.adaptiveDrcEnabled, musicHapticsEnabled = ui.musicHapticsEnabled,
                                usbBitPerfectPreferred = ui.usbBitPerfectPreferred, surroundDownmixEnabled = ui.surroundDownmixEnabled,
                                sampleRateCapHz = ui.sampleRateCapHz, bookmarks = ui.activeTrackBookmarks,
                                currentPositionMs = pos, isTv = false, diagnosticsRows = ui.diagnosticsRows,
                                onSetReplayGainMode = controller::setReplayGainMode, onToggleAdaptiveDrc = controller::setAdaptiveDrcEnabled,
                                onToggleMusicHaptics = controller::setMusicHapticsEnabled, onToggleUsbBitPerfect = controller::setUsbBitPerfectPreferred,
                                onToggleSurroundDownmix = controller::setSurroundDownmixEnabled, onSetSampleRateCapHz = controller::setSampleRateCapHz,
                                onAddBookmark = { controller.addCurrentTrackBookmark() },
                                onSeekBookmark = { ms -> controller.seekToMs(ms); activeSheet = ActivePlayerSheet.NONE },
                                onDeleteBookmark = controller::deleteTrackBookmark, onDismiss = { activeSheet = ActivePlayerSheet.NONE },
                                statsSlot = { MusicStatsForNerdsHud(controller = controller) },
                            )
                        }
                        else -> Unit
                    }
                }
            }
            if (showCreatePlaylist) {
                CreatePlaylistDialog(
                    onCreate = { prov, name, desc -> controller.createDirectPlaylist(prov, name, desc) },
                    onDismiss = { showCreatePlaylist = false },
                )
            }
        }
    }
}

@Composable
private fun LiveElasticScrubber(controller: FaserfPlaybackController, durationMs: Long, activeColor: Color, skipSegments: List<WaveformSkipSegment>) {
    val pos by controller.positionMsFlow.collectAsState()
    val ui by controller.uiState.collectAsState()
    ExpressiveWavyScrubber(pos, durationMs, ui.isPlaying, controller::seekToMs, accentColor = activeColor, isTv = false, skipSegments = skipSegments)
}

@Composable
private fun LiveKaraokeLyricsPane(controller: FaserfPlaybackController, lines: List<de.faserf.designsystem.lyrics.LyricLine>) {
    val ui by controller.uiState.collectAsState()
    val pos by controller.positionMsFlow.collectAsState()
    val ctx = LocalContext.current
    if (ui.wordByWordLines.isNotEmpty()) {
        WordByWordLyricsPanel(
            lines = ui.wordByWordLines, positionMs = pos, offsetMs = ui.lyricsOffsetMs,
            onSeekMs = controller::seekToMs, onAdjustOffsetMs = controller::adjustLyricsOffsetBy,
            onShareLine = { q -> LyricShareCardHelper.shareQuote(ctx, q, ui.track?.title.orEmpty(), ui.track?.artist.orEmpty()) },
            isTv = false,
        )
    } else {
        SweptKaraokeLyricsView(lines = lines, positionMs = controller.effectiveLyricsClockMs(pos), onSeekMs = controller::seekToMs)
    }
}

@Composable
private fun LiveMiniLyricSlot(controller: FaserfPlaybackController, lines: List<de.faserf.designsystem.lyrics.LyricLine>, onOpenLyrics: () -> Unit) {
    val pos by controller.positionMsFlow.collectAsState()
    LiveMiniLyricLine(lines, controller.effectiveLyricsClockMs(pos), onOpenLyrics)
}

@Composable
private fun LiveParityTransportSlot(
    controller: FaserfPlaybackController, ui: de.faserf.mediahub.controller.NativePlayerUiState,
    abStartMs: Long?, abEndMs: Long?, onSetAbStartMs: (Long?) -> Unit, onSetAbEndMs: (Long?) -> Unit, onSharePoster: () -> Unit,
) {
    val curPosMs by controller.positionMsFlow.collectAsState()
    if (ui.track?.source?.equals("podcast", ignoreCase = true) == true) {
        PodcastSkipTransportRow(curPosMs, ui.durationMs, de.faserf.mediahub.state.BedtimeSchedulePolicy(), controller::seekToMs)
    } else {
        ImmersivePlayerParityControlsRow(ui.lyrics, curPosMs, ui.durationMs, abStartMs, abEndMs, controller::seekToMs, onSetAbStartMs, onSetAbEndMs, onSharePoster)
    }
}

@Composable
private fun DockSheetBtn(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable(onClick = onClick).padding(8.dp)) {
        Icon(icon, label, tint = if (active) M3ExpressiveTokens.AccentPrimary else Color.White.copy(alpha = 0.80f), modifier = Modifier.size(22.dp))
        Text(label, color = if (active) M3ExpressiveTokens.AccentPrimary else Color.White.copy(alpha = 0.80f), fontSize = 11.sp)
    }
}
