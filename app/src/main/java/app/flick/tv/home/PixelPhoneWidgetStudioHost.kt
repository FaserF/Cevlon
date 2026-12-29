// SPDX-License-Identifier: MIT
package app.flick.tv.home

import androidx.compose.runtime.Composable
import app.flick.tv.phone.PhoneGridItem
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.phone.PhoneWorkspaceStore
import app.flick.tv.phone.PhoneWorkspaceWidgetOps
import de.faserf.common.widgets.GlobalWidgetThemeConfig
import de.faserf.common.widgets.WidgetTileConfigCodec
import de.faserf.ecosystem.ha.HaLiveEntity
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
    haEntities: List<HaLiveEntity> = emptyList(),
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
                WidgetDataBindingFields(
                    widgetId = tile.widgetId,
                    data = data,
                    german = german,
                    haEntities = haEntities,
                    onDataChange = onDataChange,
                )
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
