// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import kotlin.math.max

/** Pure-JVM Cinema offline sync rules (Season / Collection / Playlist) with cooldown guard. */
enum class SyncRuleScope { SEASON, COLLECTION, PLAYLIST }

data class CinemaSyncRule(
    val id: String,
    val scope: SyncRuleScope,
    val targetId: String,
    val keepCount: Int = 3,
    val deleteWatched: Boolean = true,
    val cooldownMinutes: Int = 60,
    val lastSyncedAtMs: Long = 0L,
) {
    fun isDue(nowMs: Long): Boolean {
        if (lastSyncedAtMs <= 0L) return true
        val elapsedMs = nowMs - lastSyncedAtMs
        return elapsedMs >= cooldownMinutes.coerceAtLeast(1) * 60_000L
    }
}

data class SyncedEpisodeState(
    val episodeId: String,
    val episodeIndex: Int,
    val watched: Boolean,
    val pinned: Boolean = false,
)

/** SmartDeletion policy: removes watched unpinned items (when enabled) and keeps the next [CinemaSyncRule.keepCount] unwatched episodes. */
object CinemaSmartDeletionPolicy {
    fun selectForDeletion(
        items: List<SyncedEpisodeState>,
        rule: CinemaSyncRule,
    ): List<String> {
        val sorted = items.sortedBy { it.episodeIndex }
        val toDelete = mutableListOf<String>()
        if (rule.deleteWatched) {
            for (item in sorted) {
                if (item.watched && !item.pinned) toDelete += item.episodeId
            }
        }
        val unwatchedUnpinned = sorted.filter { !it.watched && !it.pinned && it.episodeId !in toDelete }
        if (rule.keepCount > 0 && unwatchedUnpinned.size > rule.keepCount) {
            unwatchedUnpinned.drop(rule.keepCount).forEach { toDelete += it.episodeId }
        }
        return toDelete.distinct()
    }
}
