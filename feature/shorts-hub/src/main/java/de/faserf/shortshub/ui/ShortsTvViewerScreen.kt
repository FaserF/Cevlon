// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub.ui

import de.faserf.shortshub.R
import androidx.compose.ui.res.stringResource
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.PlayerView
import de.faserf.pwaengine.EmergencyMediaService
import de.faserf.shorts.ShortFeedFilter
import de.faserf.shorts.ShortProvider
import de.faserf.shortshub.ShortsHubController
import de.faserf.shortshub.ShortsHubUiState
import de.faserf.shortshub.ShortsPlayerPool

/**
 * Full-screen Android TV D-Pad Shorts / Reels / TikTok viewer.
 * DPAD_UP / DPAD_DOWN navigates shorts; DPAD_CENTER / MEDIA_PLAY_PAUSE toggles playback;
 * all action rail buttons are D-Pad focusable with clear focus borders.
 */
@Composable
fun ShortsTvViewerScreen(
    controller: ShortsHubController,
    state: ShortsHubUiState,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val playerPool = remember(context) { ShortsPlayerPool(context) }
    val viewerFocusRequester = remember { FocusRequester() }
    var isPaused by remember { mutableStateOf(false) }
    var isLifecycleResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    var muted by remember { mutableStateOf(state.settings.mutedByDefault) }
    var lastSwitchMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val currentIndex = state.activeIndex.coerceIn(0, (state.feed.size - 1).coerceAtLeast(0))
    val currentItem = state.feed.getOrNull(currentIndex)

    fun moveRelative(delta: Int) {
        if (state.feed.isEmpty()) return
        val next = (currentIndex + delta).coerceIn(0, state.feed.lastIndex)
        if (next != currentIndex) {
            val now = System.currentTimeMillis()
            controller.onPageChanged(next, (now - lastSwitchMs).coerceAtLeast(0L))
            lastSwitchMs = now
            isPaused = false
        }
    }

    fun emergencyServiceFor(provider: ShortProvider?): EmergencyMediaService = when (provider) {
        ShortProvider.INSTAGRAM -> EmergencyMediaService.INSTAGRAM_REELS
        ShortProvider.TIKTOK -> EmergencyMediaService.TIKTOK_FEED
        ShortProvider.YOUTUBE, null -> EmergencyMediaService.YOUTUBE_SHORTS
    }

    DisposableEffect(controller, playerPool) {
        controller.registerActivePauseCallback {
            isPaused = true
            playerPool.pauseAll()
        }
        onDispose {
            controller.registerActivePauseCallback(null)
            playerPool.release()
        }
    }

    DisposableEffect(lifecycleOwner, playerPool) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isLifecycleResumed = true
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP,
                Lifecycle.Event.ON_DESTROY,
                -> {
                    isLifecycleResumed = false
                    playerPool.pauseAll()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        if (state.feed.isEmpty()) controller.loadFeed(reset = false)
        runCatching { viewerFocusRequester.requestFocus() }
    }

    LaunchedEffect(currentIndex, state.feed, isPaused, isLifecycleResumed, muted) {
        if (state.feed.isNotEmpty()) {
            playerPool.prepareWindow(
                items = state.feed,
                currentIndex = currentIndex,
                autoLoop = !state.policy.disableAutoLoop,
                playCurrent = !isPaused && isLifecycleResumed,
                muted = muted,
                onRewatch = { item ->
                    controller.recordSignal(de.faserf.shorts.ShortEngagementEvent(item = item, rewatchCount = 1))
                },
            )
        }
    }

    var railFocused by remember { mutableStateOf(false) }
    var filterFocused by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.horizontalGradient(listOf(Color(0xFF070B14), Color(0xFF101828), Color(0xFF070B14))))
            .focusRequester(viewerFocusRequester)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                        moveRelative(-1)
                        true
                    }
                    KeyEvent.KEYCODE_MEDIA_NEXT -> {
                        moveRelative(1)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (railFocused || filterFocused) false else { moveRelative(-1); true }
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (railFocused || filterFocused) false else { moveRelative(1); true }
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (railFocused || filterFocused) false else if (!isLifecycleResumed || ev.nativeKeyEvent.repeatCount > 0) true else { isPaused = !playerPool.togglePlayPause(); true }
                    }
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> {
                        if (!isLifecycleResumed || ev.nativeKeyEvent.repeatCount > 0) true else { isPaused = !playerPool.togglePlayPause(); true }
                    }
                    KeyEvent.KEYCODE_BACK -> {
                        onBack()
                        true
                    }
                    else -> false
                }
            },
    ) {
        // Centered 9:16 video stage
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxHeight()
                .aspectRatio(9f / 16f)
                .clip(RoundedCornerShape(18.dp))
                .background(Color.Black),
        ) {
            if (currentItem == null) {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        if (state.isLoadingFeed) "Loading Shorts…" else "No shorts available",
                        color = Color.White,
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Try Emergency Web PWA on the right.",
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 13.sp,
                    )
                }
            } else {
                val player = playerPool.playerForPage(currentIndex)
                if (currentItem.isPlayableNatively && player != null) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx -> PlayerView(ctx).apply { useController = false; this.player = player } },
                        update = { view -> if (view.player !== player) view.player = player },
                    )
                } else {
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(currentItem.provider.displayName, color = Color(0xFFF43F5E), fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Text(currentItem.statusReason.ifBlank { "Resolving stream or use Web PWA" }, color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
                    }
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                        .padding(16.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "${currentItem.provider.displayName.uppercase()} · @${currentItem.creatorName.ifBlank { "creator" }}",
                            color = Color(0xFFF43F5E),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        Text(
                            text = currentItem.title,
                            color = Color.White,
                            fontSize = 15.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // Left-side compact filter badge
        Column(
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.shorts_tv_title), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.shorts_tv_controls_hint), color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.onFocusChanged { filterFocused = it.hasFocus },
            ) {
                ShortFeedFilter.entries.forEach { f ->
                    val active = state.filter == f
                    var pillFocused by remember { mutableStateOf(false) }
                    Text(
                        text = f.name,
                        color = if (active) Color(0xFF070B14) else Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .onFocusChanged { pillFocused = it.isFocused }
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                when {
                                    active -> Color(0xFFF43F5E)
                                    pillFocused -> Color(0xFF38BDF8).copy(alpha = 0.30f)
                                    else -> Color.White.copy(alpha = 0.14f)
                                },
                            )
                            .border(
                                width = if (pillFocused) 2.dp else 0.dp,
                                color = if (pillFocused) Color(0xFF38BDF8) else Color.Transparent,
                                shape = RoundedCornerShape(999.dp),
                            )
                            .clickable { controller.setFilter(f) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }

        // Right-side D-Pad focusable action rail
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 28.dp)
                .width(64.dp)
                .onFocusChanged { railFocused = it.hasFocus },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TvRailButton(Icons.Rounded.KeyboardArrowUp, "Previous") { moveRelative(-1) }
            TvRailButton(if (isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, if (isPaused) "Play" else "Pause") {
                isPaused = !playerPool.togglePlayPause()
            }
            TvRailButton(Icons.Rounded.KeyboardArrowDown, "Next") { moveRelative(1) }
            TvRailButton(
                Icons.Rounded.ThumbUp,
                "Like",
                tint = if (currentItem?.itemKey in state.likedIds) Color(0xFFF43F5E) else Color.White,
            ) { currentItem?.let(controller::toggleLike) }
            TvRailButton(
                if (currentItem?.itemKey in state.savedIds) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                "Save",
                tint = if (currentItem?.itemKey in state.savedIds) Color(0xFF38BDF8) else Color.White,
            ) { currentItem?.let(controller::toggleSave) }
            TvRailButton(if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp, if (muted) "Unmute" else "Mute") {
                muted = !muted
                playerPool.setMuted(muted)
            }
            TvRailButton(Icons.Rounded.OpenInBrowser, "Emergency Web PWA", tint = Color(0xFF38BDF8)) {
                controller.openEmergencyPwa(emergencyServiceFor(currentItem?.provider))
            }
            TvRailButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { onBack() }
        }
    }
}

@Composable
private fun TvRailButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color = Color.White,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(48.dp)
            .onFocusChanged { focused = it.isFocused }
            .clip(CircleShape)
            .background(if (focused) Color(0xFF38BDF8).copy(alpha = 0.30f) else Color.White.copy(alpha = 0.12f))
            .border(
                width = if (focused) 2.dp else 0.dp,
                color = if (focused) Color(0xFF38BDF8) else Color.Transparent,
                shape = CircleShape,
            ),
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint)
    }
}
