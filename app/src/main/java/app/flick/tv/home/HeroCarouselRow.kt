// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import de.faserf.designsystem.dpad.rememberIsReducedMotion
import de.faserf.designsystem.tv.LocalFaserfTvGraphicsTier
import de.faserf.designsystem.tv.TvGraphicsCapabilityTier
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.Coil
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.JellyfinLibraryBadgeMapper
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.SeerrWallpaperItem
import de.faserf.tvui.preview.TvInlinePreviewHeroBackdrop
import de.faserf.tvui.preview.TvPreviewSurfaceKind

/**
 * Next-gen Cinematic Full-Bleed Editorial Hero Stage (248.dp default):
 * - Clearlogo title art (fallback bold editorial display typography)
 * - Subtle ambient Ken Burns backdrop zoom + neighbor slide Coil prefetch
 * - Unified library/plugin badge via centralized `JellyfinLibraryBadgeResolver`
 * - Single focusable TV Surface: D-Pad LEFT/RIGHT switches slides, OK opens Play/Details
 */
@Composable
fun HeroCarouselRow(
    items: List<SeerrWallpaperItem>,
    activeIndex: Int,
    direction: Int,
    enabled: Boolean,
    cardHeight: Dp = 248.dp,
    onStep: (Int) -> Unit,
    onOpenDetail: (SeerrWallpaperItem) -> Unit,
    onHeroFocusChanged: (Boolean) -> Unit = {},
    onEscapeLeft: (() -> Boolean)? = null,
    isIdle: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val safeIndex = ((activeIndex % items.size) + items.size) % items.size
    val activeItem = items[safeIndex]
    val context = LocalContext.current
    val ecoCfg by remember(context) { EcosystemConfigStore.get(context).state }.collectAsStateWithLifecycle()
    val reducedMotion = rememberIsReducedMotion()
    val tvTier = LocalFaserfTvGraphicsTier.current
    val badgeSpec = ecoCfg.jellyfinLibraryBadgeMappings
    var isFocused by remember { mutableStateOf(false) }
    val previewCoordinator = LocalTvInlinePreviewCoordinator.current ?: rememberTvInlinePreviewCoordinator(isTv = true)
    val heroTargetId = activeItem.jellyfinItemId.ifBlank { activeItem.id }
    val previewStateFlow = remember(previewCoordinator, heroTargetId) {
        previewCoordinator.state.map { st ->
            if (st.activeItemId == heroTargetId) st else de.faserf.tvui.preview.TvActivePreviewState()
        }.distinctUntilChanged()
    }
    val previewState by previewStateFlow.collectAsStateWithLifecycle(initialValue = de.faserf.tvui.preview.TvActivePreviewState())
    LaunchedEffect(isFocused, activeItem.id, activeItem.jellyfinItemId, activeItem.trailerUrl, activeItem.previewStreamUrl, ecoCfg.tvInlinePreviewEnabled) {
        val targetId = activeItem.jellyfinItemId.ifBlank { activeItem.id }
        val hasPreviewSource = activeItem.jellyfinItemId.isNotBlank() || activeItem.trailerUrl.isNotBlank() || activeItem.previewStreamUrl.isNotBlank()
        if (isFocused && ecoCfg.tvInlinePreviewEnabled && hasPreviewSource && !activeItem.source.equals("ambient", true)) {
            previewCoordinator.onItemFocused(targetId, TvPreviewSurfaceKind.HERO_BANNER) {
                resolveTvInlinePreview(
                    context = context,
                    itemId = targetId,
                    sourcePlugin = if (activeItem.jellyfinItemId.isNotBlank()) "jellyfin" else "video-hub",
                    mediaKind = activeItem.mediaType.ifBlank { "movie" },
                    trailerUrl = activeItem.trailerUrl,
                    previewStreamUrl = activeItem.previewStreamUrl,
                    maxHeight = ecoCfg.tvInlinePreviewMaxHeight,
                )
            }
        } else {
            previewCoordinator.onItemBlurred(targetId)
        }
    }

    // Zero-jank prefetch of adjacent slides into Coil memory/disk cache.
    LaunchedEffect(safeIndex, items) {
        if (items.size <= 1) return@LaunchedEffect
        val loader = Coil.imageLoader(context)
        listOf((safeIndex + 1) % items.size, (safeIndex - 1 + items.size) % items.size).distinct().forEach { idx ->
            val url = items[idx].backdropUrl
            if (url.isNotBlank()) {
                loader.enqueue(
                    ImageRequest.Builder(context)
                        .data(url)
                        .size(1280, 560)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .build(),
                )
            }
        }
    }

    val focusScale by animateFloatAsState(
        targetValue = if (isFocused) 1.012f else 1.0f,
        animationSpec = tween(180),
        label = "heroStageScale",
    )
    val allowAmbientZoom = !reducedMotion && !isIdle && isFocused && tvTier.supportsBackdropDrift
    val accent = remember(activeItem.source) { heroSourceAccent(activeItem.source) }
    val horizontalScrim = remember {
        Brush.horizontalGradient(
            0.0f to Color(0xF2060B17),
            0.46f to Color(0xC2060B17),
            0.80f to Color(0x45060B17),
            1.0f to Color(0x1F060B17),
        )
    }
    val verticalScrim = remember {
        Brush.verticalGradient(
            0.0f to Color(0x28060B17),
            0.50f to Color(0x18060B17),
            1.0f to Color(0xE8060B17),
        )
    }
    val slideSign = if (direction < 0) -1 else 1
    val shape = RoundedCornerShape(22.dp)
    val borderColor = if (isFocused) Color.White.copy(alpha = 0.94f) else Color.White.copy(alpha = 0.14f)

    Surface(
        onClick = {
            if (activeItem.source.equals("ambient", true)) {
                onStep(1)
            } else {
                val targetId = activeItem.jellyfinItemId.ifBlank { activeItem.id }
                val handoffMs = previewCoordinator.captureHandoffPositionMs(targetId)
                previewCoordinator.onOverlayOrBackground()
                if (handoffMs > 0L && activeItem.jellyfinItemId.isNotBlank()) {
                    val base = "faserf-app://cinema/play?id=${activeItem.jellyfinItemId}"
                    val link = previewCoordinator.buildContinueDeepLink(base, targetId, handoffMs)
                    (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.handleIncomingIntent(
                        android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(link)),
                    )
                } else {
                    onOpenDetail(activeItem)
                }
            }
        },
        enabled = enabled,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF070D1B), focusedContainerColor = Color(0xFF070D1B)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.0f),
        modifier = modifier
            .fillMaxWidth()
            .height(cardHeight)
            .graphicsLayer { scaleX = focusScale; scaleY = focusScale }
            .clip(shape)
            .border(BorderStroke(if (isFocused) 2.dp else 1.dp, borderColor), shape)
            .onFocusChanged { fs ->
                val focused = fs.isFocused || fs.hasFocus
                isFocused = focused
                onHeroFocusChanged(focused)
            }
            .onPreviewKeyEvent { ev ->
                if (!enabled || ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.nativeKeyEvent.keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (safeIndex == 0 && onEscapeLeft != null && onEscapeLeft()) true
                        else if (safeIndex == 0 && onEscapeLeft == null) false
                        else if (items.size > 1) { onStep(-1); true }
                        else false
                    }
                    android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                    android.view.KeyEvent.KEYCODE_CHANNEL_DOWN,
                    -> if (items.size > 1) { onStep(-1); true } else false
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
                    android.view.KeyEvent.KEYCODE_MEDIA_NEXT,
                    android.view.KeyEvent.KEYCODE_CHANNEL_UP,
                    -> if (items.size > 1) { onStep(1); true } else false
                    else -> false
                }
            },
    ) {
        Box(Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = activeItem,
                transitionSpec = {
                    (fadeIn(tween(260)) + slideInHorizontally(tween(260)) { slideSign * (it / 22) }) togetherWith
                        (fadeOut(tween(200)) + slideOutHorizontally(tween(200)) { -slideSign * (it / 22) })
                },
                contentKey = { "${it.id}:${it.backdropUrl}" },
                label = "HeroStageTransition",
                modifier = Modifier.fillMaxSize(),
            ) { current ->
                val req = remember(current.backdropUrl, context) {
                    ImageRequest.Builder(context)
                        .data(current.backdropUrl)
                        .size(1280, 560)
                        .crossfade(false)
                        .allowHardware(true)
                        .allowRgb565(true)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .build()
                }
                Box(Modifier.fillMaxSize()) {
                    TvInlinePreviewHeroBackdrop(
                        previewState = previewState,
                        itemId = current.jellyfinItemId.ifBlank { current.id },
                        reducedMotion = reducedMotion,
                        onProgress = { pos, dur, playing, buf ->
                            previewCoordinator.onPlaybackPosition(current.jellyfinItemId.ifBlank { current.id }, pos, dur, playing, buf)
                        },
                        artworkSlot = {
                            HeroKenBurnsBackdrop(request = req, contentDescription = current.title, allowAmbientZoom = allowAmbientZoom)
                        },
                        videoPlayerSlot = { st, onProg ->
                            TvPreviewPlayerBinding(st, ecoCfg.tvInlinePreviewMaxHeight, onProg, Modifier.fillMaxSize())
                        },
                    )
                    Box(
                        Modifier.fillMaxSize().drawBehind {
                            drawRect(horizontalScrim)
                            drawRect(verticalScrim)
                        },
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 28.dp, vertical = 22.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.widthIn(max = 680.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                HeroSourcePill(
                                    label = heroSourceBadgeLabel(current, badgeSpec),
                                    accent = heroSourceAccent(current.source),
                                    isAi = current.source.equals("streamhub", true) || current.source.equals("ai", true),
                                )
                                if (current.rating.isNotBlank()) {
                                    HeroChip("★ ${current.rating}", Color(0xF0F5C518), Color(0xFF070C18))
                                }
                                if (current.year.isNotBlank()) {
                                    HeroChip(current.year, Color(0x991E293B), Color.White)
                                }
                                current.genres.take(3).forEach { g ->
                                    HeroChip(g, Color(0x660F172A), Color(0xFFE2E8F0))
                                }
                            }
                            if (current.logoUrl.isNotBlank()) {
                                val logoReq = remember(current.logoUrl, context) {
                                    ImageRequest.Builder(context)
                                        .data(current.logoUrl)
                                        .size(420, 120)
                                        .allowHardware(true)
                                        .allowRgb565(true)
                                        .memoryCachePolicy(CachePolicy.ENABLED)
                                        .diskCachePolicy(CachePolicy.ENABLED)
                                        .build()
                                }
                                AsyncImage(
                                    model = logoReq,
                                    contentDescription = current.title,
                                    contentScale = ContentScale.Fit,
                                    alignment = Alignment.CenterStart,
                                    modifier = Modifier.heightIn(max = 58.dp).widthIn(max = 360.dp),
                                )
                            } else {
                                Text(
                                    text = current.title,
                                    style = MaterialTheme.typography.headlineLarge,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val bodyText = current.reason.ifBlank { current.overview }
                            if (bodyText.isNotBlank()) {
                                Text(
                                    text = bodyText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color(0xDDE2E8F0),
                                    maxLines = 2,
                                    lineHeight = 19.sp,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Spacer(Modifier.height(34.dp))
                    }
                }
            }

            // Bottom telemetry + slide indicators
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 28.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (items.size > 1) {
                    Text(
                        text = "${safeIndex + 1} / ${items.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xCCF1F5F9),
                        fontWeight = FontWeight.SemiBold,
                    )
                    CarouselDotsAndProgress(
                        count = items.size,
                        activeIndex = safeIndex,
                        highlighted = isFocused,
                        visible = true,
                        accentColor = accent,
                    )
                }
            }

            // Non-focusable visual cue bar + primary CTA
            val isLocal = activeItem.jellyfinItemId.isNotBlank() ||
                activeItem.source.equals("jellyfin", true) ||
                activeItem.source.equals("local", true)
            val primaryLabel = when {
                activeItem.source.equals("ambient", true) -> "Next"
                isLocal -> "Play · Details"
                else -> "Details"
            }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(horizontal = 28.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (items.size > 1) {
                    HeroChevronIndicator(left = true, enabled = enabled, onClick = { onStep(-1) })
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (isFocused) accent else Color(0xB80F172A))
                        .border(0.8.dp, if (isFocused) accent else Color(0x40FFFFFF), RoundedCornerShape(999.dp))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = if (isFocused) Color(0xFF070C18) else Color.White,
                        modifier = Modifier.size(17.dp),
                    )
                    Text(
                        text = primaryLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isFocused) Color(0xFF070C18) else Color.White,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
                if (items.size > 1) {
                    HeroChevronIndicator(left = false, enabled = enabled, onClick = { onStep(1) })
                }
            }
            if (isFocused) {
                Spacer(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .background(accent.copy(alpha = 0.9f)),
                )
            }
        }
    }
}
