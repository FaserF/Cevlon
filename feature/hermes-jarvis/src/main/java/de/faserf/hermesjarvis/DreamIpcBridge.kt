// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import de.faserf.common.DirectAmbilightPalette
import de.faserf.common.DirectPaletteBus
import de.faserf.common.DreamNowPlayingSnapshot
import de.faserf.common.NowPlayingDreamBus
import de.faserf.common.UnifiedWallpaperStore
import de.faserf.common.WallpaperSourceMode
import de.faserf.common.notify.LauncherNotificationHub
import de.faserf.notify.inbox.UnifiedNotificationInbox
import de.faserf.wallpaperstyle.MediaPlaybackStatus
import de.faserf.wallpaperstyle.MediaWallpaperSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure grace-window exit policy for the isolated `:dream` process so Chromium WebView
 * (~120 MB RAM) is reclaimed 5 seconds after the screensaver stops unless a new Dream attaches.
 */
internal class DreamProcessExitScheduler(
    private val graceMs: Long = DEFAULT_GRACE_MS,
    private val schedulePost: (delayMs: Long, task: Runnable) -> Unit,
    private val cancelPost: (task: Runnable) -> Unit,
    private val isDreamActive: () -> Boolean,
    private val terminateProcess: () -> Unit,
) {
    private val activeInstances = AtomicInteger(0)
    @Volatile private var pendingExit: Runnable? = null

    fun onAttached() {
        activeInstances.incrementAndGet()
        cancelPending()
    }

    fun onDestroyed() {
        val remaining = activeInstances.decrementAndGet().coerceAtLeast(0)
        if (remaining > 0 || isDreamActive()) return
        cancelPending()
        val task = Runnable {
            pendingExit = null
            if (activeInstances.get() <= 0 && !isDreamActive()) {
                terminateProcess()
            }
        }
        pendingExit = task
        schedulePost(graceMs, task)
    }

    fun cancelPending() {
        pendingExit?.let(cancelPost)
        pendingExit = null
    }

    internal fun activeCountForTest(): Int = activeInstances.get()

    companion object {
        const val DEFAULT_GRACE_MS = 5_000L
    }
}

/**
 * Cross-process IPC bridge synchronizing live state between the main launcher process
 * and the isolated `:dream` screensaver process via package-scoped non-exported broadcasts
 * plus atomic UTF-8 JSON snapshots under `filesDir/dream_ipc/`.
 */
object DreamIpcBridge {
    private const val DIR_NAME = "dream_ipc"
    private const val NOW_PLAYING_FILE = "now_playing.json"
    private const val INBOX_FILE = "inbox_snapshot.json"

    internal const val ACTION_DREAM_STATE = "de.fabiseitz.launcher.dream.STATE"
    internal const val ACTION_NOW_PLAYING = "de.fabiseitz.launcher.dream.NOW_PLAYING"
    internal const val ACTION_PALETTE = "de.fabiseitz.launcher.dream.PALETTE"
    internal const val ACTION_WALLPAPER_SETTINGS = "de.fabiseitz.launcher.dream.WALLPAPER_SETTINGS"
    internal const val ACTION_WALLPAPER_CURRENT = "de.fabiseitz.launcher.dream.WALLPAPER_CURRENT"
    internal const val ACTION_INBOX_SYNC = "de.fabiseitz.launcher.dream.INBOX_SYNC"
    internal const val ACTION_INBOX_DISMISS = "de.fabiseitz.launcher.dream.INBOX_DISMISS"

    private const val EXTRA_ACTIVE = "active"
    private const val EXTRA_JSON = "json"
    private const val EXTRA_OP = "op"
    private const val EXTRA_SOURCE = "source"
    private const val EXTRA_SCALE = "scale"
    private const val EXTRA_TRANSITION = "transition"
    private const val EXTRA_URL = "url"
    private const val EXTRA_TITLE = "title"
    private const val EXTRA_CREDIT = "credit"
    private const val EXTRA_MODE = "mode"
    private const val EXTRA_INTERVAL = "interval"
    private const val EXTRA_DIM = "dim"
    private const val EXTRA_CUSTOM_URL = "custom_url"
    private const val EXTRA_ID = "id"

    private val mainInstalled = AtomicBoolean(false)
    private val dreamReceiverLock = Any()
    private var dreamReceiver: BroadcastReceiver? = null
    @Volatile private var dreamAttachedCount = 0
    @Volatile private var isMainProcess = false
    @Volatile private var lastWallSettingsKey = ""

