// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginOptionType
import de.faserf.plugin.PluginRegistry
import de.faserf.plugin.optionsReader
import de.faserf.remotesettings.RemoteSettingsChoiceOption
import de.faserf.remotesettings.RemoteSettingsEntry
import de.faserf.remotesettings.RemoteSettingsEntryKind
import de.faserf.remotesettings.RemoteSettingsGroup
import de.faserf.remotesettings.RemoteSettingsMutationRequest

/**
 * Dynamic plugin-option projection and mutation helpers for [AndroidRemoteSettingsProvider].
 */
internal object AndroidRemoteSettingsPlugins {
    fun applyMutation(
        req: RemoteSettingsMutationRequest,
        pluginRegistry: PluginRegistry?,
        pluginConfigStore: PluginConfigStore?,
    ): String? {
        if (!req.entryId.startsWith("plugin:")) return "Unsupported setting '${req.entryId}'"
        val parts = req.entryId.split(":", limit = 3)
        if (parts.size != 3) return "Invalid plugin setting id '${req.entryId}'"
        val slug = parts[1]
        val key = parts[2]
        val reg = pluginRegistry ?: return "Plugin registry unavailable"
        val store = pluginConfigStore ?: return "Plugin config store unavailable"
        val plugin = reg.get(slug) ?: return "Unknown plugin '$slug'"
        val spec = plugin.manifest.schema[key] ?: return "Unknown option '$key' on '$slug'"
        val value: Any? = when (spec.type) {
            PluginOptionType.BOOL -> req.boolValue
            PluginOptionType.INT -> req.floatValue?.toInt() ?: req.stringValue?.toIntOrNull()
            PluginOptionType.FLOAT -> req.floatValue?.toDouble() ?: req.stringValue?.toDoubleOrNull()
            else -> req.stringValue
        }
        if (value == null) return "Missing value for '$key'"
        store.updateOptions(plugin.manifest, mapOf(key to value))
        return null
    }

    fun buildGroups(
        pluginRegistry: PluginRegistry?,
        pluginConfigStore: PluginConfigStore?,
    ): List<RemoteSettingsGroup> {
        val reg = pluginRegistry ?: return emptyList()
        val store = pluginConfigStore ?: return emptyList()
        return reg.activePlugins(store, null).mapNotNull { plugin ->
            val m = plugin.manifest
            val reader = store.optionsReader(m)
            val entries = m.schema.values.mapNotNull { spec ->
                val id = "plugin:${m.slug}:${spec.key}"
                val title = spec.key.replace('_', ' ').replaceFirstChar { it.uppercaseChar() }
                when {
                    spec.type == PluginOptionType.BOOL -> RemoteSettingsEntry(
                        id, RemoteSettingsEntryKind.TOGGLE, title,
                        checked = reader.bool(spec.key, default = (spec.defaultValue as? Boolean) ?: false),
                    )
                    spec.type == PluginOptionType.LIST && spec.choices.isNotEmpty() -> RemoteSettingsEntry(
                        id, RemoteSettingsEntryKind.SINGLE_CHOICE, title,
                        selectedId = reader.choice(spec.key, default = spec.defaultValue?.toString().orEmpty(), allowed = spec.choices),
                        options = spec.choices.map { RemoteSettingsChoiceOption(it, it) },
                    )
                    else -> null
                }
            }
            if (entries.isEmpty()) null else RemoteSettingsGroup("plugin_grp_${m.slug}", m.name, entries)
        }
    }
}
