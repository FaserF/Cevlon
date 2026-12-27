// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity

import de.faserf.agy.client.HaAgyServiceClient
import de.faserf.agy.client.HaAgyWsClient
import de.faserf.agy.model.AgyChatSession
import de.faserf.agy.model.AgyFleetCounts
import de.faserf.agy.model.AgyTriageState
import de.faserf.common.FaserfRuntimeConfig

/**
 * Pure state/action helpers for the unified Fleet Command Center on Android Phone & TV.
 */
object AgyFleetActions {
    fun upsertSession(
        current: List<AgyChatSession>,
        updated: AgyChatSession,
    ): List<AgyChatSession> {
        val idx = current.indexOfFirst { it.id == updated.id }
        return if (idx >= 0) {
            current.toMutableList().apply { set(idx, updated) }
        } else {
            listOf(updated) + current
        }
    }

    fun computeFleetCounts(sessions: List<AgyChatSession>): AgyFleetCounts {
        var needsInput = 0
        var waitingApproval = 0
        var blockedQuota = 0
        var error = 0
        var running = 0
        var done = 0
        var idle = 0
        var archived = 0
        for (s in sessions) {
            if (s.archived || s.triageState == AgyTriageState.ARCHIVED) {
                archived++
                continue
            }
            when (s.triageState) {
                AgyTriageState.NEEDS_INPUT -> needsInput++
                AgyTriageState.WAITING_APPROVAL -> waitingApproval++
                AgyTriageState.BLOCKED_QUOTA -> blockedQuota++
                AgyTriageState.ERROR -> error++
                AgyTriageState.RUNNING -> running++
                AgyTriageState.DONE -> done++
                AgyTriageState.IDLE -> idle++
                AgyTriageState.ARCHIVED -> archived++
            }
        }
        return AgyFleetCounts(
            needsInput = needsInput,
            waitingApproval = waitingApproval,
            blockedQuota = blockedQuota,
            error = error,
            running = running,
            done = done,
            idle = idle,
            archived = archived,
            total = needsInput + waitingApproval + blockedQuota + error + running + done + idle,
        )
    }

    fun shouldShowTvHud(
        session: AgyChatSession,
        cinemaPlaying: Boolean,
        tvHudEnabled: Boolean,
        cinemaDeferToPhone: Boolean,
    ): Boolean {
        if (!tvHudEnabled || session.muted || !session.triageState.needsAttention) return false
        if (cinemaPlaying && cinemaDeferToPhone) return false
        return true
    }

    fun filterSessions(
        sessions: List<AgyChatSession>,
        triageFilter: String,
        sourceFilter: String,
        showArchived: Boolean,
    ): List<AgyChatSession> = sessions.filter { s ->
        val isArch = s.archived || s.triageState == AgyTriageState.ARCHIVED
        if (triageFilter == "archived") {
            if (!isArch) return@filter false
        } else if (isArch && !showArchived) {
            return@filter false
        }
        when (triageFilter) {
            "needs_attention" -> if (!s.triageState.needsAttention) return@filter false
            "running" -> if (s.triageState != AgyTriageState.RUNNING) return@filter false
            "swarms" -> if (s.swarmRole == null && s.childSessionIds.isEmpty()) return@filter false
            "done" -> if (s.triageState != AgyTriageState.DONE) return@filter false
        }
        if (sourceFilter != "all" && !s.source.wireValue.equals(sourceFilter, ignoreCase = true)) {
            return@filter false
        }
        true
    }

    suspend fun answerSession(
        wsClient: HaAgyWsClient,
        serviceClient: HaAgyServiceClient,
        cfg: FaserfRuntimeConfig,
        session: AgyChatSession,
        text: String? = null,
        optionIndices: List<Int>? = null,
        approve: Boolean? = null,
    ): Result<Boolean> {
        val entryId = session.nodeEntryId.ifBlank { session.entryId }.ifBlank { null }
        val wsRes = wsClient.answerSession(
            haUrl = cfg.haUrl,
            haToken = cfg.haToken,
            sessionId = session.id,
            entryId = entryId,
            source = session.source.wireValue,
            text = text,
            optionIndices = optionIndices,
            approve = approve,
        )
        return if (wsRes.isSuccess) {
            wsRes
        } else {
            serviceClient.answerSession(
                haUrl = cfg.haUrl,
                haToken = cfg.haToken,
                sessionId = session.id,
                entryId = entryId,
                text = text,
                optionIndices = optionIndices,
                approve = approve,
            )
        }
    }

    suspend fun runLifecycle(
        wsClient: HaAgyWsClient,
        cfg: FaserfRuntimeConfig,
        session: AgyChatSession,
        action: String,
        target: String? = null,
        title: String? = null,
    ): Result<Boolean> = wsClient.sessionLifecycle(
        haUrl = cfg.haUrl,
        haToken = cfg.haToken,
        sessionId = session.id,
        action = action,
        entryId = session.nodeEntryId.ifBlank { session.entryId }.ifBlank { null },
        source = session.source.wireValue,
        target = target,
        title = title,
    )
}
