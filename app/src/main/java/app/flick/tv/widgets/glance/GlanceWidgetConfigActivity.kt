// SPDX-License-Identifier: MIT
package app.flick.tv.widgets.glance

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import app.flick.tv.home.SmartWidgetId
import app.flick.tv.home.widgetFallbackTitle
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.phone.PhoneMonetTheme
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.widgets.WidgetTileConfigCodec
import de.faserf.widgetglance.GlanceWidgetConfigStore
import de.faserf.widgetui.FaserfWidgetStudioSheet

/**
 * Shared Android `android:configure` Activity allowing users to customize any Cevlon system
 * Glance AppWidget (surface style, shape, opacity, density, title, data binding) at placement time.
 */
class GlanceWidgetConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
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
        val prefs = PhoneLauncherPrefsStore.get(this).current
        val globalTheme = WidgetTileConfigCodec.decodeGlobalTheme(prefs.globalWidgetThemeJson)
        val eco = EcosystemConfigStore.get(this).current
        val providerName = AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)
            ?.provider?.shortClassName?.substringAfterLast('.').orEmpty()

        setContent {
            val german = LocalConfiguration.current.locales.get(0)?.language == "de"
            val widgets = remember(german) { SmartWidgetId.entries.map { it.name to widgetFallbackTitle(it, german) } }
            PhoneMonetTheme(useDynamicColor = eco.dynamicColorEnabled) {
                FaserfWidgetStudioSheet(
                    widgetId = providerName.ifBlank { "GLANCE" },
                    widgetLabel = providerName.removeSuffix("WidgetReceiver").removePrefix("Cevlon").ifBlank { "Widget" },
                    initialTitleOverride = "",
                    initialConfig = initialCfg,
                    globalTheme = globalTheme,
                    availableWidgetIds = widgets,
                    german = german,
                    onSave = { _, cfg ->
                        GlanceWidgetConfigStore.save(this@GlanceWidgetConfigActivity, appWidgetId, cfg)
                        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                        setResult(RESULT_OK, result)
                        finish()
                    },
                    onDismiss = { finish() },
                )
            }
        }
    }
}
