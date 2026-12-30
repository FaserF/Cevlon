// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import de.faserf.designsystem.media.ExpressiveLyricLine
import de.faserf.designsystem.media.ExpressiveLyricWord
import de.faserf.mediacore.engine.ReplayGainMode
import de.faserf.mediacore.lyrics.LyricVoice
import de.faserf.mediacore.lyrics.WordByWordLyricsParser
import de.faserf.mediacore.queue.FisherYatesShuffleOrder
import de.faserf.mediahub.service.UsbDacAndHapticsBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

private val statsStoreCache = ConcurrentHashMap<Int, LocalMusicStatsAndBookmarksStore>()
private val usbBridgeCache = ConcurrentHashMap<Int, UsbDacAndHapticsBridge>()

fun FaserfPlaybackController.rhythmStore(): LocalMusicStatsAndBookmarksStore =
    statsStoreCache.getOrPut(appContext.hashCode()) { LocalMusicStatsAndBookmarksStore(appContext) }

fun FaserfPlaybackController.usbHapticsBridge(): UsbDacAndHapticsBridge =
    usbBridgeCache.getOrPut(appContext.hashCode()) { UsbDacAndHapticsBridge(appContext) }

fun FaserfPlaybackController.refreshSignalPath() {
    val cur = _uiState.value
    val hasEq = cur.eqPreset.bands.any { kotlin.math.abs(it.gainDb) > 0.1f }
    val hasRg = cur.replayGainMode != ReplayGainMode.OFF || cur.adaptiveDrcEnabled
    val hasDsp = cur.audioLab.vocalSuppress || cur.audioLab.reverbMix > 0.05f || cur.audioLab.crossfeed > 0.05f
    val codec = cur.codecBadge.substringBefore("·").trim().ifBlank { "AAC" }
    val report = usbHapticsBridge().evaluateSignalPath(
        sourceCodec = codec,
        sourceSampleRateHz = 48_000,
        sourceBitDepth = if (codec.contains("FLAC", true)) 24 else 16,
        sourceChannels = 2,
        hasActiveEq = hasEq,
        hasActiveReplayGain = hasRg,
        hasActiveOtherDsp = hasDsp,
        playbackSpeed = cur.playbackSpeed,
        bitPerfectRequested = cur.usbBitPerfectPreferred,
    )
    val trackId = cur.track?.id.orEmpty()
    val store = rhythmStore()
    val bookmarks = store.bookmarksForTrack(trackId)
    val savedLyricsOffset = if (trackId.isNotBlank()) store.getLyricsOffsetMs(trackId) else null
    val statsSummary = store.summary()
    val (diagGen, diagRows) = de.faserf.mediahub.service.FaserfMediaLibraryService.currentDiagnosticsSnapshot()
    _uiState.update { state ->
        val applyDiag = diagGen > state.diagnosticsGen
        val sameTrack = state.track?.id.orEmpty() == trackId
        state.copy(
            signalPathReport = report,
            activeTrackBookmarks = if (sameTrack) bookmarks else state.activeTrackBookmarks,
            lyricsOffsetMs = if (sameTrack) (savedLyricsOffset ?: state.lyricsOffsetMs) else state.lyricsOffsetMs,
            localStatsSummary = statsSummary,
            diagnosticsRows = if (applyDiag) diagRows else state.diagnosticsRows,
            diagnosticsGen = if (applyDiag) diagGen else state.diagnosticsGen,
        )
    }
}

fun FaserfPlaybackController.updateBeatEnergy(energy: Float) {
    val clamped = energy.coerceIn(0f, 1f)
    val cur = _uiState.value
    if (kotlin.math.abs(cur.beatEnergy - clamped) > 0.03f) {
        _uiState.value = cur.copy(beatEnergy = clamped)
    }
}

fun FaserfPlaybackController.updateDiagnosticsRows(rows: List<Pair<String, String>>, gen: Long) {
    _uiState.update { cur ->
        if (gen < cur.diagnosticsGen) cur
        else if (gen == cur.diagnosticsGen && cur.diagnosticsRows == rows) cur
        else cur.copy(diagnosticsRows = rows, diagnosticsGen = gen)
    }
}

