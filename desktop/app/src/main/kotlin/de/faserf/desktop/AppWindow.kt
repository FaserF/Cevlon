// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import de.faserf.desktop.shell.Win32BackdropType
import de.faserf.desktop.shell.Win32DesktopChrome
import de.faserf.desktop.shell.Win32WindowCorner
import de.faserf.desktop.windows.PlacementRect
import de.faserf.desktop.windows.clampBoundsToMonitors
import dev.composedcomp.DirectCompositionCloseReason
import dev.composedcomp.DirectCompositionConfig
import dev.composedcomp.DirectCompositionWindowScope
import dev.composedcomp.DirectCompositionWindowState
import dev.composedcomp.UnsafeNativeHandleApi
import dev.composedcomp.WindowPlacementMode
import dev.composedcomp.runDirectCompositionWindow
import kotlinx.coroutines.flow.filter
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import kotlin.math.roundToInt

private val isWindowsOs = System.getProperty("os.name").startsWith("Windows")

/**
 * Native Windows 11 DirectComposition host window (`compose-dcomp`) with Win32 DWM chrome
 * (immersive dark title bar, rounded corners, Mica backdrop, and multi-resolution `.ico` icon).
 */
@OptIn(UnsafeNativeHandleApi::class)
internal class AppWindow(
    initialTitle: String = DesktopProjectIdentity.displayName,
    private val appId: String = "FaserF.${DesktopProjectIdentity.exeName}",
) {
    val state = DirectCompositionWindowState(initialTitle = initialTitle)

    private val ready = CompletableFuture<DirectCompositionWindowScope>()
    private val ended = CountDownLatch(1)
    private val slot = mutableStateOf<@Composable () -> Unit>({})
    private var beforeFullscreen = WindowPlacementMode.Normal
    @Volatile private var restoresTo = WindowPlacementMode.Normal
    @Volatile var onClose: (DirectCompositionCloseReason) -> Unit = { close() }
    @Volatile var closing = false
        private set

    val isFullscreen: Boolean
        get() = state.placementMode == WindowPlacementMode.Fullscreen ||
            (state.placementMode == WindowPlacementMode.Minimized && restoresTo == WindowPlacementMode.Fullscreen)

    val isWindowVisible: Boolean
        get() = state.isVisible && state.placementMode != WindowPlacementMode.Minimized

    val nativeWindowHandle: Long
        get() = if (ready.isDone && !ready.isCompletedExceptionally) {
            runCatching { ready.join().nativeSurfaceHandle }.getOrDefault(0L)
        } else 0L

    private val windowPlacement by lazy {
        de.faserf.desktop.windows.WindowsWindowPlacement(
            hwndProvider = { nativeWindowHandle },
            isFullscreen = { isFullscreen },
            registryKey = PLACEMENT_REG_KEY,
        )
    }

    fun setContent(content: @Composable () -> Unit) {
        slot.value = content
    }

    fun run(
        widthDp: Int = 1280,
        heightDp: Int = 780,
        startHidden: Boolean = false,
        startFullscreen: Boolean = false,
        monitorTarget: de.faserf.desktop.shell.MonitorTargetMode = de.faserf.desktop.shell.MonitorTargetMode.CURRENT,
        rememberedPoint: Pair<Int, Int>? = null,
        restoredBounds: PlacementRect? = loadSavedBounds(),
        content: @Composable () -> Unit,
    ) {
        slot.value = content
        val fit = if (isWindowsOs) runCatching { Win32WorkArea.fit(widthDp, heightDp) }.getOrNull() else null
        val dpiScale = if (isWindowsOs) {
            runCatching { Win32WorkArea.dpiScale() }.getOrDefault(1f).coerceAtLeast(1f)
        } else 1f
        val restoredWidthDp = restoredBounds?.let { (it.width / dpiScale).roundToInt() }
        val restoredHeightDp = restoredBounds?.let { (it.height / dpiScale).roundToInt() }
        val rawX = restoredBounds?.left ?: fit?.x ?: Int.MIN_VALUE
        val rawY = restoredBounds?.top ?: fit?.y ?: Int.MIN_VALUE
        val rawW = restoredWidthDp ?: fit?.widthDp ?: widthDp
        val rawH = restoredHeightDp ?: fit?.heightDp ?: heightDp
        val clamped = if (rawX != Int.MIN_VALUE && rawY != Int.MIN_VALUE) {
            runCatching {
                clampBoundsToMonitors(
                    x = rawX,
                    y = rawY,
                    width = restoredBounds?.width ?: (rawW * dpiScale).roundToInt(),
                    height = restoredBounds?.height ?: (rawH * dpiScale).roundToInt(),
                    minWidth = minOf((MIN_WINDOW_WIDTH_DP * dpiScale).roundToInt(), restoredBounds?.width ?: (rawW * dpiScale).roundToInt()),
                    minHeight = minOf((MIN_WINDOW_HEIGHT_DP * dpiScale).roundToInt(), restoredBounds?.height ?: (rawH * dpiScale).roundToInt()),
                )
            }.getOrNull()
        } else {
            null
        }
        val dcompNative = System.getProperty("compose.application.resources.dir")?.let { resources ->
            val candidate = Path.of(resources, "dcomp", if (isWindowsOs) "dcomp_host.dll" else "libdcomp_host.so")
            candidate.takeIf { Files.isRegularFile(it) }
        }
        val config = DirectCompositionConfig(
            widthDp = clamped?.let { (it.width / dpiScale).roundToInt() } ?: rawW,
            heightDp = clamped?.let { (it.height / dpiScale).roundToInt() } ?: rawH,
            x = clamped?.left ?: rawX,
            y = clamped?.top ?: rawY,
            appId = appId,
            nativeLibraryPath = dcompNative,
        )
        try {
            runDirectCompositionWindow(
                state = state,
                config = config,
                exceptionHandler = { err ->
                    DesktopLog.e("AppWindow", err) { "Unhandled UI frame exception" }
                },
                onCloseRequest = { reason -> onClose(reason) },
                onReady = { scope ->
                    applyMinSize(config.widthDp, config.heightDp, state.dpiScale)
                    applyNativeChrome(scope)
                    if (startHidden) {
                        state.isVisible = false
                    } else if (startFullscreen) {
                        if (isWindowsOs && monitorTarget != de.faserf.desktop.shell.MonitorTargetMode.CURRENT) {
                            runCatching {
                                de.faserf.desktop.shell.Win32MonitorSelector.moveWindowToTargetMonitor(
                                    scope.nativeSurfaceHandle,
                                    monitorTarget,
                                    rememberedPoint,
                                )
                            }
                        }
                        beforeFullscreen = WindowPlacementMode.Normal
                        restoresTo = WindowPlacementMode.Fullscreen
                        state.placementMode = WindowPlacementMode.Fullscreen
                    }
                    ready.complete(scope)
                },
            ) {
                slot.value()
                LaunchedEffect(Unit) {
                    snapshotFlow { state.dpiScale }.collect { scale ->
                        applyMinSize(config.widthDp, config.heightDp, scale)
                    }
                }
                LaunchedEffect(Unit) {
                    snapshotFlow { state.placementMode }
                        .filter { it != WindowPlacementMode.Minimized }
                        .collect { restoresTo = it }
                }
            }
        } finally {
            saveCurrentBounds()
            ready.completeExceptionally(IllegalStateException("AppWindow closed"))
            ended.countDown()
        }
    }

    private fun applyMinSize(widthDp: Int, heightDp: Int, scale: Float) {
        val safeScale = scale.coerceAtLeast(0.75f)
        runCatching {
            state.setMinMaxSizePx(
                (minOf(MIN_WINDOW_WIDTH_DP, widthDp) * safeScale).roundToInt(),
                (minOf(MIN_WINDOW_HEIGHT_DP, heightDp) * safeScale).roundToInt(),
            )
        }
    }

    private fun saveCurrentBounds() {
        if (!isWindowsOs || nativeWindowHandle == 0L) return
        runCatching { windowPlacement.saveOnClose() }
    }

    @Composable
    fun SyncDarkTitleBar(isDark: Boolean) {
        SideEffect {
            state.darkTitleBar = isDark
            if (ready.isDone && !ready.isCompletedExceptionally) {
                runCatching {
                    Win32DesktopChrome.setImmersiveDarkMode(ready.join().nativeSurfaceHandle, isDark)
                }
            }
        }
    }

    fun show() {
        ready.thenAccept { scope ->
            scope.runOnUiThread {
                if (closing) return@runOnUiThread
                state.isVisible = true
                if (state.placementMode == WindowPlacementMode.Minimized) {
                    state.placementMode = restoresTo
                }
                state.bringToFront()
                if (isWindowsOs) {
                    runCatching { Win32DesktopChrome.bringWindowToFront(scope.nativeSurfaceHandle) }
                }
            }
        }
    }

    fun hide() {
        ready.thenAccept { scope ->
            scope.runOnUiThread {
                if (!closing) state.isVisible = false
            }
        }
    }

    fun setFullscreen(
        enabled: Boolean,
        monitorTarget: de.faserf.desktop.shell.MonitorTargetMode = de.faserf.desktop.shell.MonitorTargetMode.CURRENT,
        rememberedPoint: Pair<Int, Int>? = null,
    ) {
        ready.thenAccept { scope ->
            scope.runOnUiThread {
                if (closing) return@runOnUiThread
                if (enabled) {
                    if (!isFullscreen) {
                        beforeFullscreen = state.placementMode
                            .takeIf { it == WindowPlacementMode.Maximized } ?: WindowPlacementMode.Normal
                    }
                    if (isWindowsOs && monitorTarget != de.faserf.desktop.shell.MonitorTargetMode.CURRENT) {
                        runCatching {
                            de.faserf.desktop.shell.Win32MonitorSelector.moveWindowToTargetMonitor(
                                scope.nativeSurfaceHandle,
                                monitorTarget,
                                rememberedPoint,
                            )
                        }
                    }
                    restoresTo = WindowPlacementMode.Fullscreen
                    state.placementMode = WindowPlacementMode.Fullscreen
                } else if (isFullscreen) {
                    restoresTo = beforeFullscreen
                    state.placementMode = beforeFullscreen
                }
            }
        }
    }

    fun captureCurrentWindowOrigin(): Pair<Int, Int>? {
        val hwnd = nativeWindowHandle
        if (!isWindowsOs || hwnd == 0L) return null
        return de.faserf.desktop.shell.Win32MonitorSelector.queryWindowOrigin(hwnd)
    }

    fun toggleFullscreen() {
        ready.thenAccept { scope ->
            scope.runOnUiThread {
                if (closing) return@runOnUiThread
                val enter = !isFullscreen
                if (enter) {
                    beforeFullscreen = state.placementMode
                        .takeIf { it == WindowPlacementMode.Maximized } ?: WindowPlacementMode.Normal
                }
                val mode = if (enter) WindowPlacementMode.Fullscreen else beforeFullscreen
                restoresTo = mode
                state.placementMode = mode
            }
        }
    }

    fun close() {
        closing = true
        ready.thenAccept { scope -> scope.runOnUiThread(state::close) }
    }

    private fun applyNativeChrome(scope: DirectCompositionWindowScope) {
        state.darkTitleBar = true
        if (isWindowsOs) {
            val hwnd = scope.nativeSurfaceHandle
            Win32DesktopChrome.applyWindows11Chrome(
                hwnd = hwnd,
                darkMode = true,
                corner = Win32WindowCorner.ROUND,
                backdrop = Win32BackdropType.MICA,
            )
            resolveBrandIconPath("${DesktopProjectIdentity.exeName}.ico")?.let { ico ->
                Win32DesktopChrome.setWindowIconFromIco(hwnd, ico)
            }
        }
        applyBgraIconFallback(scope)
    }

    private fun applyBgraIconFallback(scope: DirectCompositionWindowScope) {
        val png = AppWindow::class.java.getResource("/icons/icon-512.png") ?: AppWindow::class.java.getResource("/icons/${DesktopProjectIdentity.exeName}.png") ?: return
        Thread({
            runCatching {
                val image = Image.makeFromEncoded(png.readBytes())
                val info = ImageInfo(image.width, image.height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
                val bitmap = Bitmap().apply { allocPixels(info) }
                if (!image.readPixels(bitmap, 0, 0)) return@runCatching
                val pixels = bitmap.readPixels(info) ?: return@runCatching
                scope.runOnUiThread { if (!closing) state.setIconBgra(pixels, info.width, info.height) }
            }
        }, "shl-window-icon").apply { isDaemon = true }.start()
    }

    companion object {
        const val MIN_WINDOW_WIDTH_DP = 600
        const val MIN_WINDOW_HEIGHT_DP = 480
        private val PLACEMENT_REG_KEY: String = "Software\\FaserF\\${DesktopProjectIdentity.exeName}"
        private const val LEGACY_PLACEMENT_REG_KEY = "Software\\FaserF\\SmartHomeLauncher"

        internal fun loadSavedBounds(): PlacementRect? {
            if (!isWindowsOs) return null
            return runCatching {
                val snap = de.faserf.desktop.windows.WindowsWindowPlacement.saved(PLACEMENT_REG_KEY)
                    ?: de.faserf.desktop.windows.WindowsWindowPlacement.saved(LEGACY_PLACEMENT_REG_KEY)
                    ?: return null
                PlacementRect(snap.left, snap.top, snap.left + snap.width, snap.top + snap.height)
                    .takeIf { it.width >= MIN_WINDOW_WIDTH_DP && it.height >= MIN_WINDOW_HEIGHT_DP }
            }.getOrNull()
        }

        internal fun resolveBrandIconPath(fileName: String): Path? {
            System.getProperty("compose.application.resources.dir")?.let { resources ->
                val candidate = Path.of(resources, "icons", fileName)
                if (Files.isRegularFile(candidate)) return candidate
            }
            val devCandidate = Path.of("desktop", "app", "icons", fileName)
            if (Files.isRegularFile(devCandidate)) return devCandidate
            val localCandidate = Path.of("icons", fileName)
            if (Files.isRegularFile(localCandidate)) return localCandidate
            val resource = AppWindow::class.java.getResource("/icons/$fileName") ?: return null
            return runCatching {
                val target = DesktopCache.dataDirectory().resolve("icons").resolve(fileName)
                Files.createDirectories(target.parent)
                if (!Files.isRegularFile(target)) {
                    resource.openStream().use { input -> Files.copy(input, target) }
                }
                target
            }.getOrNull()
        }
    }
}

private object Win32WorkArea {
    class Fit(val widthDp: Int, val heightDp: Int, val x: Int, val y: Int)

    private const val SPI_GETWORKAREA = 0x0030
    private const val STYLE = 0x00CF0000
    private const val EX_STYLE = 0x00200000

    private val linker = Linker.nativeLinker()
    private val user32 = SymbolLookup.libraryLookup("user32", Arena.global())
    private val systemParametersInfoW = linker.downcallHandle(
        user32.find("SystemParametersInfoW").orElseThrow(),
        FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT),
    )
    private val getDpiForSystem = linker.downcallHandle(
        user32.find("GetDpiForSystem").orElseThrow(),
        FunctionDescriptor.of(JAVA_INT),
    )
    private val adjustWindowRectExForDpi = linker.downcallHandle(
        user32.find("AdjustWindowRectExForDpi").orElseThrow(),
        FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT),
    )

    fun dpiScale(): Float = ((getDpiForSystem.invokeExact() as Int) / 96f).coerceAtLeast(1f)

    fun fit(widthDp: Int, heightDp: Int): Fit = Arena.ofConfined().use { arena ->
        val work = arena.allocate(16L, 4L)
        check((systemParametersInfoW.invokeExact(SPI_GETWORKAREA, 0, work, 0) as Int) != 0)
        val left = work.get(JAVA_INT, 0L)
        val top = work.get(JAVA_INT, 4L)
        val right = work.get(JAVA_INT, 8L)
        val bottom = work.get(JAVA_INT, 12L)
        val dpi = getDpiForSystem.invokeExact() as Int
        val scale = dpi / 96f
        val frame = arena.allocate(16L, 4L)
        check((adjustWindowRectExForDpi.invokeExact(frame, STYLE, 0, EX_STYLE, dpi) as Int) != 0)
        val frameW = frame.get(JAVA_INT, 8L) - frame.get(JAVA_INT, 0L)
        val frameH = frame.get(JAVA_INT, 12L) - frame.get(JAVA_INT, 4L)
        val ratio = minOf(1f, (right - left - frameW) / (widthDp * scale), (bottom - top - frameH) / (heightDp * scale))
        val w = (widthDp * ratio).roundToInt()
        val h = (heightDp * ratio).roundToInt()
        val outerW = (w * scale).roundToInt() + frameW
        val outerH = (h * scale).roundToInt() + frameH
        Fit(w, h, left + (right - left - outerW) / 2, top + (bottom - top - outerH) / 2)
    }
}
