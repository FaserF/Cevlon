// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import android.content.Context
import de.faserf.cinemaproto.api.TrickplayManifest

/** Remappable keyboard / D-Pad actions inside the Cinema player. */
enum class CinemaShortcutAction(val label: String) {
    PLAY_PAUSE("Play / Pause"),
    SEEK_FORWARD("Seek Forward"),
    SEEK_BACKWARD("Seek Backward"),
    TOGGLE_OSD("Toggle OSD"),
    NEXT_TRACK("Next / Channel +"),
    PREV_TRACK("Prev / Channel -"),
    TOGGLE_SUBTITLES("Subtitles"),
    TOGGLE_STATS("Playback Stats"),
}

/**
 * Pure-JVM remappable shortcut table backed by standard Android `KeyEvent` integer keycodes.
 * Guarantees duplicate keycodes are resolved deterministically during [rebind].
 */
data class CinemaShortcutMap(
    val bindings: Map<CinemaShortcutAction, Int> = DEFAULT_BINDINGS,
) {
    fun keyCodeFor(action: CinemaShortcutAction): Int? = bindings[action]

    fun actionForKeyCode(keyCode: Int): CinemaShortcutAction? =
        bindings.entries.firstOrNull { it.value == keyCode }?.key

    /**
     * Rebinds [action] to [keyCode]. Returns the updated map and the displaced action (if any)
     * whose old binding conflicted with [keyCode] (its keycode is cleared from the map).
     */
    fun rebind(action: CinemaShortcutAction, keyCode: Int): Pair<CinemaShortcutMap, CinemaShortcutAction?> {
        val conflict = bindings.entries.firstOrNull { it.key != action && it.value == keyCode }?.key
        val next = bindings.toMutableMap()
        if (conflict != null) next.remove(conflict)
        next[action] = keyCode
        return CinemaShortcutMap(next) to conflict
    }

    fun resetDefaults(): CinemaShortcutMap = CinemaShortcutMap(DEFAULT_BINDINGS)

    fun serialize(): String =
        bindings.entries.joinToString(";") { "${it.key.name}=${it.value}" }

    companion object {
        // Android KeyEvent integer constants (kept literal for pure-JVM unit tests).
        const val KEYCODE_MEDIA_PLAY_PAUSE = 85
        const val KEYCODE_MEDIA_FAST_FORWARD = 90
        const val KEYCODE_MEDIA_REWIND = 89
        const val KEYCODE_MENU = 82
        const val KEYCODE_MEDIA_NEXT = 87
        const val KEYCODE_MEDIA_PREVIOUS = 88
        const val KEYCODE_CAPTIONS = 175
        const val KEYCODE_INFO = 165
        const val KEYCODE_SPACE = 62
        const val KEYCODE_S = 47
        const val KEYCODE_I = 37

        val DEFAULT_BINDINGS: Map<CinemaShortcutAction, Int> = mapOf(
            CinemaShortcutAction.PLAY_PAUSE to KEYCODE_MEDIA_PLAY_PAUSE,
            CinemaShortcutAction.SEEK_FORWARD to KEYCODE_MEDIA_FAST_FORWARD,
            CinemaShortcutAction.SEEK_BACKWARD to KEYCODE_MEDIA_REWIND,
            CinemaShortcutAction.TOGGLE_OSD to KEYCODE_MENU,
            CinemaShortcutAction.NEXT_TRACK to KEYCODE_MEDIA_NEXT,
            CinemaShortcutAction.PREV_TRACK to KEYCODE_MEDIA_PREVIOUS,
            CinemaShortcutAction.TOGGLE_SUBTITLES to KEYCODE_CAPTIONS,
            CinemaShortcutAction.TOGGLE_STATS to KEYCODE_INFO,
        )

        fun deserialize(raw: String?): CinemaShortcutMap {
            if (raw.isNullOrBlank()) return CinemaShortcutMap(DEFAULT_BINDINGS)
            val parsed = DEFAULT_BINDINGS.toMutableMap()
            val custom = mutableMapOf<CinemaShortcutAction, Int>()
            raw.split(';').forEach { token ->
                val parts = token.split('=')
                if (parts.size != 2) return@forEach
                val action = runCatching { CinemaShortcutAction.valueOf(parts[0].trim()) }.getOrNull() ?: return@forEach
                val code = parts[1].trim().toIntOrNull() ?: return@forEach
                if (code > 0) custom[action] = code
            }
            if (custom.isEmpty()) return CinemaShortcutMap(DEFAULT_BINDINGS)
            // Apply custom entries ensuring no duplicate keycodes survive.
            custom.forEach { (act, code) ->
                parsed.entries.removeAll { it.key != act && it.value == code }
                parsed[act] = code
            }
            return CinemaShortcutMap(parsed)
        }

        fun formatKeyLabel(keyCode: Int): String = when (keyCode) {
            KEYCODE_MEDIA_PLAY_PAUSE -> "Play/Pause"
            KEYCODE_MEDIA_FAST_FORWARD -> "FF"
            KEYCODE_MEDIA_REWIND -> "RW"
            KEYCODE_MENU -> "Menu"
            KEYCODE_MEDIA_NEXT -> "Next"
            KEYCODE_MEDIA_PREVIOUS -> "Prev"
            KEYCODE_CAPTIONS -> "Captions"
            KEYCODE_INFO -> "Info"
            KEYCODE_SPACE -> "Space"
            KEYCODE_S -> "S"
            KEYCODE_I -> "I"
            else -> "Key#$keyCode"
        }
    }
}

/** SharedPreferences persistence for [CinemaShortcutMap] with an in-memory cache. */
object CinemaShortcutPrefs {
    private const val PREFS_NAME = "faserf_cinema_shortcuts"
    private const val KEY_MAP = "shortcut_bindings"

    @Volatile
    private var cached: CinemaShortcutMap? = null

    fun load(context: Context): CinemaShortcutMap =
        cached ?: synchronized(this) {
            cached ?: CinemaShortcutMap.deserialize(
                context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_MAP, null),
            ).also { cached = it }
        }

    fun save(context: Context, map: CinemaShortcutMap) {
        cached = map
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_MAP, map.serialize()).apply()
    }
}

/** Pure-JVM helper computing [TrickplayTileCrop] frames for chapter start timestamps. */
object CinemaChapterThumbnails {
    fun computeChapterCrops(
        chaptersMs: List<Long>,
        baseUrl: String,
        manifest: TrickplayManifest?,
        apiKey: String? = null,
    ): List<TrickplayTileCrop?> {
        if (chaptersMs.isEmpty()) return emptyList()
        if (manifest == null || baseUrl.isBlank()) return List(chaptersMs.size) { null }
        return chaptersMs.map { posMs ->
            TrickplayTileCrop.compute(baseUrl, manifest, posMs, apiKey)
        }
    }
}
