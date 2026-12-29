// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.pwaengine.InstalledPwa
import de.faserf.pwaengine.PwaHostActivity
import de.faserf.pwaengine.PwaRegistryStore
import java.net.URLEncoder
import androidx.compose.ui.res.stringResource

/** Launches SwitchCraft as a standalone coral-themed authenticated Sub-App container on Android Phone. */
object SwitchCraftPhoneLauncher {
    private const val PWA_ID = "subapp-switchcraft"
    private const val THEME_HEX = "#D64938"
    private const val BG_HEX = "#1A0A08"

    fun buildStartUrl(baseUrl: String, query: String? = null, route: String? = null): String {
        val clean = baseUrl.trim().trimEnd('/')
        val params = buildList {
            add("subapp=switchcraft")
            if (!route.isNullOrBlank()) add("route=${URLEncoder.encode(route, "UTF-8")}")
            if (!query.isNullOrBlank()) add("q=${URLEncoder.encode(query, "UTF-8")}")
        }.joinToString("&")
        return "$clean/?$params"
    }

    fun launchStandalone(
        context: Context,
        ecoCfg: FaserfRuntimeConfig,
        query: String? = null,
        route: String? = null,
    ): Boolean {
        val base = ecoCfg.hermesHubUrl.ifBlank { ecoCfg.mediaHubUrl }.trim().trimEnd('/')
        if (base.isBlank()) return false
        val startUrl = buildStartUrl(base, query = query, route = route)
        val pwa = InstalledPwa(
            id = PWA_ID,
            name = "SwitchCraft",
            shortName = "SwitchCraft",
            startUrl = startUrl,
            scopeUrl = "$base/",
            themeColorHex = THEME_HEX,
            backgroundColorHex = BG_HEX,
            displayMode = "standalone",
            mediaBridgeEnabled = false,
        )
        runCatching {
            PwaRegistryStore.install(context, pwa)
            CookieManager.getInstance().flush()
        }
        val intent = Intent(context, PwaHostActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("${PwaHostActivity.DEEP_LINK_SCHEME}://${PwaHostActivity.DEEP_LINK_HOST}?id=$PWA_ID")
            putExtra(PwaHostActivity.EXTRA_PWA_ID, PWA_ID)
            putExtra(PwaHostActivity.EXTRA_START_URL, startUrl)
            addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }
}

@Composable
fun SwitchCraftPhoneHostScreen(
    context: Context,
    ecoCfg: FaserfRuntimeConfig,
    isTv: Boolean,
    initialQuery: String?,
    initialRoute: String?,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val hubBase = ecoCfg.hermesHubUrl.ifBlank { ecoCfg.mediaHubUrl }.trim()
    LaunchedEffect(hubBase, initialQuery, initialRoute, isTv) {
        if (!isTv && hubBase.isNotBlank()) {
            if (SwitchCraftPhoneLauncher.launchStandalone(context, ecoCfg, initialQuery, initialRoute)) {
                onBack()
            }
        }
    }
    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF1A0A08)) {
        Column(
            modifier = Modifier.fillMaxSize().padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("SwitchCraft", style = MaterialTheme.typography.headlineSmall, color = Color(0xFFFDF2F0)) // i18n-ignore
            Text(
                when {
                    isTv -> "SwitchCraft is available on Android Phone, Windows Desktop, and Web Studio."
                    hubBase.isBlank() -> "Configure a Hub URL in Settings to open the standalone SwitchCraft Studio."
                    else -> "Opening SwitchCraft Packaging Studio…"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFD6B9B5),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (hubBase.isBlank()) {
                    Button(
                        onClick = onOpenSettings,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD64938)),
                    ) { Text(stringResource(R.string.switchcraft_open_settings)) }
                } else if (!isTv) {
                    Button(
                        onClick = { SwitchCraftPhoneLauncher.launchStandalone(context, ecoCfg, initialQuery, initialRoute) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD64938)),
                    ) { Text(stringResource(R.string.switchcraft_open_studio)) }
                }
                OutlinedButton(onClick = onBack) { Text(stringResource(R.string.ui_back)) }
            }
        }
    }
}
