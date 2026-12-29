// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import de.faserf.common.DreamNowPlayingSnapshot
import de.faserf.common.NowPlayingDreamBus
import kotlin.math.abs
import de.faserf.wallpaperstyle.MediaWallpaperPolicy
import de.faserf.wallpaperstyle.MediaWallpaperPolicyConfig
import de.faserf.wallpaperstyle.ScreensaverDimmingConfig
import java.util.concurrent.ExecutorService

/**
 * Coordinates dynamic media-adaptive wallpaper overrides, STOP (15s) / PAUSED (5m)
 * grace-period returns, and configurable progressive power-saving dimming for [HermesTvDreamService].
 */
internal class HermesTvDreamMediaCoordinator(
    private val context: Context,
    private val handler: Handler,
    private val wallpaperPool: ExecutorService,
    private val onShowMediaBackdrop: (bitmap: Bitmap, credit: String) -> Unit,
    private val onClearMediaOverride: () -> Unit,
) {
    private var activeMediaKey: String? = null
    private var isOverrideActive: Boolean = false
    private var lastLightDimEmitMs: Long = 0L
    private var lastLightDimScale: Float = -1f
    private val graceExpireRunnable = Runnable {
        if (isOverrideActive) {
            isOverrideActive = false
            activeMediaKey = null
            onClearMediaOverride()
        }
    }

    val mediaOverrideActive: Boolean get() = isOverrideActive

    fun evaluateMedia(settings: TvDreamSettings) {
        if (!settings.dynamicMediaWallpaperEnabled) {
            cancelGrace()
            if (isOverrideActive) {
                isOverrideActive = false
                activeMediaKey = null
                onClearMediaOverride()
            }
            return
        }
        val policy = MediaWallpaperPolicyConfig(
            enabled = settings.dynamicMediaWallpaperEnabled,
            includeHaRemote = settings.dynamicMediaIncludeHaPlayers,
            excludedPackages = MediaWallpaperPolicyConfig.parseExcludedPackages(settings.excludedPackagesCsv),
        )
        val nowMs = System.currentTimeMillis()
        val chosen = NowPlayingDreamBus.resolveActive(policy, nowMs)
        if (chosen == null) {
            cancelGrace()
            if (isOverrideActive) {
                isOverrideActive = false
                activeMediaKey = null
                onClearMediaOverride()
            }
            return
        }

        // Schedule exact return once a paused/stopped grace window expires.
        cancelGrace()
        val remaining = MediaWallpaperPolicy.remainingGraceMs(chosen.toCandidate(), policy, nowMs)
        if (remaining in 1 until Long.MAX_VALUE) {
            handler.postDelayed(graceExpireRunnable, remaining + 250L)
        }

        val identity = chosen.toCandidate().identityKey
        if (identity == activeMediaKey && isOverrideActive) return
        activeMediaKey = identity
        isOverrideActive = true

        val dm = context.resources.displayMetrics
        val targetW = dm.widthPixels.coerceIn(640, 1920)
        val targetH = dm.heightPixels.coerceIn(360, 1080)
        fetchAndPush(chosen, targetW, targetH, settings)
    }

    private fun fetchAndPush(snapshot: DreamNowPlayingSnapshot, targetW: Int, targetH: Int, settings: TvDreamSettings) {
        if (wallpaperPool.isShutdown || wallpaperPool.isTerminated) return
        try {
            wallpaperPool.execute {
                val rendered = MediaAmbientBackdropRenderer.resolveAndRender(
                    context = context,
                    snapshot = snapshot,
                    targetWidth = targetW,
                    targetHeight = targetH,
                    isPortrait = targetH > targetW,
                    hermesUrl = settings.hermesUrl,
                    hermesToken = settings.hermesToken,
                    drawCenterCoverCard = false,
                )
                if (rendered != null && activeMediaKey == snapshot.toCandidate().identityKey) {
                    handler.post { onShowMediaBackdrop(rendered.bitmap, rendered.credit) }
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // Pool terminated concurrently during dream teardown.
        }
    }

    fun applyDimming(
        elapsedMs: Long,
        settings: TvDreamSettings,
        visualPhase: DreamVisualPhase,
        ui: TvDreamViews,
        window: android.view.Window?,
        kenBurnsAnim: android.animation.AnimatorSet?,
    ) {
        val (factor, deepSave) = computeDimming(elapsedMs, settings)
        val effectiveFloor = de.faserf.common.IdleDimPolicy.effectiveMinFactor(settings.autoDimMinPercent)
        val maxScrimAlpha = (1.0f - effectiveFloor).coerceIn(0f, de.faserf.common.IdleDimPolicy.MAX_SCRIM_ALPHA)
        ui.powerSaveView.alpha = ((1.0f - factor) * (maxScrimAlpha / (1.0f - effectiveFloor).coerceAtLeast(0.01f))).coerceIn(0f, maxScrimAlpha)
        if (visualPhase != DreamVisualPhase.HA_WEBVIEW_ACTIVE) {
            ui.contentColumn.alpha = if (settings.autoDimEnabled) de.faserf.common.IdleDimPolicy.dreamContentAlpha(factor) else 1.0f
        }
        window?.let { w ->
            w.attributes = w.attributes.apply {
                screenBrightness = if (!settings.autoDimEnabled) {
                    android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                } else {
                    de.faserf.common.IdleDimPolicy.dreamScreenBrightness(factor)
                }
            }
        }
        if (deepSave) kenBurnsAnim?.pause() else kenBurnsAnim?.resume()

        // Calm 60-90s HA room-light dimming steps starting from initial +15% screensaver boost.
        val lightScale = if (factor >= 0.99f) 1.15f else (factor * 1.15f).coerceIn(0.05f, 1.15f)
        val nowMs = System.currentTimeMillis()
        val timeDue = (nowMs - lastLightDimEmitMs) >= LIGHT_DIM_INTERVAL_MS
        val deltaEnough = lastLightDimScale < 0f || abs(lightScale - lastLightDimScale) >= 0.04f
        if (lastLightDimScale < 0f || (timeDue && deltaEnough)) {
            lastLightDimEmitMs = nowMs
            lastLightDimScale = lightScale
            DreamIpcBridge.sendPaletteBrightness(context, "screensaver", lightScale, transitionSeconds = 8.0)
        }
    }

    fun currentLightScale(elapsedMs: Long, settings: TvDreamSettings): Float {
        val factor = computeDimming(elapsedMs, settings).first
        return if (factor >= 0.99f) 1.15f else (factor * 1.15f).coerceIn(0.05f, 1.15f)
    }

    companion object {
        internal const val LIGHT_DIM_INTERVAL_MS = 75_000L
    }

    fun computeDimming(elapsedMs: Long, settings: TvDreamSettings): Pair<Float, Boolean> {
        val cfg = ScreensaverDimmingConfig(
            enabled = settings.autoDimEnabled,
            startAfterMinutes = settings.autoDimStartMinutes,
            rampDurationMinutes = settings.autoDimRampMinutes,
            minBrightnessPercent = settings.autoDimMinPercent,
        )
        return MediaWallpaperPolicy.computeAutoDimmingFactor(elapsedMs, cfg) to
            MediaWallpaperPolicy.isDeepPowerSave(elapsedMs, cfg)
    }

    fun cancelGrace() {
        handler.removeCallbacks(graceExpireRunnable)
    }

    fun release() {
        cancelGrace()
        activeMediaKey = null
        isOverrideActive = false
        lastLightDimEmitMs = 0L
        lastLightDimScale = -1f
    }
}
