// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.tv

import android.view.KeyEvent

/**
 * Pure JVM-testable D-pad and media remote key actions for 10-foot Android TV players.
 */
enum class TvPlayerKeyAction {
    TOGGLE_PLAY_PAUSE,
    PLAY,
    PAUSE,
    STOP,
    SEEK_BACKWARD,
    SEEK_FORWARD,
    PREVIOUS_ITEM,
    NEXT_ITEM,
    SHOW_OSD,
    TOGGLE_SIDE_DRAWER,
    CHANNEL_UP,
    CHANNEL_DOWN,
    BACK,
    NONE,
}

/**
 * Maps an Android TV remote [keyCode] to a deterministic [TvPlayerKeyAction].
 * When [osdVisible] is true, D-pad directional keys are left unconsumed (`NONE`) so
 * Compose 2D focus navigation moves across transport controls smoothly.
 */
fun mapTvPlayerKeyEvent(
    keyCode: Int,
    osdVisible: Boolean,
    isLive: Boolean = false,
): TvPlayerKeyAction = when (keyCode) {
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> TvPlayerKeyAction.TOGGLE_PLAY_PAUSE
    KeyEvent.KEYCODE_MEDIA_PLAY -> TvPlayerKeyAction.PLAY
    KeyEvent.KEYCODE_MEDIA_PAUSE -> TvPlayerKeyAction.PAUSE
    KeyEvent.KEYCODE_MEDIA_STOP -> TvPlayerKeyAction.STOP
    KeyEvent.KEYCODE_MEDIA_REWIND -> TvPlayerKeyAction.SEEK_BACKWARD
    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> TvPlayerKeyAction.SEEK_FORWARD
    KeyEvent.KEYCODE_MEDIA_PREVIOUS -> TvPlayerKeyAction.PREVIOUS_ITEM
    KeyEvent.KEYCODE_MEDIA_NEXT -> TvPlayerKeyAction.NEXT_ITEM
    KeyEvent.KEYCODE_MENU -> TvPlayerKeyAction.TOGGLE_SIDE_DRAWER
    KeyEvent.KEYCODE_CHANNEL_UP -> if (isLive) TvPlayerKeyAction.CHANNEL_UP else TvPlayerKeyAction.NEXT_ITEM
    KeyEvent.KEYCODE_CHANNEL_DOWN -> if (isLive) TvPlayerKeyAction.CHANNEL_DOWN else TvPlayerKeyAction.PREVIOUS_ITEM
    KeyEvent.KEYCODE_BACK -> TvPlayerKeyAction.BACK
    KeyEvent.KEYCODE_DPAD_CENTER,
    KeyEvent.KEYCODE_ENTER,
    KeyEvent.KEYCODE_DPAD_UP,
    KeyEvent.KEYCODE_DPAD_DOWN,
    -> if (!osdVisible) TvPlayerKeyAction.SHOW_OSD else TvPlayerKeyAction.NONE
    KeyEvent.KEYCODE_DPAD_LEFT -> if (!osdVisible) TvPlayerKeyAction.SEEK_BACKWARD else TvPlayerKeyAction.NONE
    KeyEvent.KEYCODE_DPAD_RIGHT -> if (!osdVisible) TvPlayerKeyAction.SEEK_FORWARD else TvPlayerKeyAction.NONE
    else -> TvPlayerKeyAction.NONE
}

/** 10-foot Android TV typography and focus-scale constants shared by player HUDs and unit tests. */
object TvPlayerHudTokens {
    const val TITLE_SP = 34f
    const val ARTIST_SP = 20f
    const val LYRICS_MIN_SP = 16f
    const val CONTROL_LABEL_MIN_SP = 14f
    const val FOCUS_TARGET_MIN_DP = 48
    const val FOCUS_SCALE = 1.08f
    const val FOCUS_BORDER_DP = 2f
}
