// SPDX-License-Identifier: MIT
package app.flick.tv.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.flick.tv.phone.PhoneGridItem
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.phone.PhoneWorkspaceStore
import app.flick.tv.phone.PhoneWorkspaceWidgetOps
import de.faserf.common.widgets.GlobalWidgetThemeConfig
import de.faserf.common.widgets.WidgetTileConfigCodec
import de.faserf.widgetui.FaserfGlobalWidgetThemeSheet
import de.faserf.widgetui.FaserfWidgetStudioSheet

/** Hosts `FaserfWidgetStudioSheet` and `FaserfGlobalWidgetThemeSheet` cleanly outside [PixelPhoneShell]. */
@Composable
internal fun PixelPhoneWidgetStudioHost(
    studioTarget: Pair<PhoneGridItem.SmartWidgetTile, Int>?,
    showGlobalTheme: Boolean,
    globalTheme: GlobalWidgetThemeConfig,
    workspaceStore: PhoneWorkspaceStore,
    prefsStore: PhoneLauncherPrefsStore,
    german: Boolean,
    onDismissStudio: () -> Unit,
    onDismissGlobalTheme: () -> Unit,
) {
    val allWidgets = SmartWidgetId.entries.map { it.name to widgetFallbackTitle(it, german) }

    if (studioTarget != null) {
        val (tile, initialTab) = studioTarget
        val decoded = WidgetTileConfigCodec.decode(tile.configJson)
        val label = SmartWidgetId.entries.firstOrNull { it.name.equals(tile.widgetId, true) }
            ?.let { widgetFallbackTitle(it, german) } ?: tile.widgetId

        FaserfWidgetStudioSheet(
            widgetId = tile.widgetId,
            widgetLabel = label,
            initialTitleOverride = tile.titleOverride,
            initialConfig = decoded,
            globalTheme = globalTheme,
            availableWidgetIds = allWidgets,
            german = german,
            initialTab = initialTab,
            onSave = { nextTitle, nextCfg ->
                val encoded = WidgetTileConfigCodec.encode(nextCfg)
                workspaceStore.update { st ->
                    PhoneWorkspaceWidgetOps.updateSmartWidgetConfig(st, tile.id, nextTitle, encoded)
                }
            },
            onApplyStyleToAll = { nextGlobal ->
                prefsStore.update { it.copy(globalWidgetThemeJson = WidgetTileConfigCodec.encodeGlobalTheme(nextGlobal)) }
            },
            onDismiss = onDismissStudio,
            dataBindingContent = { data, onDataChange ->
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (tile.widgetId.uppercase()) {
                        "WEATHER" -> OutlinedTextField(
                            value = data.weatherLocationName,
                            onValueChange = { onDataChange(data.copy(weatherLocationName = it)) },
                            label = { Text(if (german) "Ort / Stadt" else "City / Location") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        "DBF_DEPARTURES" -> {
                            OutlinedTextField(
                                value = data.transitStation,
                                onValueChange = { onDataChange(data.copy(transitStation = it)) },
                                label = { Text(if (german) "Bahnhof / Haltestelle" else "Station") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = data.transitWalkMinutes?.toString().orEmpty(),
                                onValueChange = { onDataChange(data.copy(transitWalkMinutes = it.toIntOrNull()?.coerceIn(1, 60))) },
                                label = { Text(if (german) "Fußweg (Min.)" else "Walk time (min)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        "CUSTOM_METRIC" -> {
                            OutlinedTextField(
                                value = data.customApiLabel,
                                onValueChange = { onDataChange(data.copy(customApiLabel = it)) },
                                label = { Text(if (german) "Label" else "Label") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = data.customApiUrl,
                                onValueChange = { onDataChange(data.copy(customApiUrl = it)) },
                                label = { Text("JSON API URL") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = data.customApiJsonPath,
                                onValueChange = { onDataChange(data.copy(customApiJsonPath = it)) },
                                label = { Text("JSONPath (e.g. data.temp)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = data.customApiUnit,
                                onValueChange = { onDataChange(data.copy(customApiUnit = it)) },
                                label = { Text(if (german) "Einheit (z.B. W, °C)" else "Unit (e.g. W, °C)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            },
        )
    }

    if (showGlobalTheme) {
        FaserfGlobalWidgetThemeSheet(
            current = globalTheme,
            german = german,
            onSave = { nextGlobal ->
                prefsStore.update { it.copy(globalWidgetThemeJson = WidgetTileConfigCodec.encodeGlobalTheme(nextGlobal)) }
            },
            onDismiss = onDismissGlobalTheme,
        )
    }
}