fun FaserfPlaybackController.pushRhythmDspState() {
    val ui = _uiState.value
    val targetLufs = when (ui.audioLab.lufsTarget) {
        -18 -> -18f
        -11 -> -11f
        else -> -14f
    }
    val trackTags = de.faserf.mediacore.engine.ReplayGainTags(
        trackGainDb = if (ui.audioLab.lufsTarget != 0) (targetLufs - (-14f)).toDouble() else 0.0,
    )
    val rgLinear = de.faserf.mediacore.engine.ReplayGainCalculator.computeLinearGain(
        tags = trackTags,
        mode = ui.replayGainMode,
    )
    sendRhythmDspCommand(
        mediaController = mediaController,
        replayGainLinear = rgLinear,
        adaptiveDrcEnabled = ui.adaptiveDrcEnabled,
        monoFoldEnabled = ui.audioLab.dspSceneId.equals("mono_fold", ignoreCase = true) || ui.audioLab.stereoWidth <= 0.05f,
        bassBoostDb = 0f,
        hapticsEnabled = ui.musicHapticsEnabled,
        surroundDownmixEnabled = ui.surroundDownmixEnabled,
        sampleRateCapHz = ui.sampleRateCapHz,
    )
}

fun FaserfPlaybackController.setReplayGainMode(mode: ReplayGainMode) {
    _uiState.value = _uiState.value.copy(replayGainMode = mode, statusMessage = "ReplayGain: ${mode.label}")
    pushRhythmDspState()
    refreshSignalPath()
}

fun FaserfPlaybackController.setAdaptiveDrcEnabled(enabled: Boolean) {
    _uiState.value = _uiState.value.copy(adaptiveDrcEnabled = enabled, statusMessage = if (enabled) "Adaptive DRC ON" else "Adaptive DRC OFF")
    pushRhythmDspState()
    refreshSignalPath()
}

fun FaserfPlaybackController.setMusicHapticsEnabled(enabled: Boolean) {
    _uiState.value = _uiState.value.copy(musicHapticsEnabled = enabled, statusMessage = if (enabled) "Music Haptics ON" else "Music Haptics OFF")
    pushRhythmDspState()
}

fun FaserfPlaybackController.setUsbBitPerfectPreferred(enabled: Boolean) {
    _uiState.value = _uiState.value.copy(usbBitPerfectPreferred = enabled)
    refreshSignalPath()
}

fun FaserfPlaybackController.setSurroundDownmixEnabled(enabled: Boolean) {
    _uiState.value = _uiState.value.copy(surroundDownmixEnabled = enabled)
    pushRhythmDspState()
    refreshSignalPath()
}

fun FaserfPlaybackController.setSampleRateCapHz(capHz: Int) {
    _uiState.value = _uiState.value.copy(sampleRateCapHz = capHz.coerceAtLeast(0))
    pushRhythmDspState()
    refreshSignalPath()
}

fun FaserfPlaybackController.buildOfflineDailyMix(limit: Int = 25): List<de.faserf.mediacore.sync.PlaybackTrack> {
    val cur = _uiState.value
    val pool = (cur.libraryTracks + cur.serverMusic.tracks).distinctBy { it.id }
    val candidates = pool.map { t ->
        de.faserf.mediacore.playlist.SmartTrackCandidate(
            id = t.id, title = t.title, artist = t.artist, source = t.source,
            durationMs = t.durationMs, liked = t.id in cur.likedTrackIds,
        )
    }
    val day = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR)
    val picked = de.faserf.mediacore.playlist.DailyMixGenerator.buildDailyMix(candidates, day, limit)
    val byId = pool.associateBy { it.id }
    return picked.mapNotNull { byId[it.id] }
}

fun FaserfPlaybackController.scanDuplicateTracks(): List<de.faserf.mediacore.playlist.DuplicateTrackGroup> {
    val cur = _uiState.value
    val pool = (cur.libraryTracks + cur.serverMusic.tracks)
    val candidates = pool.map { t ->
        de.faserf.mediacore.playlist.SmartTrackCandidate(
            id = t.id, title = t.title, artist = t.artist, source = t.source,
            durationMs = t.durationMs, liked = t.id in cur.likedTrackIds,
        )
    }
    val groups = de.faserf.mediacore.playlist.DuplicateTrackFinder.findDuplicateGroups(candidates)
    _uiState.value = cur.copy(duplicateGroupCount = groups.size)
    return groups
}

