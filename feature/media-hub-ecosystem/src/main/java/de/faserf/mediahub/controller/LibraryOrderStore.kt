// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.Collator
import java.util.Locale

enum class LibrarySort(val label: String) {
    CUSTOM("Custom"),
    RECENTS("Recents"),
    RECENTLY_ADDED("Recently Added"),
    ALPHABETICAL("A–Z"),
    CREATOR("Creator"),
}

data class LibraryOrderEntry(
    val id: String,
    val title: String,
    val creator: String = "",
    val recentTs: Long = 0L,
    val addedTs: Long = 0L,
)

/** Pure-JVM library ordering (pinned-first across every sort) with lightweight SharedPreferences persistence. */
object LibraryOrderStore {
    private const val PREFS_NAME = "cevlon_library_order"
    private const val KEY_SORT = "sort_mode"
    private const val KEY_PINNED = "pinned_ids"
    private const val KEY_CUSTOM_PREFIX = "custom_order_"

    fun <T> arrange(
        entries: List<T>,
        idOf: (T) -> String,
        titleOf: (T) -> String,
        creatorOf: (T) -> String = { "" },
        recentTsOf: (T) -> Long = { 0L },
        addedTsOf: (T) -> Long = { 0L },
        sort: LibrarySort,
        savedOrder: List<String> = emptyList(),
        pinnedIds: Set<String> = emptySet(),
    ): List<T> {
        val collator = Collator.getInstance(Locale.getDefault()).apply { strength = Collator.PRIMARY }
        val orderIdx = savedOrder.withIndex().associate { (i, id) -> id to i }
        val sorted = when (sort) {
            LibrarySort.CUSTOM -> entries.sortedWith(
                compareBy<T> { orderIdx[idOf(it)] ?: Int.MAX_VALUE }
                    .thenComparator { a, b -> collator.compare(titleOf(a), titleOf(b)) },
            )
            LibrarySort.RECENTS -> entries.sortedWith(
                compareByDescending<T> { recentTsOf(it) }
                    .thenComparator { a, b -> collator.compare(titleOf(a), titleOf(b)) },
            )
            LibrarySort.RECENTLY_ADDED -> entries.sortedWith(
                compareByDescending<T> { addedTsOf(it) }
                    .thenComparator { a, b -> collator.compare(titleOf(a), titleOf(b)) },
            )
            LibrarySort.ALPHABETICAL -> entries.sortedWith { a, b -> collator.compare(titleOf(a), titleOf(b)) }
            LibrarySort.CREATOR -> entries.sortedWith { a, b ->
                val c = collator.compare(creatorOf(a), creatorOf(b))
                if (c != 0) c else collator.compare(titleOf(a), titleOf(b))
            }
        }
        if (pinnedIds.isEmpty()) return sorted
        val (pinned, rest) = sorted.partition { idOf(it) in pinnedIds }
        return pinned + rest
    }

    fun loadSort(context: Context): LibrarySort {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_SORT, null)
        return LibrarySort.entries.firstOrNull { it.name == raw } ?: LibrarySort.CUSTOM
    }

    fun saveSort(context: Context, sort: LibrarySort) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_SORT, sort.name).apply()
    }

    fun loadPinned(context: Context): Set<String> =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getStringSet(KEY_PINNED, emptySet())
            ?.toSet().orEmpty()

    fun togglePinned(context: Context, id: String): Set<String> {
        val current = loadPinned(context).toMutableSet()
        if (!current.add(id)) current.remove(id)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putStringSet(KEY_PINNED, current).apply()
        return current
    }

    fun loadCustomOrder(context: Context, scopeKey: String): List<String> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("$KEY_CUSTOM_PREFIX$scopeKey", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }
        }.getOrDefault(emptyList())
    }

    fun saveCustomOrder(context: Context, scopeKey: String, ids: List<String>) {
        val json = JSONArray(ids).toString()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString("$KEY_CUSTOM_PREFIX$scopeKey", json).apply()
    }

    fun exportStateJson(context: Context): JSONObject = JSONObject().apply {
        put("sort", loadSort(context).name)
        put("pinned", JSONArray(loadPinned(context).toList()))
    }
}
