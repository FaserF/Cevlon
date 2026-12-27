// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.desktop.linux.LinuxCatalogApp
import de.faserf.desktop.linux.LinuxTvRuntime
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.ui.DesktopStoreHubView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class TvStoreTab(val label: String) {
    PLUGINS_AND_PWA("Plugins & PWAs"),
    FLATPAK("Flathub Apps"),
    APT("APT Packages"),
}

/**
 * Unified 10-ft TV App Store combining:
 * 1. All 58 Cevlon Plugins + Generic PWA Host
 * 2. Full Flathub Flatpak catalog (Moonlight, Kodi, RetroArch, Steam, search)
 * 3. Full Debian APT catalog (on Linux TV OS)
 */
@Composable
fun TvStoreScreen(
    controller: DesktopAppController,
    linuxRuntime: LinuxTvRuntime?,
    language: String,
    accentColor: Color,
) {
    var activeTab by remember { mutableStateOf(TvStoreTab.PLUGINS_AND_PWA) }
    var searchQuery by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<LinuxCatalogApp>>(emptyList()) }
    var statusText by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            TvStoreTab.entries.filter { linuxRuntime != null || it == TvStoreTab.PLUGINS_AND_PWA }.forEach { tab ->
                TvActionPill(
                    label = tab.label,
                    primary = activeTab == tab,
                    accent = accentColor,
                ) {
                    activeTab = tab
                    statusText = ""
                    if (tab == TvStoreTab.FLATPAK && linuxRuntime != null) {
                        results = linuxRuntime.appCatalog.curatedTvFlatpaks()
                    } else if (tab == TvStoreTab.APT) {
                        results = emptyList()
                    }
                }
            }
            if (statusText.isNotBlank()) {
                Spacer(Modifier.weight(1f))
                Text(statusText, color = Color(0xFF34D399), fontSize = 13.sp)
            }
        }

        when (activeTab) {
            TvStoreTab.PLUGINS_AND_PWA -> DesktopStoreHubView(controller = controller)
            TvStoreTab.FLATPAK, TvStoreTab.APT -> {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        label = { Text(if (language == "de") "App suchen..." else "Search apps...") },
                        modifier = Modifier.weight(1f),
                    )
                    TvActionPill(label = if (language == "de") "Suchen" else "Search", primary = true, accent = accentColor) {
                        scope.launch(Dispatchers.IO) {
                            val list = if (activeTab == TvStoreTab.FLATPAK) {
                                linuxRuntime?.appCatalog?.searchFlatpak(searchQuery).orEmpty()
                            } else {
                                linuxRuntime?.appCatalog?.searchApt(searchQuery).orEmpty()
                            }
                            withContext(Dispatchers.Main) { results = list }
                        }
                    }
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
                    items(results, key = { it.id }) { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                                .padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                Text(app.summary, color = Color.White.copy(alpha = 0.68f), fontSize = 13.sp, maxLines = 1)
                            }
                            TvActionPill(label = "Install", primary = true, accent = accentColor) {
                                scope.launch(Dispatchers.IO) {
                                    statusText = "Installing ${app.name}..."
                                    val res = linuxRuntime?.appCatalog?.installApp(app)
                                    statusText = if (res?.exitCode == 0) "Installed ${app.name}" else "Failed: ${res?.stderr.orEmpty()}"
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
