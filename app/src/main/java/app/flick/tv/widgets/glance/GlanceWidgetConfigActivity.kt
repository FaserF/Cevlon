// SPDX-License-Identifier: MIT
package app.flick.tv.widgets.glance

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.lifecycle.lifecycleScope
import app.flick.tv.FlickApplication
import app.flick.tv.home.SmartWidgetId
import app.flick.tv.home.WidgetDataBindingFields
import app.flick.tv.home.widgetFallbackTitle
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.phone.PhoneMonetTheme
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.widgets.WidgetTileConfigCodec
import de.faserf.widgetglance.GlanceWidgetConfigStore
import de.faserf.widgetui.FaserfWidgetStudioSheet
import kotlinx.coroutines.launch

/**
 * Shared Android `android:configure` Activity allowing users to customize any Cevlon system
 * Glance AppWidget (surface style, shape, opacity, density, title, data binding) at placement time.
 */
class GlanceWidgetConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        setResult(RESULT_CANCELED)
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val initialCfg = GlanceWidgetConfigStore.load(this, appWidgetId)
        val initialTitle = GlanceWidgetTitleStore.load(this, appWidgetId)
        val prefs = PhoneLauncherPrefsStore.get(this).current
        val globalTheme = WidgetTileConfigCodec.decodeGlobalTheme(prefs.globalWidgetThemeJson)
        val eco = EcosystemConfigStore.get(this).current
        val haEntities = runCatching {
            (applicationContext as? FlickApplication)?.ecosystem?.haLiveRepo?.state?.value?.entities.orEmpty()
        }.getOrDefault(emptyList())
        val providerName = AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)
            ?.provider?.shortClassName?.substringAfterLast('.').orEmpty()
        val resolvedWidgetId = when {
            providerName.contains("Weather", ignoreCase = true) -> "WEATHER"
            providerName.contains("Dbf", ignoreCase = true) -> "DBF_DEPARTURES"
            providerName.contains("HomeControls", ignoreCase = true) -> "HOME_CONTROLS"
            providerName.contains("LiveUpdates", ignoreCase = true) -> "LIVE_UPDATES"
            providerName.contains("AtAGlance", ignoreCase = true) -> "AT_A_GLANCE"
            else -> providerName.ifBlank { "GLANCE" }
        }

        setContent {
            val german = LocalConfiguration.current.locales.get(0)?.language == "de"
            val widgets = remember(german) { SmartWidgetId.entries.map { it.name to widgetFallbackTitle(it, german) } }
            PhoneMonetTheme(useDynamicColor = eco.dynamicColorEnabled) {
                FaserfWidgetStudioSheet(
                    widgetId = resolvedWidgetId,
                    widgetLabel = providerName.removeSuffix("WidgetReceiver").removePrefix("Cevlon").ifBlank { "Widget" },
                    initialTitleOverride = initialTitle,
                    initialConfig = initialCfg,
                    globalTheme = globalTheme,
                    availableWidgetIds = widgets,
                    german = german,
                    onSave = { nextTitle, cfg ->
                        GlanceWidgetConfigStore.save(this@GlanceWidgetConfigActivity, appWidgetId, cfg)
                        GlanceWidgetTitleStore.save(this@GlanceWidgetConfigActivity, appWidgetId, nextTitle)
                        lifecycleScope.launch {
                            updateCevlonGlanceWidgetById(this@GlanceWidgetConfigActivity, providerName, appWidgetId)
                            val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                            setResult(RESULT_OK, result)
                            finish()
                        }
                    },
                    onDismiss = { finish() },
                    dataBindingContent = { data, onDataChange ->
                        WidgetDataBindingFields(
                            widgetId = resolvedWidgetId,
                            data = data,
                            german = german,
                            haEntities = haEntities,
                            onDataChange = onDataChange,
                        )
                    },
                )
            }
        }
    }
}
