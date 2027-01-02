// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import com.sun.jna.Native
import de.faserf.desktop.DesktopLog
import java.awt.Canvas
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout

/** `true` when hosted by native `compose-dcomp-host`, where Skiko's AWT `LocalInteropContainer` is absent. */
internal val LocalDirectCompositionHost = staticCompositionLocalOf { false }

/** Native parent Win32 `HWND` supplied by `compose-dcomp-host` (`0L` off Windows or headless). */
internal val LocalDirectCompositionNativeHandle = staticCompositionLocalOf { 0L }

/**
 * Pure JDK 25 FFM Win32 child `HWND` host for embedding `libmpv` inside a `compose-dcomp` window.
 * Creates a `WS_CHILD | WS_VISIBLE | WS_CLIPSIBLINGS` static child window parented to [parentHwnd],
 * syncs bounds from Compose layout coordinates, and destroys it on dispose. Safe no-op off Windows.
 */
@Composable
internal fun DirectCompositionMpvChildHost(
    parentHwnd: Long,
    modifier: Modifier = Modifier,
    onHwndReady: (Long) -> Unit,
) {
    val isWindows = remember { System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true) }
    var childHwnd by remember(parentHwnd) { mutableStateOf(0L) }
    DisposableEffect(parentHwnd, isWindows) {
        val created = if (isWindows && parentHwnd != 0L) Win32ChildSurface.create(parentHwnd) else 0L
        childHwnd = created
        if (created != 0L) {
            DesktopLog.i("DirectCompositionMpvChildHost") { "Created child Win32 HWND=$created (parent=$parentHwnd)" }
            onHwndReady(created)
        }
        onDispose {
            if (created != 0L) {
                Win32ChildSurface.destroy(created)
                childHwnd = 0L
            }
        }
    }
    Box(
        modifier = if (isWindows && childHwnd != 0L) {
            modifier.onGloballyPositioned { coords ->
                val pos = coords.positionInWindow()
                val sz = coords.size
                if (sz.width > 0 && sz.height > 0) {
                    Win32ChildSurface.move(childHwnd, pos.x.toInt(), pos.y.toInt(), sz.width, sz.height)
                }
            }
        } else {
            modifier
        },
    )
}

private object Win32ChildSurface {
    private const val WS_CHILD = 0x40000000
    private const val WS_VISIBLE = 0x10000000
    private const val WS_CLIPSIBLINGS = 0x04000000
    private const val SWP_NOZORDER = 0x0004
    private const val SWP_NOACTIVATE = 0x0010

