package de.faserf.cinema.engine.mpv

/** Lifecycle event hooks emitted by [MpvPlayerEngine] for diagnostics and telemetry. */
interface MpvEngineEvents {
    fun onStarted() {}
    fun onLoad() {}
    fun onLoadfile() {}
    fun onFileOpened(loadId: Long) {}
    fun onPlaying() {}
    fun onAudioState(state: AudioState) {}
    fun onDecodeStallFail() {}
    fun onLogError(prefix: String, redactedText: String) {}
    fun onReleased() {}
    fun onTerminate() {}
}
