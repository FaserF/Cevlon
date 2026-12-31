// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.pluginstore

import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginOptionSpec
import de.faserf.plugin.PluginOptionType

/**
 * Schema-aware typed option reader for Android plugins.
 *
 * Resolves runtime values from [PluginConfigStore.getResolvedOptions] and falls back
 * to `manifest.options` / `spec.defaultValue` while enforcing declared types, integer
 * ranges, URL trimming, and enum choice membership from `config.yaml`.
 */
class TypedPluginOptions(
    val manifest: PluginManifest,
    private val values: Map<String, Any?>,
) {
    fun keys(): Set<String> = manifest.schema.keys + manifest.options.keys

    fun raw(key: String): Any? = values[key] ?: manifest.options[key] ?: manifest.schema[key]?.defaultValue

    fun bool(key: String, default: Boolean = false): Boolean = when (val v = raw(key)) {
        is Boolean -> v
        is String -> when (v.trim().lowercase()) {
            "true", "1", "yes", "on" -> true
            "false", "0", "no", "off" -> false
            else -> default
        }
        is Number -> v.toInt() != 0
        else -> default
    }

    fun boolOrNull(key: String): Boolean? = when (val v = raw(key)) {
        is Boolean -> v
        is String -> when (v.trim().lowercase()) {
            "true", "1", "yes", "on" -> true
            "false", "0", "no", "off" -> false
            else -> null
        }
        is Number -> v.toInt() != 0
        else -> null
    }

    fun int(key: String, default: Int = 0): Int {
        val spec = manifest.schema[key]
        val parsed = when (val v = raw(key)) {
            is Number -> v.toInt()
            is String -> v.trim().toIntOrNull()
            else -> null
        } ?: default
        return clampInt(parsed, spec)
    }

    fun intOrNull(key: String, range: IntRange? = null): Int? {
        val parsed = when (val v = raw(key)) {
            is Number -> v.toInt()
            is String -> v.trim().toIntOrNull()
            else -> null
        } ?: return null
        return if (range != null) parsed.takeIf { it in range } else parsed
    }

    fun str(key: String, default: String = ""): String {
        val v = raw(key) ?: return default
        val text = v.toString().trim()
        return if (text.isEmpty()) default else text
    }

    fun url(key: String, default: String = ""): String =
        str(key, default).trimEnd('/')

    fun choice(key: String, default: String = ""): String {
        val spec = manifest.schema[key]
        val candidate = str(key, default)
        val choices = spec?.choices.orEmpty()
        if (choices.isEmpty()) return candidate
        return choices.firstOrNull { it.equals(candidate, ignoreCase = true) }
            ?: default.takeIf { it.isNotEmpty() && choices.any { c -> c.equals(it, ignoreCase = true) } }
            ?: choices.first()
    }

    fun stringList(key: String, default: List<String> = emptyList()): List<String> = when (val v = raw(key)) {
        is Iterable<*> -> v.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
        is String -> v.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        null -> default
        else -> default
    }

    /** Returns every declared option coerced to its schema-declared runtime type. */
    fun toTypedMap(): Map<String, Any?> = buildMap {
        manifest.options.keys.forEach { key ->
            if (key !in manifest.schema) put(key, raw(key))
        }
        manifest.schema.forEach { (key, spec) ->
            if (spec.isSecret) return@forEach
            val fallback = manifest.options[key] ?: spec.defaultValue
            val typed: Any? = when (spec.type) {
                PluginOptionType.BOOL -> bool(key, fallback as? Boolean ?: false)
                PluginOptionType.INT -> int(key, (fallback as? Number)?.toInt() ?: 0)
                PluginOptionType.URL -> url(key, fallback?.toString().orEmpty())
                PluginOptionType.LIST -> {
                    if (spec.choices.isNotEmpty()) {
                        choice(key, fallback?.toString().orEmpty())
                    } else {
                        stringList(key)
                    }
                }
                PluginOptionType.PASSWORD -> str(key, fallback?.toString().orEmpty())
                else -> str(key, fallback?.toString().orEmpty())
            }
            put(key, typed)
        }
    }

    private fun clampInt(value: Int, spec: PluginOptionSpec?): Int {
        if (spec == null) return value
        val min = spec.min?.toInt()
        val max = spec.max?.toInt()
        var out = value
        if (min != null && out < min) out = min
        if (max != null && out > max) out = max
        return out
    }

    companion object {
        fun fromStore(manifest: PluginManifest, configStore: PluginConfigStore): TypedPluginOptions =
            TypedPluginOptions(manifest, configStore.getResolvedOptions(manifest))

        fun fromMap(manifest: PluginManifest, options: Map<String, Any?>): TypedPluginOptions =
            TypedPluginOptions(manifest, options)
    }
}
