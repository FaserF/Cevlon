// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.search

import de.faserf.search.CusmSearchScorer
import de.faserf.search.ParsedSearchQuery
import de.faserf.search.SearchResultKind
import de.faserf.search.SearchScope
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File
import java.util.Locale

/**
 * Bounded local files (`~/Downloads`, `~/Documents`, `~/Desktop`) and OS System Settings
 * search provider for Desktop (`SearchScope.FILES` + `SearchScope.SETTINGS`).
 */
class DesktopFilesAndSettingsProvider(
    private val maxDepth: Int = 2,
    private val maxFilesScanned: Int = 400,
) : UniversalSearchProvider {
    override val id: String = "desktop_files_and_settings"
    override val scope: SearchScope = SearchScope.FILES
    override val isAsync: Boolean = false

    private val isWindows = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT).contains("win")

    private data class OsSetting(val id: String, val title: String, val keywords: String, val winUri: String, val linuxCmd: List<String>)

    private val settings = listOf(
        OsSetting("wifi", "Wi-Fi & Network Settings", "wifi wlan network ethernet internet", "ms-settings:network-wifi", listOf("gnome-control-center", "wifi")),
        OsSetting("bluetooth", "Bluetooth Settings", "bluetooth headphones pair", "ms-settings:bluetooth", listOf("gnome-control-center", "bluetooth")),
        OsSetting("display", "Display & Brightness", "display screen resolution monitor brightness", "ms-settings:display", listOf("gnome-control-center", "display")),
        OsSetting("sound", "Sound & Output", "sound audio volume speaker mic", "ms-settings:sound", listOf("gnome-control-center", "sound")),
        OsSetting("storage", "Storage & Disk", "storage disk space cleanup", "ms-settings:storagesense", listOf("baobab")),
        OsSetting("power", "Power & Battery", "battery power sleep energy", "ms-settings:powersleep", listOf("gnome-control-center", "power")),
        OsSetting("apps", "Installed Apps", "apps uninstall programs", "ms-settings:appsfeatures", listOf("gnome-control-center", "applications")),
    )

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> = withContext(Dispatchers.IO) {
        val q = query.cleanQuery.trim()
        if (q.length < 3 && !query.isExplicitCommand) return@withContext emptyList()
        val files = if (query.scope == SearchScope.ALL || query.scope == SearchScope.FILES) searchLocalFiles(q) else emptyList()
        val osItems = if (query.scope == SearchScope.ALL || query.scope == SearchScope.SETTINGS) searchOsSettings(q) else emptyList()
        files + osItems
    }

    private fun searchLocalFiles(query: String): List<UniversalSearchItem> {
        val home = System.getProperty("user.home").orEmpty().takeIf { it.isNotBlank() } ?: return emptyList()
        val roots = listOf("Downloads", "Documents", "Desktop").map { File(home, it) }.filter { it.isDirectory }
        val ql = query.lowercase(Locale.ROOT)
        var scanned = 0
        val out = mutableListOf<UniversalSearchItem>()
        for (root in roots) {
            if (scanned >= maxFilesScanned || out.size >= 8) break
            root.walkTopDown()
                .maxDepth(maxDepth)
                .onEnter { !it.name.startsWith('.') }
                .forEach { file ->
                    if (scanned >= maxFilesScanned || out.size >= 8) return@forEach
                    if (!file.isFile || file.name.startsWith('.')) return@forEach
                    scanned++
                    if (ql.isNotEmpty() && !file.name.lowercase(Locale.ROOT).contains(ql)) return@forEach
                    val score = if (ql.isEmpty()) 48.0 else CusmSearchScorer.scoreNormalized(query, file.name, file.parentFile?.name.orEmpty())
                    if (score <= 0.0) return@forEach
                    val sizeKb = (file.length() / 1024L).coerceAtLeast(1L)
                    out += UniversalSearchItem(
                        id = "dfile:${file.absolutePath}",
                        kind = SearchResultKind.LOCAL_FILE,
                        scope = SearchScope.FILES,
                        title = file.name,
                        subtitle = "${root.name} · $sizeKb KB",
                        badge = "FILE",
                        iconKey = if (file.extension.equals("pdf", ignoreCase = true)) "pdf" else "document",
                        baseScore = maxOf(50.0, score * 0.85),
                        onPrimaryAction = {
                            runCatching { if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(file) }
                        },
                    )
                }
        }
        return out.sortedByDescending { it.baseScore }.take(6)
    }

    private fun searchOsSettings(query: String): List<UniversalSearchItem> {
        return settings.mapNotNull { entry ->
            val score = if (query.isEmpty()) 45.0 else CusmSearchScorer.scoreNormalized(query, entry.title, entry.keywords)
            if (score <= 0.0) return@mapNotNull null
            UniversalSearchItem(
                id = "dos_set:${entry.id}",
                kind = SearchResultKind.SYSTEM_SETTING,
                scope = SearchScope.SETTINGS,
                title = entry.title,
                subtitle = if (isWindows) "Windows Settings" else "System Settings",
                badge = "OS",
                iconKey = "settings",
                baseScore = score * 0.85,
                onPrimaryAction = {
                    runCatching {
                        if (isWindows) {
                            ProcessBuilder("cmd", "/c", "start", "", entry.winUri).start()
                        } else {
                            ProcessBuilder(entry.linuxCmd).start()
                        }
                    }
                },
            )
        }.sortedByDescending { it.baseScore }.take(4)
    }
}
