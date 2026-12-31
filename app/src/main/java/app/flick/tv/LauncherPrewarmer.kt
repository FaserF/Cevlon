// SPDX-License-Identifier: MIT
package app.flick.tv

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.view.Choreographer
import de.faserf.common.FaserfLogger
import de.faserf.common.SeerrWallpaperEngine
import de.faserf.common.SmartMusicRecommendationEngine
import de.faserf.common.startup.StagedStartupScheduler
import de.faserf.common.startup.StartupStage
import de.faserf.common.startup.StartupStageProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Staged cold-start and resume warm-up orchestrator backed by [StagedStartupScheduler]:
 * - Stage 0 (`DISK_SNAPSHOT`, 0ms): hydrates local disk caches immediately (no idle gate).
 * - Stage 1 (`LIVE_REFRESH`, post-Frame-1): awaits secure config load, connects HA WS, refreshes MediaTab.
 * - Stage 2 (`BACKGROUND_HEAVY`, idle-gated): non-critical plugins, automation, music recs, Hermes.
 */
class LauncherPrewarmer(
    private val ecosystem: FaserfEcosystemHost,
    private val context: Context? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + app.flick.tv.platform.TvBackgroundDispatcher.dispatcher)
    private val isTvDevice: Boolean = BuildConfig.TV_ONLY || (context != null && de.faserf.common.DeviceModeHelper.isTvHardware(context))
    private val scheduler = StagedStartupScheduler(
        profile = if (isTvDevice) StartupStageProfile.TV else StartupStageProfile.PHONE,
        ioDispatcher = app.flick.tv.platform.TvBackgroundDispatcher.dispatcher,
        awaitFirstFrame = { runCatching { awaitNextFrame() } },
        idleGate = {
            app.flick.tv.platform.TvIdlePowerController.awaitActive()
            app.flick.tv.platform.TvLowRamInteractionGuard.awaitIdleWindow(context, 1_500L)
        },
    )
    @Volatile private var lastWarmupAtMs: Long = 0L
    private val diskHydrated = java.util.concurrent.atomic.AtomicBoolean(false)

    fun scheduleDiskHydration() {
        if (!diskHydrated.compareAndSet(false, true)) return
        scheduler.scheduleStage(scope, StartupStage.DISK_SNAPSHOT, "disk_hydration") {
            val appCtx = context?.applicationContext
            if (appCtx != null) {
                runCatching { SeerrWallpaperEngine.hydrateFromDisk(appCtx) }
                    .onFailure { FaserfLogger.w("Prewarmer", "Hero disk hydration skipped: ${it.message}", it) }
            }
            runCatching { ecosystem.mediaTabRepo.hydrateDiskCacheOnly() }
                .onFailure { FaserfLogger.w("Prewarmer", "Media disk hydration skipped: ${it.message}", it) }
        }
    }

    fun scheduleWarmup(delayMs: Long = POST_FRAME_DELAY_MS) {
        val nowMs = System.currentTimeMillis()
        if (!shouldRunWarmup(lastWarmupAtMs, nowMs)) return
        lastWarmupAtMs = nowMs
        scheduleDiskHydration()

        scheduler.scheduleStage(scope, StartupStage.LIVE_REFRESH, "live_sync", delayOverrideMs = delayMs.coerceAtLeast(0L)) {
            runCatching { ecosystem.configStore.awaitSecureLoaded() }
            app.flick.tv.platform.TvIdlePowerController.awaitActive()
            val cfg = ecosystem.configStore.current
            kotlinx.coroutines.coroutineScope {
                launch {
                    runCatching {
                        ecosystem.haLiveRepo.configure(cfg.haUrl, cfg.haToken)
                        ecosystem.haLiveRepo.setForeground(true)
                    }.onFailure { FaserfLogger.w("Prewarmer", "HA warm-up skipped: ${it.message}", it) }
                }
                if (!isUnmeteredNetwork(context)) {
                    FaserfLogger.d("Prewarmer", "Metered network detected; skipping proactive media/music prefetch")
                    return@coroutineScope
                }
                launch {
                    if (isTvDevice) delay(350L)
                    runCatching { ecosystem.mediaTabRepo.warmAndRefresh() }
                        .onFailure { FaserfLogger.w("Prewarmer", "Media warm-up skipped: ${it.message}", it) }
                }
            }
        }

        if (isTvDevice) {
            // Keep plugins, automation, music recs, and Hermes strictly on-demand on TV Home.
            return
        }
        scheduler.scheduleStage(scope, StartupStage.BACKGROUND_HEAVY, "phone_extras") {
            val cfg = ecosystem.configStore.current
            kotlinx.coroutines.coroutineScope {
                launch {
                    runCatching { ecosystem.bootstrapBundledPlugins() }
                        .onFailure { FaserfLogger.w("Prewarmer", "Bundled plugin bootstrap skipped: ${it.message}", it) }
                }
                if (context != null) {
                    launch {
                        runCatching { de.faserf.hamqtt.AutomationRuntimeBridge.ensureInitialized(context) }
                            .onFailure { FaserfLogger.w("Prewarmer", "Automation bridge lazy init skipped: ${it.message}", it) }
                    }
                }
                launch {
                    if (cfg.mediaHubNativeEnabled && cfg.mediaHubTabEnabled) {
                        runCatching { SmartMusicRecommendationEngine.fetchRecommendations(cfg) }
                            .onFailure { FaserfLogger.w("Prewarmer", "Music warm-up skipped: ${it.message}", it) }
                    }
                }
                launch {
                    if (cfg.hermesConfigured || cfg.hermesHubUrl.isNotBlank()) {
                        runCatching { ecosystem.hermesDomainClient.getCapabilities() }
                            .onFailure { FaserfLogger.w("Prewarmer", "Hermes warm-up skipped: ${it.message}", it) }
                    }
                }
            }
        }
    }

    fun onForegroundChanged(isForeground: Boolean) {
        val cfg = ecosystem.configStore.current
        ecosystem.haLiveRepo.configure(cfg.haUrl, cfg.haToken)
        ecosystem.haLiveRepo.setForeground(isForeground)
        if (isForeground) {
            scheduleWarmup(delayMs = if (isTvDevice) 650L else POST_FRAME_DELAY_MS)
        } else {
            scheduler.cancel(StartupStage.LIVE_REFRESH, "live_sync")
            scheduler.cancel(StartupStage.BACKGROUND_HEAVY, "phone_extras")
        }
    }

    companion object {
        internal const val POST_FRAME_DELAY_MS = 250L
        internal const val WARMUP_COOLDOWN_MS = 5 * 60 * 1000L

        internal fun shouldRunWarmup(lastWarmupAtMs: Long, nowMs: Long, cooldownMs: Long = WARMUP_COOLDOWN_MS): Boolean {
            if (lastWarmupAtMs <= 0L) return true
            val ageMs = nowMs - lastWarmupAtMs
            return ageMs < 0L || ageMs >= cooldownMs
        }

        internal suspend fun awaitNextFrame() = withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { cont ->
                val callback = Choreographer.FrameCallback {
                    if (cont.isActive) cont.resume(Unit)
                }
                Choreographer.getInstance().postFrameCallback(callback)
                cont.invokeOnCancellation { Choreographer.getInstance().removeFrameCallback(callback) }
            }
        }

        internal fun isUnmeteredNetwork(context: Context?): Boolean {
            if (context == null) return true
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }
    }
}
