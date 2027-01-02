// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import de.faserf.desktop.linux.LinuxPlatform

/**
 * Cross-platform Compose Desktop Skiko host window used on Linux TV OS (Wayland / `cage` / XWayland)
 * where Windows DirectComposition (`compose-dcomp`) is not applicable.
 */
internal class LinuxAppWindow(
    private val initialTitle: String = DesktopProjectIdentity.displayName,
    private val startFullscreen: Boolean = false,
) {
    private var fullscreen by mutableStateOf(startFullscreen)
    private var onCloseCallback: () -> Unit = {}

    fun toggleFullscreen() {
        fullscreen = !fullscreen
    }

    fun setOnClose(cb: () -> Unit) {
        onCloseCallback = cb
    }

    fun run(content: @Composable () -> Unit) {
        if (LinuxPlatform.shouldUseOpenGlFallback() && System.getProperty("skiko.renderApi") == null) {
            System.setProperty("skiko.renderApi", "OPENGL")
        }
        application(exitProcessOnExit = false) {
            val winState = WindowState(
                placement = if (fullscreen) WindowPlacement.Fullscreen else WindowPlacement.Floating,
                width = 1280.dp,
                height = 780.dp,
            )
            Window(
                onCloseRequest = {
                    onCloseCallback()
                    exitApplication()
                },
                title = initialTitle,
                undecorated = fullscreen,
                state = winState,
            ) {
                window.minimumSize = java.awt.Dimension(960, 600)
                content()
            }
        }
    }
}
