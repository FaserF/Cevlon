// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import de.faserf.desktop.state.DesktopHotkeyConfig

/**
 * Converts a Compose [KeyEvent] into a normalized hotkey string like `CTRL+K`, `SPACE`, `J`,
 * `COMMA`, `PERIOD`, `LEFT_BRACKET`, or `RIGHT_BRACKET`.
 */
fun formatKeyCombo(event: KeyEvent): String? {
    if (event.type != KeyEventType.KeyDown) return null
    val nativeAwt = event.nativeKeyEvent as? java.awt.event.KeyEvent
    val cp = nativeAwt?.takeIf { it.keyChar != java.awt.event.KeyEvent.CHAR_UNDEFINED }?.keyChar
    return formatKeyComboParts(event.isCtrlPressed, event.isAltPressed, event.isShiftPressed, cp, event.key, nativeAwt?.isAltGraphDown == true)
}

internal fun formatKeyComboParts(
    isCtrl: Boolean,
    isAlt: Boolean,
    isShift: Boolean,
    keyChar: Char?,
    key: Key,
    isAltGraph: Boolean = false,
): String? {
    if ((isAltGraph || (isCtrl && isAlt)) && (keyChar == '{' || keyChar == '}')) return null
    val isAltGr = (isAltGraph || (isCtrl && isAlt)) && (keyChar == '[' || keyChar == ']')
    val keyName = when (keyChar) {
        '[' -> "LEFT_BRACKET"
        ']' -> "RIGHT_BRACKET"
        else -> keyToName(key)
    } ?: return null
    return buildString {
        if (!isAltGr && isCtrl) append("CTRL+")
        if (!isAltGr && isAlt) append("ALT+")
        if (isShift && keyChar != '[' && keyChar != ']') append("SHIFT+")
        append(keyName)
    }
}

internal fun keyToName(key: Key): String? = when (key) {
    Key.Spacebar -> "SPACE"
    Key.DirectionLeft -> "LEFT"
    Key.DirectionRight -> "RIGHT"
    Key.DirectionUp -> "UP"
    Key.DirectionDown -> "DOWN"
    Key.Escape -> "ESCAPE"
    Key.Enter, Key.NumPadEnter -> "ENTER"
    Key.MoveHome -> "HOME"
    Key.MoveEnd -> "END"
    Key.PageUp -> "PAGE_UP"
    Key.PageDown -> "PAGE_DOWN"
    Key.Comma -> "COMMA"
    Key.Period -> "PERIOD"
    Key.LeftBracket -> "LEFT_BRACKET"
    Key.RightBracket -> "RIGHT_BRACKET"
    Key.Tab -> "TAB"
    Key.Slash -> "SLASH"
    Key.A -> "A"; Key.B -> "B"; Key.C -> "C"; Key.D -> "D"; Key.E -> "E"
    Key.F -> "F"; Key.G -> "G"; Key.H -> "H"; Key.I -> "I"; Key.J -> "J"
    Key.K -> "K"; Key.L -> "L"; Key.M -> "M"; Key.N -> "N"; Key.O -> "O"
    Key.P -> "P"; Key.Q -> "Q"; Key.R -> "R"; Key.S -> "S"; Key.T -> "T"
    Key.U -> "U"; Key.V -> "V"; Key.W -> "W"; Key.X -> "X"; Key.Y -> "Y"; Key.Z -> "Z"
    Key.Zero -> "0"; Key.One -> "1"; Key.Two -> "2"; Key.Three -> "3"; Key.Four -> "4"
    Key.Five -> "5"; Key.Six -> "6"; Key.Seven -> "7"; Key.Eight -> "8"; Key.Nine -> "9"
    Key.F1 -> "F1"; Key.F2 -> "F2"; Key.F3 -> "F3"; Key.F4 -> "F4"
    Key.F5 -> "F5"; Key.F6 -> "F6"; Key.F7 -> "F7"; Key.F8 -> "F8"
    Key.F9 -> "F9"; Key.F10 -> "F10"; Key.F11 -> "F11"; Key.F12 -> "F12"
    else -> null
}

