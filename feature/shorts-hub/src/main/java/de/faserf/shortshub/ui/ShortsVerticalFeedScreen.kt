// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.ui.PlayerView
import de.faserf.pwaengine.EmergencyMediaService
import de.faserf.shorts.ShortFeedFilter
import de.faserf.shorts.ShortItem
import de.faserf.shorts.ShortPlaybackMode
import de.faserf.shorts.ShortProvider
import de.faserf.shortshub.R
import de.faserf.shortshub.ShortsHubController
import de.faserf.shortshub.ShortsHubUiState
import de.faserf.shortshub.ShortsMediaSessionBridge
import de.faserf.shortshub.ShortsPlayerPool
import de.faserf.wellbeing.WellbeingGateDecision
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Fullscreen 9:16 VerticalPager feed with 3-slot ExoPlayer pre-buffering, gestures & dopamine dimming. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ShortsVerticalFeedScreen(
    controller: ShortsHubController,
    state: ShortsHubUiState,
    isOverlayBlocking: Boolean = false,
    onOpenInMedia: ((String) -> Unit)?,
    onOpenInMusic: ((String, String, String) -> Unit)?,
    onRequestProviderLogin: (de.faserf.shorts.ShortProvider) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = state.activeIndex.coerceIn(0, (state.feed.size - 1).coerceAtLeast(0)), pageCount = { state.feed.size.coerceAtLeast(1) })
    val gateAllowed = state.gateDecision is WellbeingGateDecision.Allowed
    val saturation = (state.gateDecision as? WellbeingGateDecision.Allowed)?.dopamineSaturation ?: 1f

    var cleanMode by remember { mutableStateOf(false) }
    var isPaused by remember { mutableStateOf(false) }
    var isLifecycleResumed by remember { mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    var speed2x by remember { mutableStateOf(false) }
    var showHeart by remember { mutableStateOf(false) }
    var lastPageMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var lastPageIndex by remember { mutableIntStateOf(pagerState.currentPage) }
    var lastHandledDeepLinkNonce by remember { mutableIntStateOf(state.deepLinkNonce) }
    var activeWebView by remember { mutableStateOf<WebView?>(null) }

    val latestState by androidx.compose.runtime.rememberUpdatedState(state)
    val latestSpeed2x by androidx.compose.runtime.rememberUpdatedState(speed2x)
    val latestResumed by androidx.compose.runtime.rememberUpdatedState(isLifecycleResumed)
    val mediaSessionRef = remember { arrayOfNulls<ShortsMediaSessionBridge>(1) }
    val playerPool = remember(context) {
        ShortsPlayerPool(context) { isPlaying, isBuffering, posMs, durMs ->
            mediaSessionRef[0]?.updatePlaybackState(
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                positionMs = posMs,
                speed = if (latestSpeed2x) 2.0f else 1.0f,
                isStopped = !latestResumed && !isPlaying,
            )
            if (durMs > 0L) {
                latestState.feed.getOrNull(pagerState.currentPage)?.let { cur ->
                    mediaSessionRef[0]?.updateMetadata(cur.title, cur.creatorName, cur.thumbnailUrl, durMs)
                }
            }
        }
    }
    val mediaSessionBridge = remember(context, playerPool) {
        ShortsMediaSessionBridge(
            context = context,
            onPlay = {
                isPaused = false
                if (isLifecycleResumed && gateAllowed && !isOverlayBlocking) playerPool.setPlaying(true)
            },
            onPause = {
                isPaused = true
                playerPool.pauseAll()
                activeWebView?.onPause()
            },
            onStop = {
                isPaused = true
                playerPool.pauseAll()
                activeWebView?.onPause()
            },
            onSeekTo = { pos -> playerPool.seekTo(pos) },
            onSkipToNext = {
                scope.launch {
                    if (pagerState.currentPage < pagerState.pageCount - 1) pagerState.animateScrollToPage(pagerState.currentPage + 1)
                }
            },
            onSkipToPrevious = {
                scope.launch {
                    if (pagerState.currentPage > 0) pagerState.animateScrollToPage(pagerState.currentPage - 1)
                }
            },
        ).also { mediaSessionRef[0] = it }
    }

    val shouldPlay = isLifecycleResumed && gateAllowed && !isPaused && !isOverlayBlocking && !state.isResolvingDeepLink

    DisposableEffect(lifecycleOwner, playerPool, mediaSessionBridge) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isLifecycleResumed = true
                    activeWebView?.onResume()
                    mediaSessionBridge.setActive(true)
                }
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP,
                Lifecycle.Event.ON_DESTROY,
                -> {
                    isLifecycleResumed = false
                    playerPool.pauseAll()
                    activeWebView?.onPause()
                    mediaSessionBridge.updatePlaybackState(
                        isPlaying = false,
                        isBuffering = false,
                        positionMs = playerPool.currentPositionMs(),
                        isStopped = event != Lifecycle.Event.ON_PAUSE,
                    )
                    if (event == Lifecycle.Event.ON_STOP || event == Lifecycle.Event.ON_DESTROY) {
                        mediaSessionBridge.setActive(false)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(controller, playerPool, mediaSessionBridge) {
        controller.registerActivePauseCallback {
            isPaused = true
            playerPool.pauseAll()
            activeWebView?.onPause()
            mediaSessionBridge.setActive(false)
        }
        onDispose {
            controller.registerActivePauseCallback(null)
            mediaSessionRef[0] = null
            playerPool.pauseAll()
            activeWebView?.let { wv ->
                runCatching {
                    wv.onPause()
                    wv.stopLoading()
                    wv.loadUrl("about:blank")
                }
            }
            mediaSessionBridge.release()
            playerPool.release()
        }
    }

    LaunchedEffect(state.deepLinkNonce, state.feed.firstOrNull()?.itemKey) {
        if (state.deepLinkNonce != lastHandledDeepLinkNonce && state.feed.isNotEmpty()) {
            val targetIdx = state.activeIndex.coerceIn(0, state.feed.lastIndex)
            pagerState.scrollToPage(targetIdx)
            lastHandledDeepLinkNonce = state.deepLinkNonce
            lastPageMs = System.currentTimeMillis()
        }
    }

    LaunchedEffect(pagerState.currentPage, state.feed, shouldPlay, state.policy.disableAutoLoop, state.settings.mutedByDefault) {
        if (state.feed.isNotEmpty()) {
            val pageChanged = pagerState.currentPage != lastPageIndex
            if (pageChanged) {
                lastPageIndex = pagerState.currentPage
                isPaused = false
                speed2x = false
                playerPool.setSpeed(1.0f)
            }
            val playNow = isLifecycleResumed && gateAllowed && !isPaused && !isOverlayBlocking && !state.isResolvingDeepLink
            val elapsed = (System.currentTimeMillis() - lastPageMs).coerceAtLeast(0L)
            if (state.deepLinkNonce == lastHandledDeepLinkNonce && !state.isResolvingDeepLink && pagerState.currentPage != state.activeIndex) {
                controller.onPageChanged(pagerState.currentPage, elapsed)
                lastPageMs = System.currentTimeMillis()
            }
            state.feed.getOrNull(pagerState.currentPage)?.let { cur ->
                mediaSessionBridge.updateMetadata(
                    title = cur.title,
                    creator = cur.creatorName,
                    artworkUri = cur.thumbnailUrl,
                    durationMs = cur.durationSec * 1000L,
                )
            }
            playerPool.prepareWindow(
                items = state.feed,
                currentIndex = pagerState.currentPage,
                autoLoop = !state.policy.disableAutoLoop,
                playCurrent = playNow,
                muted = state.settings.mutedByDefault,
                onRewatch = { item -> controller.recordSignal(de.faserf.shorts.ShortEngagementEvent(item = item, rewatchCount = 1)) },
            )
        }
    }

    LaunchedEffect(shouldPlay) {
        playerPool.setPlaying(shouldPlay)
        if (!shouldPlay) activeWebView?.onPause() else activeWebView?.onResume()
    }
    LaunchedEffect(speed2x) { playerPool.setSpeed(if (speed2x) 2.0f else 1.0f) }
    LaunchedEffect(showHeart) { if (showHeart) { delay(650L); showHeart = false } }

    LaunchedEffect(shouldPlay) {
        while (shouldPlay) {
            delay(1000L)
            controller.onWatchTick(1L)
        }
    }

    val grayscalePaint = remember(saturation) {
        if (saturation >= 0.99f) null else Paint().apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(saturation) })
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (state.feed.isEmpty()) {
            Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.isLoadingFeed) CircularProgressIndicator(color = Color.White, modifier = Modifier.size(32.dp))
                Text(if (state.isLoadingFeed) "Loading Shorts…" else "No shorts available", color = Color.White, style = MaterialTheme.typography.titleMedium)
            }
        } else {
            VerticalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                val item = state.feed[page]
                BoxWithConstraints(
                    modifier = Modifier.fillMaxSize().background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                val isWide = maxWidth > maxHeight * 0.8f
                Box(
                    modifier = (if (isWide) Modifier.fillMaxHeight().aspectRatio(9f / 16f) else Modifier.fillMaxSize())
                        .semantics {
                            customActions = listOf(
                                CustomAccessibilityAction(if (isPaused) "Play" else "Pause") {
                                    isPaused = !playerPool.togglePlayPause()
                                    true
                                },
                                CustomAccessibilityAction("Like") {
                                    controller.toggleLike(item)
                                    showHeart = true
                                    true
                                },
                            )
                        }
                        .pointerInput(item.itemKey) {
                            detectTapGestures(
                                onTap = { isPaused = !playerPool.togglePlayPause() },
                                onDoubleTap = {
                                    controller.toggleLike(item)
                                    showHeart = true
                                },
                                onLongPress = { speed2x = !speed2x },
                            )
                        },
                ) {
                    ShortMediaSurface(
                        item = item,
                        playerPool = playerPool,
                        pageIndex = page,
                        grayscalePaint = grayscalePaint,
                        onLoginClick = { onRequestProviderLogin(item.provider) },
                        onWebViewBound = { wv -> if (page == pagerState.currentPage) activeWebView = wv },
                        onWebViewReleased = { wv -> if (activeWebView === wv) activeWebView = null },
                    )

                    if (!cleanMode) {
                        Box(modifier = Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1.0f to Color.Black.copy(alpha = 0.78f))))
                        Column(
                            modifier = Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 16.dp, end = 84.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(item.provider.displayName.uppercase(), color = Color(0xFFF43F5E), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                if (item.creatorName.isNotBlank()) {
                                    Text("@${item.creatorName}", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Text(item.title, color = Color.White, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (item.audioTrackTitle.isNotBlank()) {
                                Text("♪ ${item.audioTrackTitle}", color = Color.White.copy(alpha = 0.78f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }

                        ShortsActionRail(
                            item = item,
                            isLiked = item.itemKey in state.likedIds,
                            isDisliked = item.itemKey in state.dislikedIds,
                            isSaved = item.itemKey in state.savedIds,
                            hideCounts = state.policy.hideLikeAndViewCounts,
                            hideComments = state.policy.hideComments,
                            onLike = { controller.toggleLike(item) },
                            onDislike = { controller.toggleDislike(item) },
                            onComments = { controller.loadComments(item) },
                            onSave = { controller.toggleSave(item) },
                            onShare = {
                                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, item.canonicalUrl)
                                context.startActivity(Intent.createChooser(send, "Share Short"))
                            },
                            onOpenInMedia = onOpenInMedia?.let { fn -> { fn(item.externalId) } },
                            onOpenInMusic = onOpenInMusic?.let { fn -> { fn(item.externalId, item.title, item.streamUrl) } },
                            onLessLikeThis = { controller.markLessLikeThis(item) },
                            onBlockCreator = { controller.blockCreator(item) },
                            onBlockTopic = { tag -> controller.blockTopic(item, tag) },
                            modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 10.dp, bottom = 24.dp),
                        )
                    }
                }
                }
            }
        }

        // Top provider filter bar + subtle Wellbeing remaining indicator.
        Row(
            modifier = Modifier.fillMaxWidth().statusBarsPadding().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ShortFeedFilter.entries.forEach { f ->
                val labelRes = when (f) {
                    ShortFeedFilter.MIX -> R.string.shorts_filter_mix
                    ShortFeedFilter.YOUTUBE -> R.string.shorts_filter_youtube
                    ShortFeedFilter.INSTAGRAM -> R.string.shorts_filter_instagram
                    ShortFeedFilter.TIKTOK -> R.string.shorts_filter_tiktok
                }
                FilterChip(selected = state.filter == f, onClick = { controller.setFilter(f) }, label = { Text(stringResource(labelRes)) })
            }
            (state.gateDecision as? WellbeingGateDecision.Allowed)?.remainingDailySec?.let { rem ->
                Text(
                    text = "${rem / 60}m left",
                    color = Color.White,
                    fontSize = 11.sp,
                    modifier = Modifier.background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(12.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            if (speed2x) {
                Text("2×", color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.Bold, modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 4.dp))
            }
            val activeItem = state.feed.getOrNull(pagerState.currentPage)
            val showEmergencyPill = state.suggestEmergencyPwa || activeItem?.playbackMode == ShortPlaybackMode.EMBEDDED_WEBVIEW || activeItem?.playbackMode == ShortPlaybackMode.AUTH_REQUIRED
            if (showEmergencyPill) {
                val pwaSvc = when (activeItem?.provider) {
                    ShortProvider.INSTAGRAM -> EmergencyMediaService.INSTAGRAM_REELS
                    ShortProvider.TIKTOK -> EmergencyMediaService.TIKTOK_FEED
                    ShortProvider.YOUTUBE, null -> EmergencyMediaService.YOUTUBE_SHORTS
                }
                FilterChip(selected = false, onClick = { controller.openEmergencyPwa(pwaSvc) }, label = { Text(stringResource(R.string.shorts_emergency_web)) })
            }
        }

        AnimatedVisibility(visible = showHeart, enter = scaleIn() + fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.Center)) {
            Icon(Icons.Rounded.Favorite, contentDescription = null, tint = Color(0xFFF43F5E), modifier = Modifier.size(92.dp))
        }
        AnimatedVisibility(visible = isPaused && !showHeart, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.Center)) {
            Icon(Icons.Rounded.Pause, contentDescription = null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(64.dp))
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ShortMediaSurface(
    item: ShortItem,
    playerPool: ShortsPlayerPool,
    pageIndex: Int,
    grayscalePaint: Paint?,
    onLoginClick: () -> Unit,
    onWebViewBound: (WebView) -> Unit = {},
    onWebViewReleased: (WebView) -> Unit = {},
) {
    when {
        item.playbackMode == ShortPlaybackMode.AUTH_REQUIRED -> {
            Column(
                modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("${item.provider.displayName} requires sign-in", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleMedium)
                Text(item.statusReason.ifBlank { "No anti-bot bypass is performed." }, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                Button(onClick = onLoginClick) { Text(stringResource(R.string.shorts_sign_in)) }
            }
        }
        item.playbackMode == ShortPlaybackMode.EMBEDDED_WEBVIEW && item.webFallbackUrl.isNotBlank() -> {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mediaPlaybackRequiresUserGesture = false
                        webViewClient = WebViewClient()
                        onWebViewBound(this)
                        loadUrl(item.webFallbackUrl)
                    }
                },
                onRelease = {
                    it.onPause()
                    it.stopLoading()
                    it.loadUrl("about:blank")
                    it.destroy()
                    onWebViewReleased(it)
                },
            )
        }
        else -> {
            val player = playerPool.playerForPage(pageIndex)
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        this.player = player
                        if (grayscalePaint != null) setLayerType(android.view.View.LAYER_TYPE_HARDWARE, grayscalePaint)
                    }
                },
                update = { view ->
                    if (view.player !== player) view.player = player
                    view.setLayerType(
                        if (grayscalePaint != null) android.view.View.LAYER_TYPE_HARDWARE else android.view.View.LAYER_TYPE_NONE,
                        grayscalePaint,
                    )
                },
            )
        }
    }
}
