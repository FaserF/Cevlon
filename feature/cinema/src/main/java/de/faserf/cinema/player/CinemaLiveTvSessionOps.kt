// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import android.content.Context
import de.faserf.cinema.engine.CinemaPlaybackOutput
import de.faserf.cinema.state.CinemaSettingsStore
import de.faserf.cinema.state.CinemaVaultManager
import de.faserf.cinemaproto.api.LiveTvChannel
import de.faserf.cinemaproto.api.MediaServerApiClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Manages Live TV channel zapping (tune-before-close + single-tuner fallback),
 * heartbeat keepalives, and tuner cleanup for [CinemaPlayerController].
 */
internal class CinemaLiveTvSessionOps(
    private val context: Context,
    private val scope: CoroutineScope,
    private val vaultManager: CinemaVaultManager,
    private val settingsStore: CinemaSettingsStore,
    private val playbackOutput: () -> CinemaPlaybackOutput?,
    private val isTvMode: Boolean,
    private val onApplyLiveOutcome: (CinemaPlayerLaunchRequest, RemoteLoadOutcome.LiveReady) -> Unit,
    private val onLaunchExternal: (url: String, title: String, pkg: String) -> Unit,
    private val onError: (String) -> Unit,
) {
    private var heartbeatJob: Job? = null
    var activeClient: MediaServerApiClient? = null
    var activeChannelId: String? = null
    var activeStreamId: String? = null
    var activeRequest: CinemaPlayerLaunchRequest? = null
    var channels: List<LiveTvChannel> = emptyList()

    suspend fun zap(req: CinemaPlayerLaunchRequest) {
        val prevClient = activeClient
        val prevStreamId = activeStreamId
        val prevReq = activeRequest
        val previous = if (prevClient != null && !prevStreamId.isNullOrBlank()) prevClient to prevStreamId else null
        suspend fun open(target: CinemaPlayerLaunchRequest): RemoteLoadOutcome {
            val out = CinemaPlayerMediaLoader.resolveRemote(target, vaultManager, settingsStore, playbackOutput(), isTvMode, context)
            if (out is RemoteLoadOutcome.LiveReady || out is RemoteLoadOutcome.LaunchExternal) return out
            error("Unexpected live TV outcome")
        }
        var externalOutcome: RemoteLoadOutcome.LaunchExternal? = null
        val res = LiveZapCoordinator.zap(
            previous = previous,
            openTarget = {
                when (val out = open(req)) {
                    is RemoteLoadOutcome.LaunchExternal -> {
                        externalOutcome = out
                        null to ""
                    }
                    is RemoteLoadOutcome.LiveReady -> {
                        onApplyLiveOutcome(req, out)
                        activeClient = out.client
                        activeChannelId = out.channelId
                        activeStreamId = out.liveStreamId
                        activeRequest = req
                        out.client to out.liveStreamId.orEmpty()
                    }
                    else -> error("Unexpected live TV outcome")
                }
            },
            closeStream = { (client, id) -> if (client != null && id.isNotBlank()) client.liveTv.closeLiveStream(id) },
            reopenPrevious = {
                val prev = prevReq ?: error("No previous live request")
                val out = open(prev) as RemoteLoadOutcome.LiveReady
                onApplyLiveOutcome(prev, out)
                activeClient = out.client
                activeChannelId = out.channelId
                activeStreamId = out.liveStreamId
                activeRequest = prev
                out.client to out.liveStreamId.orEmpty()
            },
        )
        externalOutcome?.let { onLaunchExternal(it.url, it.title, it.packageName); return }
        when (res) {
            is LiveZapCoordinator.Result.Failed -> onError(res.failure.message ?: "Live TV tune failed")
            is LiveZapCoordinator.Result.RestoredPrevious -> onError("Channel unavailable; restored previous stream")
            is LiveZapCoordinator.Result.Tuned -> Unit
        }
    }

    fun startHeartbeat(
        client: MediaServerApiClient,
        channelId: String,
        playSessionId: String?,
        liveStreamId: String?,
        mediaSourceId: String?,
    ) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (activeChannelId == channelId) {
                delay(15_000L)
                runCatching {
                    client.liveTv.sendLiveStreamHeartbeat(channelId, playSessionId, liveStreamId, mediaSourceId)
                }
            }
        }
    }

    fun ensureChannelsLoaded(client: MediaServerApiClient) {
        if (channels.isNotEmpty()) return
        scope.launch {
            channels = runCatching { client.liveTv.getChannels(limit = 200).items }.getOrDefault(emptyList())
        }
    }

    fun nextChannelRequest(delta: Int): CinemaPlayerLaunchRequest? {
        val currentId = activeChannelId ?: return null
        if (channels.isEmpty()) return null
        val idx = channels.indexOfFirst { it.id == currentId }.takeIf { it >= 0 } ?: 0
        val next = channels[(idx + delta + channels.size) % channels.size]
        return CinemaPlayerLaunchRequest(
            serverId = next.serverId,
            channelId = next.id,
            channelNumber = next.number,
            title = "${next.number.orEmpty()} ${next.name}".trim(),
            isLive = true,
        )
    }

    fun closeActiveStream() {
        heartbeatJob?.cancel()
        val client = activeClient
        val lsId = activeStreamId
        activeStreamId = null
        if (client != null && !lsId.isNullOrBlank()) {
            scope.launch { runCatching { client.liveTv.closeLiveStream(lsId) } }
        }
    }

    fun snapshotForTeardown(): Pair<MediaServerApiClient?, String?> {
        heartbeatJob?.cancel()
        val snap = activeClient to activeStreamId
        activeStreamId = null
        return snap
    }

    suspend fun closeActiveStreamSuspend(client: MediaServerApiClient?, lsId: String?) {
        if (client != null && !lsId.isNullOrBlank()) {
            runCatching { client.liveTv.closeLiveStream(lsId) }
        }
    }
}