fun FaserfPlaybackController.savePersistentQueueSnapshot() {
    val cur = _uiState.value
    val ids = cur.queue.map { it.id }.filter { it.isNotBlank() }
    val idx = cur.track?.id?.let { id -> ids.indexOf(id) } ?: 0
    rhythmStore().saveQueueSnapshot(ids, idx.coerceAtLeast(0), progressClock.currentPositionMs())
}

fun FaserfPlaybackController.exportMusicBackupJson(): String = rhythmStore().exportBackupJson()
fun FaserfPlaybackController.importMusicBackupJson(raw: String): Boolean = rhythmStore().importBackupJson(raw)

fun FaserfPlaybackController.addCurrentTrackBookmark(note: String = "") {
    val track = _uiState.value.track ?: return
    val pos = progressClock.currentPositionMs().coerceAtLeast(0L)
    rhythmStore().addBookmark(track.id, track.title, pos, note)
    _uiState.value = _uiState.value.copy(
        activeTrackBookmarks = rhythmStore().bookmarksForTrack(track.id),
        statusMessage = "Bookmarked ${pos / 1000}s",
    )
}

fun FaserfPlaybackController.deleteTrackBookmark(id: String) {
    val trackId = _uiState.value.track?.id.orEmpty()
    rhythmStore().removeBookmark(id)
    _uiState.value = _uiState.value.copy(activeTrackBookmarks = rhythmStore().bookmarksForTrack(trackId))
}

fun FaserfPlaybackController.adjustLyricsOffsetBy(deltaMs: Long) {
    val trackId = _uiState.value.track?.id.orEmpty()
    val next = rhythmStore().setLyricsOffsetMs(trackId, _uiState.value.lyricsOffsetMs + deltaMs)
    _uiState.value = _uiState.value.copy(lyricsOffsetMs = next)
}

fun FaserfPlaybackController.parseAndStoreWordByWordLyrics(rawLrcOrTtml: String) {
    val parsed = WordByWordLyricsParser.parse(rawLrcOrTtml).map { line ->
        ExpressiveLyricLine(
            startMs = line.startMs,
            endMs = line.endMs,
            text = line.text,
            words = line.words.map { w -> ExpressiveLyricWord(w.text, w.startMs, w.endMs) },
            isDuet = line.voice == LyricVoice.DUET,
            isBacking = line.voice == LyricVoice.BACKING,
        )
    }
    if (parsed.isNotEmpty()) {
        _uiState.value = _uiState.value.copy(wordByWordLines = parsed)
    }
}

fun FaserfPlaybackController.shuffleQueueBiasFree() {
    val cur = _uiState.value
    if (cur.queue.size <= 1) return
    val anchorIdx = cur.track?.id?.let { id -> cur.queue.indexOfFirst { it.id == id } } ?: 0
    val order = FisherYatesShuffleOrder.create(cur.queue.size, anchorIndex = anchorIdx).toOrderList()
    val shuffled = order.mapNotNull { cur.queue.getOrNull(it) }
    _uiState.value = cur.copy(queue = shuffled, shuffle = true, statusMessage = "Queue shuffled (Fisher-Yates)")
}

fun FaserfPlaybackController.recordAndSyncLocalPlay(listenedMs: Long) {
    val track = _uiState.value.track ?: return
    val store = rhythmStore()
    store.recordPlay(track.id, track.title, track.artist, listenedMs)
    _uiState.value = _uiState.value.copy(localStatsSummary = store.summary())
    val hub = configStore.current.mediaHubUrl.trimEnd('/')
    val token = configStore.current.mediaHubToken
    if (hub.isBlank() || token.isBlank()) return
    val pending = store.drainUnsyncedEvents()
    if (pending.isEmpty()) return
    scope.launch(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().put(
                "events",
                JSONArray().apply {
                    pending.forEach { ev ->
                        put(
                            JSONObject()
                                .put("event_id", ev.eventId)
                                .put("track_id", ev.trackId)
                                .put("title", ev.title)
                                .put("artist", ev.artist)
                                .put("listened_sec", ev.listenedMs / 1000.0)
                                .put("timestamp", ev.timestampMs / 1000.0),
                        )
                    }
                },
            )
            val conn = (URL("$hub/api/v1/music/stats/sync").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 5_000
                readTimeout = 10_000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $token")
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode in 200..299) {
                store.markEventsSynced(pending.map { it.eventId })
            }
            conn.disconnect()
        }
    }
}
