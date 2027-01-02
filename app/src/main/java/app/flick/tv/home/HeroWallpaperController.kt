// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.JellyfinRecItem
import de.faserf.common.SeerrWallpaperEngine
import de.faserf.common.SeerrWallpaperItem
import de.faserf.common.WallpaperSourceMode
import de.faserf.common.recManualScrollPauseSec
import kotlinx.coroutines.delay

/**
 * Shared state controller coordinating hero wallpaper recommendation loading, auto-rotation,
 * manual L/R stepping, and TV/Phone host UI overlays without bloating shell composables.
 */
@Stable
class HeroWallpaperController(
    val browse: HeroWallpaperBrowseState,
    private val pauseSecProvider: () -> Int,
) {
    var items by mutableStateOf<List<SeerrWallpaperItem>>(SeerrWallpaperEngine.peekCached())
    var isColdLoading by mutableStateOf(items.isEmpty())
    var isFocusedContinue by mutableStateOf(false)
    var isHeroHighlighted by mutableStateOf(false)
    var sourceActive by mutableStateOf(false)
    val focusRequester = FocusRequester()

    val count: Int get() = if (sourceActive) items.size else 0
    val activeItem: SeerrWallpaperItem? get() = if (sourceActive && items.isNotEmpty()) items[browse.index % items.size] else null
    val canFocusTvHero: Boolean get() = activeItem != null && !isFocusedContinue && items.isNotEmpty()
    fun step(delta: Int) = browse.step(delta, items.size, pauseSecProvider())

    @Composable
    fun TvHost(
        visible: Boolean,
        onUserActivity: () -> Unit,
        onMoveUp: (() -> Unit)? = null,
        onMoveDown: (() -> Unit)? = null,
        onOpenDetail: (SeerrWallpaperItem) -> Unit,
    ) {
        val current = activeItem ?: return
        if (!visible || isFocusedContinue || items.isEmpty()) return
        TvHeroBrowseZone(
            item = current,
            count = items.size,
            activeIndex = browse.index,
            lastStepAtMs = browse.lastStepAtMs,
            visible = true,
            onStep = ::step,
            onOpenDetail = onOpenDetail,
            onHeroFocusChanged = { focused ->
                isHeroHighlighted = focused
                if (focused) onUserActivity()
            },
            focusRequester = focusRequester,
            onMoveUp = onMoveUp,
            onMoveDown = onMoveDown,
            modifier = Modifier.padding(start = 42.dp, top = 74.dp).width(560.dp).height(104.dp),
        )
    }

    @Composable
    fun PhoneHeader(
        enabled: Boolean,
        headerContent: @Composable () -> Unit,
    ) {
        var steppedRecently by remember { mutableStateOf(false) }
        LaunchedEffect(browse.lastStepAtMs) {
            if (browse.lastStepAtMs > 0L) { steppedRecently = true; delay(3_000L); steppedRecently = false }
        }
        Column(
            modifier = Modifier.heroWallpaperHorizontalSwipe(enabled && count > 1) { step(it) },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            headerContent()
            HeroWallpaperIndicator(
                count = count,
                activeIndex = browse.index,
                highlighted = steppedRecently,
                visible = enabled && count > 1 && steppedRecently,
                onStep = ::step,
                modifier = Modifier.padding(start = 10.dp),
            )
        }
    }
}

@Composable
fun rememberHeroWallpaperController(
    ecoCfg: FaserfRuntimeConfig,
    sourceMode: WallpaperSourceMode,
    intervalSeconds: Int,
    onFallbackAdvance: () -> Unit,
    currentFallbackUrl: String = "",
    currentFallbackTitle: String = "",
    currentFallbackCredit: String = "",
    jellyfinRecs: List<JellyfinRecItem> = emptyList(),
    isIdle: Boolean = false,
    isOverlayOpen: Boolean = false,
): HeroWallpaperController {
    val browse = rememberHeroWallpaperBrowseState()
    val controller = remember(browse) { HeroWallpaperController(browse) { ecoCfg.recManualScrollPauseSec.coerceAtLeast(20) } }
    val recAvailable = ecoCfg.seerrConnected || (ecoCfg.jellyfinUrl.isNotBlank() && ecoCfg.jellyfinApiKey.isNotBlank())
    val isSingleStatic = sourceMode == WallpaperSourceMode.Local || sourceMode == WallpaperSourceMode.Url
    val poolItems = remember(sourceMode, currentFallbackUrl, currentFallbackTitle, currentFallbackCredit) {
        de.faserf.common.UnifiedWallpaperStore.poolAsHeroItems(currentFallbackUrl, currentFallbackTitle, currentFallbackCredit)
    }
    val mappedJellyfinRecs = remember(jellyfinRecs) {
        jellyfinRecs.mapNotNull { SeerrWallpaperEngine.jellyfinRecToWallpaperItem(it) }
    }
    controller.sourceActive = !isSingleStatic
    var lastRecKey by remember { mutableStateOf<Any?>(null) }
    var lastHeroFetchAtMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(
        sourceMode, recAvailable, ecoCfg.seerrUrl, ecoCfg.jellyfinUrl, ecoCfg.mediaHubUrl,
        ecoCfg.mediaHubToken, ecoCfg.seerrUserOverride, ecoCfg.recommendation, poolItems, mappedJellyfinRecs,
    ) {
        if (isSingleStatic) { controller.items = emptyList(); controller.isColdLoading = false; browse.clampTo(0); return@LaunchedEffect }
        val nextKey = Triple("${ecoCfg.seerrUrl}|${ecoCfg.jellyfinUrl}|${ecoCfg.mediaHubUrl}", ecoCfg.seerrUserOverride, ecoCfg.recommendation)
        val forceInitial = lastRecKey != null && lastRecKey != nextKey
        val nowMs = System.currentTimeMillis()
        if (!forceInitial && controller.items.isNotEmpty() && lastHeroFetchAtMs > 0L && (nowMs - lastHeroFetchAtMs) in 0L until 600_000L) {
            controller.isColdLoading = false
            return@LaunchedEffect
        }
        lastRecKey = nextKey
        var attempt = 0
        while (true) {
            val engineRecs = if (recAvailable) {
                SeerrWallpaperEngine.fetchRecommendations(ecoCfg, forceRefresh = forceInitial || attempt > 0)
            } else emptyList()
            val ambient = if (sourceMode == WallpaperSourceMode.Seerr && engineRecs.isNotEmpty()) emptyList() else poolItems
            controller.items = SeerrWallpaperEngine.mergeRecommendationPool(engineRecs, mappedJellyfinRecs, ambient, 24)
            controller.isColdLoading = false
            lastHeroFetchAtMs = System.currentTimeMillis()
            browse.clampTo(controller.items.size)
            if (!de.faserf.common.SeerrWallpaperDiagnostics.shouldRetryAfterEmpty(recAvailable, engineRecs.size) || attempt >= 3) break
            delay(de.faserf.common.SeerrWallpaperDiagnostics.retryDelayMs(attempt++))
        }
    }
    CarouselAutoRotateEffect(
        enabled = !isSingleStatic && !isIdle && !isOverlayOpen, itemCount = controller.items.size,
        intervalSeconds = intervalSeconds.coerceAtLeast(15), isHighlighted = controller.isHeroHighlighted,
        remainingPauseMs = browse::remainingPauseMs,
        onAdvance = { if (controller.items.size > 1) browse.autoAdvance(controller.items.size) else onFallbackAdvance() },
    )
    return controller
}
