// SPDX-License-Identifier: MIT
package app.flick.tv.home

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.flick.tv.FlickApplication
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.widgets.GlobalWidgetThemeConfig
import de.faserf.common.widgets.WidgetActionSpec
import de.faserf.common.widgets.WidgetSnapshot
import de.faserf.common.widgets.WidgetTileConfig
import de.faserf.common.widgets.WidgetTileConfigCodec
import de.faserf.widgetui.FaserfWidgetStudioSheet

private const val PREFS_NAME = "bento_custom_metric_v1"
private const val K_TITLE = "title"
private const val K_CFG = "config_json"

/**
 * Shared Bento card for `SmartWidgetId.CUSTOM_METRIC` on TV & Phone.
 * Renders the saved custom metric (via [CustomMetricWidgetLoader] or [snapshot])
 * and opens [FaserfWidgetStudioSheet] with [WidgetDataBindingFields] on click.
 */
@Composable
internal fun CustomMetricBentoCard(
    snapshot: WidgetSnapshot?,
    isLoading: Boolean,
    german: Boolean,
    isPhone: Boolean,
    customizeBar: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    var titleOverride by remember { mutableStateOf(prefs.getString(K_TITLE, "").orEmpty()) }
    var config by remember {
        mutableStateOf(
            prefs.getString(K_CFG, null)?.let { runCatching { WidgetTileConfigCodec.decode(it) }.getOrNull() }
                ?: WidgetTileConfig(),
        )
    }
    var metricResult by remember { mutableStateOf<CustomMetricResult?>(null) }
    var showEditor by remember { mutableStateOf(false) }

    LaunchedEffect(config.data.customApiUrl, config.data.customApiJsonPath, config.data.customApiLabel, config.data.customApiUnit) {
        metricResult = if (config.data.customApiUrl.startsWith("http")) {
            CustomMetricWidgetLoader.load(context, "bento_custom_metric", config.data)
        } else {
            null
        }
    }

    val title = titleOverride.ifBlank {
        config.data.customApiLabel.ifBlank {
            snapshot?.title?.ifBlank { widgetFallbackTitle(SmartWidgetId.CUSTOM_METRIC, german) }
                ?: widgetFallbackTitle(SmartWidgetId.CUSTOM_METRIC, german)
        }
    }
    val heroValue = metricResult?.value?.takeIf(String::isNotBlank) ?: snapshot?.heroValue.orEmpty()
    val currentMetricError = metricResult?.error
    val subtitle = when {
        !currentMetricError.isNullOrBlank() -> currentMetricError
        config.data.haEntityIds.isNotEmpty() -> if (german) "${config.data.haEntityIds.size} HA-Entitäten" else "${config.data.haEntityIds.size} HA entities"
        else -> snapshot?.subtitle?.ifBlank { widgetFallbackSubtitle(SmartWidgetId.CUSTOM_METRIC, german) }
            ?: widgetFallbackSubtitle(SmartWidgetId.CUSTOM_METRIC, german)
    }
    val accent = snapshot?.let { widgetHealthAccent(it.health) } ?: M3ExpressiveTokens.AccentPrimary

    IntegrationBentoWidgetCard(
        title = title,
        subtitle = subtitle,
        badge = metricResult?.unit?.ifBlank { null } ?: snapshot?.badge?.ifBlank { widgetFallbackBadge(SmartWidgetId.CUSTOM_METRIC, german) } ?: widgetFallbackBadge(SmartWidgetId.CUSTOM_METRIC, german),
        accent = accent,
        icon = widgetIconFor(SmartWidgetId.CUSTOM_METRIC),
        isPhone = isPhone,
        onClick = { showEditor = true },
        heroValue = heroValue,
        metrics = snapshot?.metrics?.map { it.displayText() }.orEmpty(),
        actions = listOf(WidgetActionSpec("edit_custom_metric", if (german) "Bearbeiten" else "Edit", isPrimary = true)),
        onAction = { showEditor = true },
        updatedAtEpochMs = metricResult?.updatedAtEpochMs ?: snapshot?.updatedAtEpochMs ?: 0L,
        isStale = metricResult?.fromCache == true || snapshot?.isStale == true,
        isLoading = isLoading,
        german = german,
        customizeBar = customizeBar,
    )

    if (showEditor) {
        val haEntities = remember(context) {
            runCatching { (context.applicationContext as? FlickApplication)?.ecosystem?.haLiveRepo?.state?.value?.entities.orEmpty() }
                .getOrDefault(emptyList())
        }
        val allWidgets = remember(german) { SmartWidgetId.entries.map { it.name to widgetFallbackTitle(it, german) } }
        FaserfWidgetStudioSheet(
            widgetId = SmartWidgetId.CUSTOM_METRIC.name,
            widgetLabel = widgetFallbackTitle(SmartWidgetId.CUSTOM_METRIC, german),
            initialTitleOverride = titleOverride,
            initialConfig = config,
            globalTheme = GlobalWidgetThemeConfig(),
            availableWidgetIds = allWidgets,
            german = german,
            initialTab = 1,
            onSave = { nextTitle, nextCfg ->
                titleOverride = nextTitle
                config = nextCfg
                prefs.edit()
                    .putString(K_TITLE, nextTitle)
                    .putString(K_CFG, WidgetTileConfigCodec.encode(nextCfg))
                    .apply()
            },
            onDismiss = { showEditor = false },
            dataBindingContent = { data, onDataChange ->
                WidgetDataBindingFields(
                    widgetId = SmartWidgetId.CUSTOM_METRIC.name,
                    data = data,
                    german = german,
                    haEntities = haEntities,
                    onDataChange = onDataChange,
                )
            },
        )
    }
}
