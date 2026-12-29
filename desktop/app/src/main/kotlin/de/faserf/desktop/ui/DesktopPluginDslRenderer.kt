// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.desktop.shell.FaserfEmptyState
import de.faserf.plugin.PluginUiDocument
import de.faserf.plugin.PluginUiNode
import de.faserf.desktop.i18n.tr

/** Renders server-driven [PluginUiDocument] trees produced by third-party plugins or AI Plugin Studio. */
@Composable
fun DesktopPluginDslRenderer(
    document: PluginUiDocument,
    onAction: (actionId: String, deepLink: String?) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (document.nodes.isEmpty()) {
            FaserfEmptyState(
                icon = Icons.Default.Extension,
                title = "No plugin content",
                description = "This plugin returned an empty layout.",
            )
            return@Column
        }
        for (node in document.nodes) {
            RenderNode(node, onAction)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RenderNode(node: PluginUiNode, onAction: (String, String?) -> Unit) {
    when (node) {
        is PluginUiNode.Shelf -> GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(node.title, fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (node.items.isEmpty()) {
                    Text(tr("desk_ui_no_items_yet"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (card in node.items.take(8)) {
                            AssistChip(
                                onClick = { onAction(card.id, card.deepLink) },
                                label = { Text(card.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                        }
                        if (node.items.size > 8) {
                            Text("+${node.items.size - 8} more", color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
        is PluginUiNode.CardGrid -> GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                node.title?.let { Text(it, fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (node.items.isEmpty()) {
                    Text(tr("desk_ui_no_items_yet"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                } else {
                    for (card in node.items.take(10)) {
                        Text(
                            "• ${card.title}${card.subtitle?.let { " — $it" }.orEmpty()}",
                            color = DesktopColors.TextMuted,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (node.items.size > 10) {
                        Text("+${node.items.size - 10} more", color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        is PluginUiNode.StatRow -> FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (stat in node.stats) {
                GlassCard {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Text(stat.value, fontWeight = FontWeight.Bold, color = DesktopColors.Accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(stat.label, style = MaterialTheme.typography.labelSmall, color = DesktopColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        is PluginUiNode.ActionRow -> FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (action in node.actions) {
                Button(onClick = { onAction(action.id, action.deepLink) }) {
                    Text(action.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        is PluginUiNode.FormSection -> GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(node.title, fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                for (field in node.fields) {
                    Text("${field.label} (${field.key})", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        is PluginUiNode.Badge -> AssistChip(
            onClick = { onAction("badge:${node.text}", null) },
            label = { Text(node.text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        )
        is PluginUiNode.MarkdownBlock -> Text(node.markdown, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodySmall)
        is PluginUiNode.ThemeOverride -> Text("Theme accent: ${node.theme.accentHex ?: "default"}", color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
    }
}
