// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.windows.GamepadButton
import de.faserf.desktop.windows.GamepadEvents
import de.faserf.desktop.windows.XInputGamepads
import de.faserf.tvshell.AdaptiveUiMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.Robot
import java.awt.event.KeyEvent

/** Dispatches a synthetic Enter key press for Gamepad A confirm actions. */
internal fun dispatchGamepadConfirmKey() {
    runCatching {
        val robot = Robot()
        robot.keyPress(KeyEvent.VK_ENTER)
        robot.keyRelease(KeyEvent.VK_ENTER)
    }
}

/**
 * Pure policy helper for deciding whether Desktop mode should auto-switch into Cast-Only Ambient mode.
 */
internal fun shouldAutoEnterCastOnly(
    idleAutoCastMinutes: Int,
    idleMs: Long,
    isPlaybackActive: Boolean,
): Boolean = idleAutoCastMinutes > 0 && !isPlaybackActive && idleMs >= idleAutoCastMinutes * 60_000L

@Composable
internal fun DesktopIdleAutoCastEffect(
    idleMinutes: Int,
    isPlaybackActive: Boolean,
    lastActivityMsProvider: () -> Long,
    controller: DesktopAppController,
) {
    LaunchedEffect(idleMinutes, isPlaybackActive) {
        if (idleMinutes <= 0) return@LaunchedEffect
        while (true) {
            delay(15_000L)
            val idleMs = System.currentTimeMillis() - lastActivityMsProvider()
            if (shouldAutoEnterCastOnly(idleMinutes, idleMs, isPlaybackActive)) {
                controller.updatePreferences { it.copy(castOnlyMode = true) }
                controller.setUiMode(AdaptiveUiMode.TV)
                break
            }
        }
    }
}

@Composable
internal fun DesktopGamepadHandler(
    scope: CoroutineScope,
    focusManager: FocusManager,
    onBack: () -> Unit,
    onPlayPause: () -> Unit,
    onConfirm: () -> Unit = ::dispatchGamepadConfirmKey,
) {
    DisposableEffect(Unit) {
        val isWin = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
        val gamepads = if (isWin) {
            XInputGamepads(object : GamepadEvents {
                override fun button(button: GamepadButton, down: Boolean) {
                    if (!down) return
                    scope.launch {
                        when (button) {
                            GamepadButton.DPAD_UP -> focusManager.moveFocus(FocusDirection.Up)
                            GamepadButton.DPAD_DOWN -> focusManager.moveFocus(FocusDirection.Down)
                            GamepadButton.DPAD_LEFT -> focusManager.moveFocus(FocusDirection.Left)
                            GamepadButton.DPAD_RIGHT -> focusManager.moveFocus(FocusDirection.Right)
                            GamepadButton.A -> onConfirm()
                            GamepadButton.B, GamepadButton.BACK -> onBack()
                            GamepadButton.Y, GamepadButton.START -> onPlayPause()
                            else -> Unit
                        }
                    }
                }
                override fun stick(x: Float, y: Float) = Unit
                override fun disconnected() = Unit
            }).apply { resume() }
        } else {
            null
        }
        onDispose { gamepads?.close() }
    }
}
