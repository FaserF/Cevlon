// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import de.faserf.designsystem.dpad.faserfFocus
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.flick.tv.media.ResolvedMediaArtwork
import app.flick.tv.media.SmartMediaArtworkImage
import app.flick.tv.media.UnifiedMediaActions
import app.flick.tv.media.accentColorOrDefault
import app.flick.tv.media.rememberSmartMediaArtwork
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SeerrWallpaperItem
import de.faserf.designsystem.media.FaserfHeroNowPlayingCard
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.NowPlayingSource
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.wallpaperstyle.MediaSessionRetentionPolicy
import kotlinx.coroutines.delay

/**
 * Android TV **Split Hero Stage**:
 * - When no media is active, [HeroCarouselRow] occupies 100% width unchanged.
 * - When media is active/paused/retained, [FaserfHeroNowPlayingCard] smoothly slides in on the
 *   left (`34%` width) and [HeroCarouselRow] gracefully resizes on the right (`66%` width),
 *   keeping a single integrated stage with zero vertical layout shift or duplicate bars.
 */
@Composable
internal fun TvSplitHeroStage(
    items: List<SeerrWallpaperItem>,
    activeIndex: Int,
    direction: Int,
    enabled: Boolean,
    cardHeight: Dp,
    envelope: NowPlayingEnvelope,
    mediaActions: UnifiedMediaActions?,
    onStep: (Int) -> Unit,
    onOpenDetail: (SeerrWallpaperItem) -> Unit,
    onHeroFocusChanged: (Boolean) -> Unit,
    heroModifier: Modifier = Modifier,
    mediaCardPlayFocusModifier: Modifier = Modifier,
    onMediaCardFocusChanged: (Boolean) -> Unit = {},
    onMediaVerticalZoneChanged: (canMoveUpInside: Boolean, canMoveDownInside: Boolean) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val showMedia = envelope.isActive && mediaActions != null
    val context = LocalContext.current
    val ecoCfg by remember(context) { EcosystemConfigStore.get(context).state }.collectAsStateWithLifecycle()
    val systemMedia by LauncherNotificationListenerService.media.collectAsStateWithLifecycle()
    val resolvedArtwork = rememberSmartMediaArtwork(envelope, ecoCfg, systemMedia.artworkBitmap)
    val fallbackAccent = remember(envelope.source, envelope.packageName) { mediaAccentColor(envelope) }
    val accent = remember(resolvedArtwork.accentArgb, fallbackAccent) { resolvedArtwork.accentColorOrDefault(fallbackAccent) }
    val tvTier = de.faserf.designsystem.tv.LocalFaserfTvGraphicsTier.current
    val allowCardBlur = tvTier.supportsRenderEffectBlur && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
    val mediaPlayRequester = remember { FocusRequester() }
    val heroCardRequester = remember { FocusRequester() }
    LaunchedEffect(showMedia) {
        if (!showMedia) onMediaVerticalZoneChanged(false, false)
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(if (showMedia) 14.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedVisibility(
            visible = showMedia,
            enter = fadeIn(tween(220)) + expandHorizontally(tween(260)),
            exit = fadeOut(tween(180)) + shrinkHorizontally(tween(220)),
            modifier = if (showMedia) Modifier.weight(0.36f) else Modifier,
        ) {
            if (mediaActions != null) {
                val livePosMs = rememberLivePlaybackPositionMs(envelope)
                Box(modifier = Modifier.fillMaxWidth()) {
                    FaserfHeroNowPlayingCard(
                        envelope = envelope,
                        onOpenPlayer = mediaActions.onOpenPlayer,
                        onTogglePlayPause = mediaActions.onTogglePlayPause,
                        onSkipPrevious = mediaActions.onSkipPrevious,
                        onSkipNext = mediaActions.onSkipNext,
                        onDismiss = mediaActions.onDismiss,
                        onSeekDelta = mediaActions.onSeekDelta,
                        onCycleSpeed = mediaActions.onCycleSpeed,
                        onOpenHandoff = mediaActions.onOpenHandoff,
                        onSwitchAudioVideo = mediaActions.onSwitchAudioVideo,
                        cardHeight = cardHeight,
                        compact = false,
                        accentColor = accent,
                        livePositionMs = livePosMs,
                        backdropSlot = heroCardBackdropSlot(resolvedArtwork, allowCardBlur),
                        artworkSlot = heroCardArtworkSlot(resolvedArtwork, envelope.title),
                        playFocusModifier = mediaCardPlayFocusModifier.focusRequester(mediaPlayRequester),
                        rightEscapeFocusRequester = heroCardRequester,
                        onCardFocusChanged = onMediaCardFocusChanged,
                        onVerticalZoneChanged = onMediaVerticalZoneChanged,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (envelope.source == NowPlayingSource.REMOTE_DEVICE && envelope.targetDeviceId.isNotBlank()) {
                        Surface(
                            onClick = mediaActions.onOpenPlayer,
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.90f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(10.dp)
                                .faserfFocus(RoundedCornerShape(999.dp)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CastConnected,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = stringResource(R.string.handoff_continue_on_tv),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
        HeroCarouselRow(
            items = items,
            activeIndex = activeIndex,
            direction = direction,
            enabled = enabled,
            cardHeight = cardHeight,
            onStep = onStep,
            onOpenDetail = onOpenDetail,
            onHeroFocusChanged = onHeroFocusChanged,
            onEscapeLeft = if (showMedia) { { runCatching { mediaPlayRequester.requestFocus() }.isSuccess } } else null,
            modifier = Modifier.weight(if (showMedia) 0.64f else 1f).focusRequester(heroCardRequester).then(heroModifier),
        )
    }
}

/**
 * Compact lead card rendered inside the `continue_watching` row **only** when the Hero Carousel
 * is hidden or empty, preserving the strict single-surface rule.
 */
@Composable
internal fun TvInlineContinueMediaCard(
    envelope: NowPlayingEnvelope,
    mediaActions: UnifiedMediaActions,
    cardWidth: Dp,
    cardHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val ecoCfg by remember(context) { EcosystemConfigStore.get(context).state }.collectAsStateWithLifecycle()
    val systemMedia by LauncherNotificationListenerService.media.collectAsStateWithLifecycle()
    val resolvedArtwork = rememberSmartMediaArtwork(envelope, ecoCfg, systemMedia.artworkBitmap)
    val livePosMs = rememberLivePlaybackPositionMs(envelope)
    val fallbackAccent = remember(envelope.source, envelope.packageName) { mediaAccentColor(envelope) }
    val accent = remember(resolvedArtwork.accentArgb, fallbackAccent) { resolvedArtwork.accentColorOrDefault(fallbackAccent) }
    val tvTier = de.faserf.designsystem.tv.LocalFaserfTvGraphicsTier.current
    val allowCardBlur = tvTier.supportsRenderEffectBlur && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
    FaserfHeroNowPlayingCard(
        envelope = envelope,
        onOpenPlayer = mediaActions.onOpenPlayer,
        onTogglePlayPause = mediaActions.onTogglePlayPause,
        onSkipPrevious = mediaActions.onSkipPrevious,
        onSkipNext = mediaActions.onSkipNext,
        onDismiss = mediaActions.onDismiss,
        onSeekDelta = mediaActions.onSeekDelta,
        onCycleSpeed = mediaActions.onCycleSpeed,
        onOpenHandoff = mediaActions.onOpenHandoff,
        onSwitchAudioVideo = mediaActions.onSwitchAudioVideo,
        cardHeight = cardHeight,
        compact = true,
        accentColor = accent,
        livePositionMs = livePosMs,
        backdropSlot = heroCardBackdropSlot(resolvedArtwork, allowCardBlur),
        artworkSlot = heroCardArtworkSlot(resolvedArtwork, envelope.title),
        playFocusModifier = modifier,
        modifier = Modifier.width((cardWidth * 1.32f).coerceAtLeast(228.dp)),
    )
}

@Composable
private fun rememberLivePlaybackPositionMs(envelope: NowPlayingEnvelope): Long {
    var livePosMs by remember(envelope.sessionFingerprint, envelope.positionMs, envelope.isPlaying) {
        mutableLongStateOf(envelope.positionMs)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, envelope.sessionFingerprint, envelope.positionMs, envelope.isPlaying, envelope.durationMs) {
        val startWall = System.currentTimeMillis()
        livePosMs = envelope.positionMs
        if (!envelope.isPlaying || envelope.durationMs <= 0L) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (livePosMs < envelope.durationMs) {
                delay(1_000L)
                livePosMs = MediaSessionRetentionPolicy.computeEffectiveProgressMs(
                    basePosMs = envelope.positionMs,
                    durationMs = envelope.durationMs,
                    isPlaying = true,
                    elapsedMs = System.currentTimeMillis() - startWall,
                )
            }
        }
    }
    return livePosMs
}

private fun heroCardBackdropSlot(artwork: ResolvedMediaArtwork, allowBlur: Boolean = true): (@Composable () -> Unit)? {
    if (!artwork.hasArtwork) return null
    return {
        SmartMediaArtworkImage(
            artwork = artwork,
            contentDescription = null,
            alpha = 0.72f,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = 0.72f }
                .let { if (allowBlur) it.blur(10.dp) else it },
        )
    }
}

private fun heroCardArtworkSlot(artwork: ResolvedMediaArtwork, title: String): (@Composable () -> Unit)? {
    if (!artwork.hasArtwork) return null
    return {
        SmartMediaArtworkImage(
            artwork = artwork,
            contentDescription = title,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

private fun mediaAccentColor(envelope: NowPlayingEnvelope): Color = when {
    envelope.packageName.contains("spotify", ignoreCase = true) -> M3ExpressiveTokens.AccentPositive
    envelope.source == NowPlayingSource.CINEMA -> Color(0xFFA78BFA)
    envelope.source == NowPlayingSource.VIDEO -> Color(0xFF7DD3FC)
    else -> M3ExpressiveTokens.AccentPrimary
}