    private val mainHandler = Handler(Looper.getMainLooper())
    internal val exitScheduler = DreamProcessExitScheduler(
        graceMs = DreamProcessExitScheduler.DEFAULT_GRACE_MS,
        schedulePost = { delayMs, task -> mainHandler.postDelayed(task, delayMs) },
        cancelPost = { task -> mainHandler.removeCallbacks(task) },
        isDreamActive = { HermesTvDreamService.isDreaming.value },
        // Only terminate if running in a dedicated :dream process; never kill the main launcher process.
        terminateProcess = {
            if (shouldTerminateDreamProcess(isMainProcess, currentProcessName())) {
                Process.killProcess(Process.myPid())
            }
        },
    )

    internal fun currentProcessName(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) android.app.Application.getProcessName() else ""

    fun installMainProcess(context: Context, scope: CoroutineScope) {
        if (!mainInstalled.compareAndSet(false, true)) return
        val app = context.applicationContext
        isMainProcess = true
        exitScheduler.cancelPending()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    ACTION_DREAM_STATE -> HermesTvDreamService.setDreamingFromIpc(intent.getBooleanExtra(EXTRA_ACTIVE, false))
                    ACTION_PALETTE -> handlePaletteIntent(intent)
                    ACTION_WALLPAPER_CURRENT -> {
                        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
                        if (url.isNotBlank()) {
                            UnifiedWallpaperStore.setCurrent(
                                app,
                                url,
                                intent.getStringExtra(EXTRA_TITLE).orEmpty(),
                                intent.getStringExtra(EXTRA_CREDIT).orEmpty(),
                            )
                        }
                    }
                    ACTION_INBOX_DISMISS -> {
                        val id = intent.getStringExtra(EXTRA_ID).orEmpty()
                        if (id.isNotBlank()) LauncherNotificationHub.dismiss(id, origin = UnifiedNotificationInbox.ORIGIN_LOCAL)
                    }
                }
            }
        }
        registerLocalReceiver(app, receiver, listOf(ACTION_DREAM_STATE, ACTION_PALETTE, ACTION_WALLPAPER_CURRENT, ACTION_INBOX_DISMISS))
        scope.launch(Dispatchers.IO) {
            NowPlayingDreamBus.allSources.collectLatest { sources ->
                val json = encodeNowPlayingMap(sources)
                writeSnapshotAtomic(app, NOW_PLAYING_FILE, json)
                if (HermesTvDreamService.isDreaming.value) {
                    sendLocal(app, Intent(ACTION_NOW_PLAYING).putExtra(EXTRA_JSON, json))
                }
            }
        }
        scope.launch(Dispatchers.IO) {
            LauncherNotificationHub.inbox.items.collectLatest {
                delay(250L)
                val json = LauncherNotificationHub.inbox.exportJson()
                writeSnapshotAtomic(app, INBOX_FILE, json)
                if (HermesTvDreamService.isDreaming.value) {
                    sendLocal(app, Intent(ACTION_INBOX_SYNC))
                }
            }
        }
        scope.launch(Dispatchers.IO) {
            UnifiedWallpaperStore.state.collectLatest { st ->
                val key = "${st.sourceMode.id}|${st.intervalSeconds}|${st.dimPercent}|${st.customUrl}"
                if (key == lastWallSettingsKey) return@collectLatest
                lastWallSettingsKey = key
                if (HermesTvDreamService.isDreaming.value) {
                    sendLocal(
                        app,
                        Intent(ACTION_WALLPAPER_SETTINGS)
                            .putExtra(EXTRA_MODE, st.sourceMode.id)
                            .putExtra(EXTRA_INTERVAL, st.intervalSeconds)
                            .putExtra(EXTRA_DIM, st.dimPercent)
                            .putExtra(EXTRA_CUSTOM_URL, st.customUrl),
                    )
                }
            }
        }
    }

    fun attachDreamProcess(context: Context) {
        val app = context.applicationContext
        if (isMainProcess) return
        synchronized(dreamReceiverLock) {
            dreamAttachedCount++
            if (dreamReceiver != null) return
            hydrateNowPlayingFromDisk(app)
            hydrateInboxFromDisk(app)
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    when (intent.action) {
                        ACTION_NOW_PLAYING -> intent.getStringExtra(EXTRA_JSON)?.let(::applyNowPlayingJson)
                        ACTION_INBOX_SYNC -> hydrateInboxFromDisk(app)
                        ACTION_WALLPAPER_SETTINGS -> {
                            UnifiedWallpaperStore.updateSettings(
                                app,
                                sourceMode = WallpaperSourceMode.fromId(intent.getStringExtra(EXTRA_MODE)),
                                intervalSeconds = intent.getIntExtra(EXTRA_INTERVAL, 60),
                                dimPercent = intent.getIntExtra(EXTRA_DIM, 38),
                                customUrl = intent.getStringExtra(EXTRA_CUSTOM_URL).orEmpty(),
                            )
                        }
                    }
                }
            }
            registerLocalReceiver(app, receiver, listOf(ACTION_NOW_PLAYING, ACTION_INBOX_SYNC, ACTION_WALLPAPER_SETTINGS))
            dreamReceiver = receiver
        }
    }

    fun detachDreamProcess(context: Context) {
        if (isMainProcess) return
        synchronized(dreamReceiverLock) {
            dreamAttachedCount = (dreamAttachedCount - 1).coerceAtLeast(0)
            if (dreamAttachedCount > 0) return
            dreamReceiver?.let { runCatching { context.applicationContext.unregisterReceiver(it) } }
            dreamReceiver = null
        }
    }

    internal fun shouldTerminateDreamProcess(isMainProc: Boolean, processName: String): Boolean =
        !isMainProc && processName.endsWith(":dream")

    fun sendDreamState(context: Context, active: Boolean) {
        if (isMainProcess) return
        sendLocal(context, Intent(ACTION_DREAM_STATE).putExtra(EXTRA_ACTIVE, active))
    }

    fun sendPalettePublish(context: Context, palette: DirectAmbilightPalette) {
        DirectPaletteBus.publish(palette)
        if (isMainProcess) return
        sendLocal(context, Intent(ACTION_PALETTE).putExtra(EXTRA_OP, "publish").putExtra(EXTRA_JSON, encodePalette(palette)))
    }

    fun sendPaletteBrightness(context: Context, source: String, brightnessScale: Float, transitionSeconds: Double = 8.0) {
        DirectPaletteBus.updateBrightnessScale(source, brightnessScale, transitionSeconds)
        if (isMainProcess) return
        sendLocal(
            context,
            Intent(ACTION_PALETTE)
                .putExtra(EXTRA_OP, "scale")
                .putExtra(EXTRA_SOURCE, source)
                .putExtra(EXTRA_SCALE, brightnessScale)
                .putExtra(EXTRA_TRANSITION, transitionSeconds),
        )
    }

    fun sendPaletteClear(context: Context, source: String) {
        DirectPaletteBus.clear(source)
        if (isMainProcess) return
        sendLocal(context, Intent(ACTION_PALETTE).putExtra(EXTRA_OP, "clear").putExtra(EXTRA_SOURCE, source))
    }

    fun sendWallpaperCurrent(context: Context, url: String, title: String, credit: String) {
        UnifiedWallpaperStore.setCurrent(context, url, title, credit)
        if (isMainProcess || url.isBlank()) return
        sendLocal(
            context,
            Intent(ACTION_WALLPAPER_CURRENT)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_CREDIT, credit),
        )
    }

    fun sendInboxDismiss(context: Context, id: String) {
        LauncherNotificationHub.dismiss(id, origin = if (isMainProcess) UnifiedNotificationInbox.ORIGIN_LOCAL else "dream_ipc")
        if (isMainProcess || id.isBlank()) return
        sendLocal(context, Intent(ACTION_INBOX_DISMISS).putExtra(EXTRA_ID, id))
    }

    private fun handlePaletteIntent(intent: Intent) {
        when (intent.getStringExtra(EXTRA_OP)) {
            "publish" -> intent.getStringExtra(EXTRA_JSON)?.let(::decodePalette)?.let(DirectPaletteBus::publish)
            "scale" -> DirectPaletteBus.updateBrightnessScale(
                source = intent.getStringExtra(EXTRA_SOURCE).orEmpty(),
                brightnessScale = intent.getFloatExtra(EXTRA_SCALE, 1.0f),
                transitionSeconds = intent.getDoubleExtra(EXTRA_TRANSITION, 8.0),
            )
            "clear" -> DirectPaletteBus.clear(intent.getStringExtra(EXTRA_SOURCE).orEmpty())
        }
    }

    private fun hydrateNowPlayingFromDisk(context: Context) {
        readSnapshot(context, NOW_PLAYING_FILE)?.let(::applyNowPlayingJson)
    }

    private fun hydrateInboxFromDisk(context: Context) {
        readSnapshot(context, INBOX_FILE)?.let { runCatching { LauncherNotificationHub.inbox.hydrateFromJson(it) } }
    }

    private fun applyNowPlayingJson(raw: String) {
        val decoded = decodeNowPlayingMap(raw) ?: return
        val existing = NowPlayingDreamBus.allSources.value.keys
        existing.filterNot { it in decoded.keys }.forEach(NowPlayingDreamBus::clearSource)
        decoded.forEach { (src, snap) -> NowPlayingDreamBus.updateSource(src, snap) }
    }

    internal fun encodeNowPlayingMap(sources: Map<MediaWallpaperSource, DreamNowPlayingSnapshot>): String {
        val arr = JSONArray()
        sources.forEach { (src, s) ->
            arr.put(
                JSONObject()
                    .put("source", src.name)
                    .put("title", s.title)
                    .put("artist", s.artist)
                    .put("album", s.album)
                    .put("artworkUrl", s.artworkUrl)
                    .put("backdropUrl", s.backdropUrl)
                    .put("lyricLine", s.lyricLine)
                    .put("positionMs", s.positionMs)
                    .put("durationMs", s.durationMs)
                    .put("isPlaying", s.isPlaying)
                    .put("packageName", s.packageName)
                    .put("playbackStatus", s.playbackStatus.name)
                    .put("updatedAtMs", s.updatedAtMs)
                    .apply { s.accentArgb?.let { put("accentArgb", it) } },
            )
        }
        return arr.toString()
    }

    internal fun decodeNowPlayingMap(raw: String): Map<MediaWallpaperSource, DreamNowPlayingSnapshot>? = runCatching {
        val arr = JSONArray(raw)
        val out = linkedMapOf<MediaWallpaperSource, DreamNowPlayingSnapshot>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val src = runCatching { MediaWallpaperSource.valueOf(o.optString("source")) }.getOrNull() ?: continue
            val status = runCatching { MediaPlaybackStatus.valueOf(o.optString("playbackStatus")) }.getOrDefault(
                if (o.optBoolean("isPlaying")) MediaPlaybackStatus.PLAYING else MediaPlaybackStatus.PAUSED,
            )
            out[src] = DreamNowPlayingSnapshot(
                title = o.optString("title"),
                artist = o.optString("artist"),
                album = o.optString("album"),
                artworkUrl = o.optString("artworkUrl"),
                backdropUrl = o.optString("backdropUrl"),
                lyricLine = o.optString("lyricLine"),
                positionMs = o.optLong("positionMs", 0L),
                durationMs = o.optLong("durationMs", 0L),
                isPlaying = o.optBoolean("isPlaying", false),
                source = src,
                packageName = o.optString("packageName"),
                playbackStatus = status,
                accentArgb = if (o.has("accentArgb")) o.optInt("accentArgb") else null,
                updatedAtMs = o.optLong("updatedAtMs", 0L),
            )
        }
        out
    }.getOrNull()

    internal fun encodePalette(p: DirectAmbilightPalette): String = JSONObject()
        .put("source", p.source)
        .put("dominantRgb", p.dominantRgb)
        .put("leftRgb", p.leftRgb)
        .put("rightRgb", p.rightRgb)
        .put("topRgb", p.topRgb)
        .put("brightnessScale", p.brightnessScale.toDouble())
        .put("transitionSeconds", p.transitionSeconds)
        .put("updatedAtMs", p.updatedAtMs)
        .toString()

    internal fun decodePalette(raw: String): DirectAmbilightPalette? = runCatching {
        val o = JSONObject(raw)
        val dom = o.getInt("dominantRgb")
        DirectAmbilightPalette(
            source = o.optString("source", "screensaver"),
            dominantRgb = dom,
            leftRgb = o.optInt("leftRgb", dom),
            rightRgb = o.optInt("rightRgb", dom),
            topRgb = o.optInt("topRgb", dom),
            brightnessScale = o.optDouble("brightnessScale", 1.0).toFloat(),
            transitionSeconds = o.optDouble("transitionSeconds", 5.0),
            updatedAtMs = o.optLong("updatedAtMs", System.currentTimeMillis()),
        )
    }.getOrNull()

    private fun writeSnapshotAtomic(context: Context, name: String, content: String) {
        runCatching {
            val dir = File(context.filesDir, DIR_NAME).apply { mkdirs() }
            val target = File(dir, name)
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(content, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun readSnapshot(context: Context, name: String): String? = runCatching {
        val f = File(File(context.filesDir, DIR_NAME), name)
        if (f.exists() && f.length() > 0L) f.readText(Charsets.UTF_8) else null
    }.getOrNull()

    private fun sendLocal(context: Context, intent: Intent) {
        runCatching {
            intent.setPackage(context.packageName)
            context.applicationContext.sendBroadcast(intent)
        }
    }

    private fun registerLocalReceiver(context: Context, receiver: BroadcastReceiver, actions: List<String>) {
        val filter = IntentFilter().apply { actions.forEach(::addAction) }
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
    }
}
