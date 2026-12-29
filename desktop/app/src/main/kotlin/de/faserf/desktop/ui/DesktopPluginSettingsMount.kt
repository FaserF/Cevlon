// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopPluginStoreState
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginSettingsContribution
import de.faserf.plugin.PluginSettingsMountMode
import de.faserf.plugin.PluginSettingsPlacement
import de.faserf.plugin.PluginSettingsTrustPolicy

/**
 * Pure entry representing a trust-policy-enforced plugin settings contribution mounted
 * inside one of Desktop's 4 configurable groups (`general | appearance | connections | advanced`).
 */
data class DesktopMountedPluginSetting(
    val contribution: PluginSettingsContribution,
    val manifest: PluginManifest,
    val currentOptions: Map<String, Any?>,
)

/**
 * Builds and trust-enforces dynamic plugin settings contributions from `DesktopPluginHost`.
 * Community plugins are restricted to `general | appearance | connections | advanced`,
 * never `os_settings`, forced to `order >= 100`, tagged with `"Plugin"`, and namespaced
 * with `plugin:<slug>:<id>`.
 */
object DesktopPluginSettingsResolver {
    fun resolveForGroup(
        group: DesktopSettingsGroupId,
        store: DesktopPluginStoreState,
    ): List<DesktopMountedPluginSetting> {
        if (group == DesktopSettingsGroupId.OS_SETTINGS || group == DesktopSettingsGroupId.PLUGINS_UPDATES) {
            return emptyList()
        }
        val groupWire = group.wireId
        val all = (store.officialPlugins + store.installedPlugins).distinctBy { it.slug }
        return all.mapNotNull { manifest ->
            val cfg = store.configs[manifest.slug]
            val isInstalled = cfg?.installed ?: true
            val isEnabled = cfg?.enabled ?: manifest.defaultEnabled
            if (!isInstalled || !isEnabled) return@mapNotNull null
            if (manifest.schema.isEmpty() && manifest.allSecretKeys().isEmpty() && manifest.settingsPlacement == null) {
                return@mapNotNull null
            }
            val rawPlacement = manifest.settingsPlacement ?: PluginSettingsPlacement(
                targetGroup = "connections",
                mountMode = PluginSettingsMountMode.SUBPAGE,
                order = if (PluginSettingsTrustPolicy.isCommunity(manifest)) {
                    PluginSettingsTrustPolicy.COMMUNITY_MIN_ORDER
                } else {
                    100
                },
                title = manifest.name,
                subtitle = manifest.description,
            )
            val rawContribution = PluginSettingsContribution(
                id = "settings",
                pluginSlug = manifest.slug,
                placement = rawPlacement,
                title = rawPlacement.title ?: manifest.name,
                subtitle = rawPlacement.subtitle ?: manifest.description,
                keywords = rawPlacement.keywords,
                isCommunityPlugin = PluginSettingsTrustPolicy.isCommunity(manifest),
                uiNodes = manifest.settingsUi,
            )
            val enforced = PluginSettingsTrustPolicy.enforceContribution(manifest, rawContribution)
            if (enforced.placement.targetGroup != groupWire) return@mapNotNull null
            DesktopMountedPluginSetting(
                contribution = enforced,
                manifest = manifest,
                currentOptions = cfg?.options.orEmpty(),
            )
        }.sortedWith(compareBy({ it.contribution.placement.order }, { it.contribution.title.lowercase() }))
    }
}

/** Inline Settings mount rendering trust-enforced plugin options inside a target Settings group. */
@Composable
internal fun DesktopPluginSettingsSection(
    group: DesktopSettingsGroupId,
    controller: DesktopAppController,
) {
    val store by controller.pluginHost.state.collectAsState()
    val entries = remember(group, store) {
        DesktopPluginSettingsResolver.resolveForGroup(group, store)
    }
    if (entries.isEmpty()) return

    var expandedId by remember(group) { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier.fillMaxWidth().testTag("settings/plugin_mounts/${group.wireId}"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Plugin Settings",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = DesktopColors.TextMuted,
        )
        for (entry in entries) {
            val c = entry.contribution
            val isExpanded = expandedId == c.id
            GlassCard(modifier = Modifier.fillMaxWidth().testTag(c.id)) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = c.title,
                                    color = DesktopColors.TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = DesktopColors.Accent.copy(alpha = 0.18f),
                                ) {
                                    Text(
                                        text = "Plugin",
                                        color = DesktopColors.Accent,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            c.subtitle?.takeIf { it.isNotBlank() }?.let { sub ->
                                Text(
                                    text = sub,
                                    color = DesktopColors.TextMuted,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        OutlinedButton(onClick = { expandedId = if (isExpanded) null else c.id }) {
                            Text(if (isExpanded) "Hide" else "Configure")
                        }
                    }
                    if (isExpanded) {
                        PluginOptionsForm(
                            manifest = entry.manifest,
                            currentOptions = entry.currentOptions,
                            controller = controller,
                        )
                    }
                }
            }
        }
    }
}
