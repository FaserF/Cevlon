// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import androidx.media3.common.Player
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Explicit pause, stop, and resume transport helpers so external commands
 * (`MEDIA_STOP`, `media.pause`, `media.stop`, `media.play`) always drive the
 * underlying Media3 [androidx.media3.session.MediaController] even if UI state
 * drifted from the live player state.
 */
fun FaserfPlaybackController.pausePlayback() {
    val isLocal = _uiState.value.outputMode == PlaybackOutputMode.LOCAL_MEDIA3
    val mc = if (isLocal) mediaController else null
    val pos = if (isLocal && mc != null) mc.currentPosition.coerceAtLeast(0L) else progressClock.currentPositionMs()
    val dur = _uiState.value.durationMs
    val speed = _uiState.value.playbackSpeed
    val curUi = _uiState.updateAndGet { it.copy(isPlaying = false, positionMs = pos) }
    progressClock.update(pos, dur, false, speed)
    _positionMsFlow.value = pos
    drawSignal.invalidate()
    if (isLocal) {
        mc?.pause()
        savePersistentQueueSnapshot()
    }
    scope.launch { socket.sendCommand(JSONObject().put("action", "pause")) }
    if (curUi.togetherConnected) {
        curUi.track?.id?.let { togetherClient.sendSync(it, pos, false) }
    }
}

fun FaserfPlaybackController.stopPlayback() {
    playbackGuard.nextGeneration()
    pendingMediaLoad = null
    val isLocal = _uiState.value.outputMode == PlaybackOutputMode.LOCAL_MEDIA3
    val mc = if (isLocal) mediaController else null
    val dur = _uiState.value.durationMs
    val speed = _uiState.value.playbackSpeed
    val curUi = _uiState.updateAndGet { it.copy(isPlaying = false, positionMs = 0L) }
    progressClock.update(0L, dur, false, speed)
    _positionMsFlow.value = 0L
    drawSignal.invalidate()
    if (isLocal) {
        mc?.pause()
        mc?.stop()
        savePersistentQueueSnapshot()
    }
    scope.launch { socket.sendCommand(JSONObject().put("action", "pause")) }
    if (curUi.togetherConnected) {
        curUi.track?.id?.let { togetherClient.sendSync(it, 0L, false) }
    }
}

fun FaserfPlaybackController.resumePlayback() {
    val isLocal = _uiState.value.outputMode == PlaybackOutputMode.LOCAL_MEDIA3
    val mc = if (isLocal) mediaController else null
    val curUi = _uiState.updateAndGet { it.copy(isPlaying = true) }
    progressClock.update(curUi.positionMs, curUi.durationMs, true, curUi.playbackSpeed)
    drawSignal.invalidate()
    if (isLocal && mc != null) {
        if (mc.playbackState == Player.STATE_IDLE && mc.currentMediaItem != null) {
            mc.prepare()
        }
        mc.play()
    }
    scope.launch { socket.sendCommand(JSONObject().put("action", "play")) }
    if (curUi.togetherConnected) {
        curUi.track?.id?.let { togetherClient.sendSync(it, curUi.positionMs, true) }
    }
}
