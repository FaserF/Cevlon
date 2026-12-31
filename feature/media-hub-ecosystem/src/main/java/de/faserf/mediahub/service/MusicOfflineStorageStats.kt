// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import java.util.Locale

/** Immutable summary of the Media3 offline cache split by pinned vs evictable bytes. */
data class OfflineStorageSnapshot(
    val usedBytes: Long,
    val pinnedBytes: Long,
    val evictableBytes: Long,
    val budgetBytes: Long,
    val entryCount: Int,
) {
    val usageFraction: Float
        get() = if (budgetBytes <= 0L) 0f else (usedBytes.toFloat() / budgetBytes.toFloat()).coerceIn(0f, 1f)

    companion object {
        fun formatMb(bytes: Long): String {
            if (bytes <= 0L) return "0.0 MB"
            val mb = bytes.toDouble() / (1024.0 * 1024.0)
            return if (mb >= 1024.0) {
                String.format(Locale.US, "%.1f GB", mb / 1024.0)
            } else {
                String.format(Locale.US, "%.1f MB", mb)
            }
        }

        fun formatBudgetMb(bytes: Long): String =
            if (bytes <= 0L) "Unlimited" else formatMb(bytes)
    }
}

/** Pure-JVM cache budget clamping and summary policy for offline music storage management. */
object OfflineStoragePolicy {
    private const val MB = 1024L * 1024L
    const val MIN_BUDGET_BYTES = 256L * MB
    const val DEFAULT_BUDGET_BYTES = 1024L * MB
    const val MAX_BUDGET_BYTES = 5120L * MB
    const val UNLIMITED_BUDGET_BYTES = 0L
    val BUDGET_PRESETS_MB: List<Int> = listOf(256, 512, 1024, 2048, 5120, 0)

    fun clampBudgetBytes(requestedBytes: Long): Long =
        if (requestedBytes <= 0L) UNLIMITED_BUDGET_BYTES
        else requestedBytes.coerceIn(MIN_BUDGET_BYTES, MAX_BUDGET_BYTES)

    fun summarizeEntries(
        entries: List<Pair<String, Long>>,
        pinnedKeys: Set<String>,
        budgetBytes: Long,
    ): OfflineStorageSnapshot {
        var used = 0L
        var pinned = 0L
        var evictable = 0L
        for ((key, rawLen) in entries) {
            val len = rawLen.coerceAtLeast(0L)
            used += len
            if (key in pinnedKeys) pinned += len else evictable += len
        }
        return OfflineStorageSnapshot(
            usedBytes = used,
            pinnedBytes = pinned,
            evictableBytes = evictable,
            budgetBytes = clampBudgetBytes(budgetBytes),
            entryCount = entries.size,
        )
    }
}
