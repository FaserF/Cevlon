// SPDX-License-Identifier: MIT
package app.flick.tv.home

import android.content.Context

internal object SmartWidgetPrefsStore {
    private const val PREFS_NAME = "smart_widget_prefs"
    private const val KEY_PINNED = "pinned_ids"
    private const val KEY_HIDDEN = "hidden_ids"
    private const val KEY_ORDER = "manual_order"
    private const val KEY_SIZE_OVERRIDES = "size_overrides"

    fun load(context: Context): SmartWidgetPrefs {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val pinned = parseIds(sp.getString(KEY_PINNED, "").orEmpty()).toSet()
        val hidden = parseIds(sp.getString(KEY_HIDDEN, "").orEmpty()).toSet()
        val order = parseIds(sp.getString(KEY_ORDER, "").orEmpty())
        val sizes = parseSizeOverrides(sp.getString(KEY_SIZE_OVERRIDES, "").orEmpty())
        return SmartWidgetPrefs(
            pinnedIds = pinned,
            hiddenIds = hidden,
            manualOrder = order,
            sizeOverrides = sizes,
        )
    }

    fun save(context: Context, prefs: SmartWidgetPrefs) {
        val sizeCsv = prefs.sizeOverrides.entries
            .filter { it.value != SmartWidgetSizeOverride.AUTO }
            .joinToString(",") { "${it.key.name}:${it.value.name}" }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PINNED, prefs.pinnedIds.joinToString(",") { it.name })
            .putString(KEY_HIDDEN, prefs.hiddenIds.joinToString(",") { it.name })
            .putString(KEY_ORDER, prefs.manualOrder.joinToString(",") { it.name })
            .putString(KEY_SIZE_OVERRIDES, sizeCsv)
            .apply()
    }

    fun reset(context: Context): SmartWidgetPrefs {
        val empty = SmartWidgetPrefs()
        save(context, empty)
        return empty
    }

    private fun parseIds(csv: String): List<SmartWidgetId> =
        csv.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { name -> SmartWidgetId.entries.firstOrNull { it.name == name } }

    private fun parseSizeOverrides(csv: String): Map<SmartWidgetId, SmartWidgetSizeOverride> =
        buildMap {
            for (token in csv.split(',')) {
                val parts = token.trim().split(':')
                if (parts.size != 2) continue
                val id = SmartWidgetId.entries.firstOrNull { it.name == parts[0].trim() } ?: continue
                val override = SmartWidgetSizeOverride.entries.firstOrNull { it.name == parts[1].trim() } ?: continue
                if (override != SmartWidgetSizeOverride.AUTO) put(id, override)
            }
        }
}