    private val linker = Linker.nativeLinker()
    private val user32 by lazy { runCatching { SymbolLookup.libraryLookup("user32", Arena.global()) }.getOrNull() }
    private val kernel32 by lazy { runCatching { SymbolLookup.libraryLookup("kernel32", Arena.global()) }.getOrNull() }
    private val createWindowExW by lazy {
        user32?.find("CreateWindowExW")?.orElse(null)?.let {
            linker.downcallHandle(
                it,
                FunctionDescriptor.of(
                    ValueLayout.ADDRESS,
                    ValueLayout.JAVA_INT,
                    ValueLayout.ADDRESS,
                    ValueLayout.ADDRESS,
                    ValueLayout.JAVA_INT,
                    ValueLayout.JAVA_INT,
                    ValueLayout.JAVA_INT,
                    ValueLayout.JAVA_INT,
                    ValueLayout.JAVA_INT,
                    ValueLayout.ADDRESS,
                    ValueLayout.ADDRESS,
                    ValueLayout.ADDRESS,
                    ValueLayout.ADDRESS,
                ),
            )
        }
    }
    private val setWindowPos by lazy {
        user32?.find("SetWindowPos")?.orElse(null)?.let {
            linker.downcallHandle(
                it,
                FunctionDescriptor.of(
                    ValueLayout.JAVA_INT,
                    ValueLayout.ADDRESS,
                    ValueLayout.ADDRESS,
                    ValueLayout.JAVA_INT,
                    ValueLayout.JAVA_INT,
                    ValueLayout.JAVA_INT,
                    ValueLayout.JAVA_INT,
                    ValueLayout.JAVA_INT,
                ),
            )
        }
    }
    private val destroyWindow by lazy {
        user32?.find("DestroyWindow")?.orElse(null)?.let {
            linker.downcallHandle(it, FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS))
        }
    }
    private val getModuleHandleW by lazy {
        kernel32?.find("GetModuleHandleW")?.orElse(null)?.let {
            linker.downcallHandle(it, FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS))
        }
    }

    fun create(parentHwnd: Long): Long = runCatching {
        val create = createWindowExW ?: return 0L
        val getMod = getModuleHandleW ?: return 0L
        Arena.ofConfined().use { arena ->
            val clsBytes = "STATIC\u0000".toByteArray(Charsets.UTF_16LE)
            val clsSeg = arena.allocate(clsBytes.size.toLong(), 2L).apply { copyFrom(MemorySegment.ofArray(clsBytes)) }
            val hInst = getMod.invokeExact(MemorySegment.NULL) as MemorySegment
            val hwnd = create.invokeExact(
                0,
                clsSeg,
                MemorySegment.NULL,
                WS_CHILD or WS_VISIBLE or WS_CLIPSIBLINGS,
                0, 0, 1, 1,
                MemorySegment.ofAddress(parentHwnd),
                MemorySegment.NULL,
                hInst,
                MemorySegment.NULL,
            ) as MemorySegment
            hwnd.address()
        }
    }.getOrDefault(0L)

    fun move(hwnd: Long, x: Int, y: Int, w: Int, h: Int) {
        val fn = setWindowPos ?: return
        runCatching {
            fn.invokeExact(
                MemorySegment.ofAddress(hwnd),
                MemorySegment.NULL,
                x, y, w.coerceAtLeast(1), h.coerceAtLeast(1),
                SWP_NOZORDER or SWP_NOACTIVATE,
            ) as Int
        }
    }

    fun destroy(hwnd: Long) {
        val fn = destroyWindow ?: return
        runCatching { fn.invokeExact(MemorySegment.ofAddress(hwnd)) as Int }
    }
}

internal fun resolveNativeCanvasHwnd(canvas: Canvas): Long = runCatching {
    if (!canvas.isDisplayable) 0L else Native.getComponentID(canvas)
}.getOrDefault(0L)

@Composable
internal fun EmbeddedMpvVideoPlane(
    modifier: Modifier = Modifier,
    onHwndReady: (Long) -> Unit,
) {
    if (LocalDirectCompositionHost.current) return
    var reportedHwnd by remember { mutableStateOf(0L) }
    val canvas = remember {
        object : Canvas() {
            override fun addNotify() {
                super.addNotify()
                val hwnd = resolveNativeCanvasHwnd(this)
                if (hwnd != 0L && hwnd != reportedHwnd) {
                    reportedHwnd = hwnd
                    DesktopLog.i("EmbeddedMpvVideoPlane") { "Attached native video HWND=$hwnd" }
                    onHwndReady(hwnd)
                }
            }
        }.apply {
            background = java.awt.Color.BLACK
            addComponentListener(
                object : ComponentAdapter() {
                    override fun componentShown(e: ComponentEvent?) {
                        val hwnd = resolveNativeCanvasHwnd(this@apply)
                        if (hwnd != 0L && hwnd != reportedHwnd) {
                            reportedHwnd = hwnd
                            onHwndReady(hwnd)
                        }
                    }
                },
            )
        }
    }
    DisposableEffect(canvas) {
        onDispose { reportedHwnd = 0L }
    }
    SwingPanel(
        modifier = modifier,
        background = Color.Black,
        factory = { canvas },
    )
}