/**
 * Returns `true` for shortcuts safe to intercept in `onPreviewKeyEvent` before focused text fields
 * (`CTRL+`, `ALT+`, `ESCAPE`, and `F1`-`F12`). Unmodified `SPACE`, letters, digits, and arrow keys
 * MUST only be handled in bubble-phase `onKeyEvent` so text input and cursor navigation work normally.
 */
internal fun isPreviewPhaseHotkey(combo: String): Boolean {
    val norm = combo.trim().uppercase()
    if (norm.contains("CTRL+") || norm.contains("ALT+")) return true
    if (norm == "ESCAPE") return true
    return norm.matches(Regex("^F([1-9]|1[0-2])$"))
}

/**
 * Resolves a normalized combo to a logical global shell hotkey action ID, or null if unbound.
 */
fun resolveHotkeyAction(combo: String, config: DesktopHotkeyConfig): String? {
    val norm = combo.trim().uppercase()
    return when (norm) {
        "F11" -> "toggleFullscreen"
        "CTRL+SLASH", "SHIFT+SLASH" -> "openShortcuts"
        "ALT+LEFT" -> "navBack"
        "ALT+RIGHT" -> "navForward"
        config.playPause.uppercase() -> "playPause"
        config.toggleFullscreen.uppercase() -> "toggleFullscreen"
        config.seekBackward.uppercase() -> "seekBackward"
        config.seekForward.uppercase() -> "seekForward"
        config.volumeUp.uppercase() -> "volumeUp"
        config.volumeDown.uppercase() -> "volumeDown"
        config.toggleMute.uppercase() -> "toggleMute"
        config.back.uppercase() -> "back"
        config.openSearch.uppercase() -> "openSearch"
        config.openSettings.uppercase() -> "openSettings"
        config.toggleTvMode.uppercase() -> "toggleTvMode"
        config.toggleCast.uppercase() -> "toggleCast"
        else -> null
    }
}

/**
 * Resolves media-player-specific shortcuts active while [DesktopPlayerOverlay] is visible:
 * `J/K/L` (seek -10s / play-pause / seek +10s), `SPACE`, `,/.` (frame step), `[/]` (speed),
 * `S` (cycle subtitle), `F` (fullscreen), `M` (mute), `I` (stats), `P` (PiP), `A`/`B` (A-B loop),
 * `V` (Audio/Video toggle), `Z`/`X` (subtitle delay), `CTRL+Z`/`CTRL+X` (audio delay).
 */
fun resolvePlayerOverlayAction(combo: String, config: DesktopHotkeyConfig = DesktopHotkeyConfig()): String? {
    val norm = combo.trim().uppercase()
    return when (norm) {
        "J" -> "seekBack10"
        "K", config.playPause.uppercase() -> "playPause"
        "L" -> "seekForward10"
        "COMMA" -> "frameBack"
        "PERIOD" -> "frameForward"
        "LEFT_BRACKET" -> "speedDown"
        "RIGHT_BRACKET" -> "speedUp"
        "S" -> "cycleSubtitles"
        "F", config.toggleFullscreen.uppercase() -> "toggleFullscreen"
        "M", config.toggleMute.uppercase() -> "toggleMute"
        "I" -> "toggleStats"
        "P" -> "togglePip"
        "A" -> "setAbLoopA"
        "B" -> "setAbLoopB"
        "V" -> "toggleAudioVideo"
        "Z" -> "subDelayDown"
        "X" -> "subDelayUp"
        "CTRL+Z" -> "audioDelayDown"
        "CTRL+X" -> "audioDelayUp"
        "LEFT" -> "seekBack5"
        "RIGHT" -> "seekForward5"
        "UP" -> "volumeUp"
        "DOWN" -> "volumeDown"
        "ESCAPE" -> "closePlayer"
        else -> resolveHotkeyAction(norm, config)
    }
}
