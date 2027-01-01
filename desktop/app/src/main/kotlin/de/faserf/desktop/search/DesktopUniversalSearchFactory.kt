// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.search

import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.state.buildAuthenticatedStreamUrl
import de.faserf.desktop.ui.DesktopRoutinePresets
import de.faserf.search.CusmSearchScorer
import de.faserf.search.InAppDeepSearchProvider
import de.faserf.search.InstantAnswersProvider
import de.faserf.search.MediaSearchIntelligence
import de.faserf.search.ParsedSearchQuery
import de.faserf.search.SearchPluginExtension
import de.faserf.search.SearchPluginRegistry
import de.faserf.search.SearchResultKind
import de.faserf.search.SearchScope
import de.faserf.search.SmartCalculatorAndConverter
import de.faserf.search.UniversalSearchEngine
import de.faserf.search.UniversalSearchEngineConfig
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchPersonalizer
import de.faserf.search.UniversalSearchProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.io.File
import java.net.URI

/**
 * Unified Desktop (`Ctrl+K`) Universal Search engine backed by `repo-template`
 * `de.faserf:universal-search-engine`:
 * - Strict 4-char / 280ms debounce for external queries (2-char / 200ms on explicit `/cmd`)
 * - Cusm bilingual DE/EN synonym & typo-tolerant scoring
 * - Media ranking (Movies/Series above Episodes) + clean subtitle dedupe
 * - Persistent personalizer stored at `~/.config/cevlon/search_personalizer.json`
 */
object DesktopUniversalSearchFactory {
    private fun personalizerFile(): File {
        val base = System.getProperty("user.home").orEmpty().ifBlank { "." }
        return File(base, ".config/cevlon/search_personalizer.json")
    }

    fun loadPersonalizer(file: File = personalizerFile()): UniversalSearchPersonalizer {
        val p = UniversalSearchPersonalizer(
            onPersist = { json ->
                runCatching {
                    file.parentFile?.mkdirs()
                    val tmp = File(file.parentFile, "${file.name}.tmp")
                    tmp.writeText(json, Charsets.UTF_8)
                    if (!tmp.renameTo(file)) {
                        file.writeText(json, Charsets.UTF_8)
                        tmp.delete()
                    }
                }
            },
        )
        runCatching { if (file.isFile) p.importJson(file.readText(Charsets.UTF_8)) }
        return p
    }

    fun build(
        controller: DesktopAppController,
        personalizer: UniversalSearchPersonalizer,
        onDismiss: () -> Unit,
        syncScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    ): UniversalSearchEngine {
        val navProvider = object : UniversalSearchProvider {
            override val id = "desktop_nav_and_routines"
            override val scope = SearchScope.APPS
            override val isAsync = false
            override val supportsEmptyExplicitCommand = true

            override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
                val q = query.cleanQuery.trim()
                val routes = listOf(
                    Triple("Agents Super-Hub", "Fleet, Paseo/Jules Coding & Agora Kanban", DesktopRoute.AGENTS),
                    Triple("Memory & OpenWiki", "Hybrid RAG notes, OpenWiki & action receipts", DesktopRoute.HUB),
                    Triple("Finance & Beleg-OCR", "Net worth, tax classifier & trading alerts", DesktopRoute.HUB),
                    Triple("Integrations", "Configured connectors: Tailscale, DBF, Paperless, OpenWrt", DesktopRoute.HUB),
                    Triple("OmniDesk", "Keyboard, GPU Ambilight & Desk Glow", DesktopRoute.OMNIDESK),
                    Triple("Plugin Store", "Official & community plugins", DesktopRoute.STORE),
                    Triple("Live TV & Cinema", "Jellyfin, Emby & Live TV", DesktopRoute.CINEMA),
                    Triple("Music Hub", "Music library & playback", DesktopRoute.MUSIC),
                    Triple("Settings", "Desktop preferences & sync", DesktopRoute.SETTINGS),
                )
                val out = mutableListOf<UniversalSearchItem>()
                for ((title, sub, route) in routes) {
                    val score = if (q.isEmpty() && query.isExplicitCommand) 72.0 else CusmSearchScorer.scoreNormalized(q, title, sub)
                    if (score <= 0.0) continue
                    out += UniversalSearchItem(
                        id = "desk:route:$title",
                        kind = SearchResultKind.APP,
                        scope = SearchScope.APPS,
                        title = title,
                        subtitle = sub,
                        iconKey = "apps",
                        baseScore = score,
                        onPrimaryAction = { controller.navigate(route); onDismiss() },
                    )
                }
                DesktopRoutinePresets.all().forEach { rule ->
                    val score = if (q.isEmpty() && query.isExplicitCommand) 66.0 else CusmSearchScorer.scoreNormalized(q, rule.name, rule.description)
                    if (score <= 0.0) return@forEach
                    out += UniversalSearchItem(
                        id = "desk:routine:${rule.name}",
                        kind = SearchResultKind.SYSTEM_ACTION,
                        scope = SearchScope.SYSTEM,
                        title = rule.name,
                        subtitle = rule.description,
                        badge = "ROUTINE",
                        iconKey = "settings",
                        baseScore = score * 0.92,
                        onPrimaryAction = { controller.navigate(DesktopRoute.ROUTINES); onDismiss() },
                    )
                }
                if (controller.pluginHost.isPluginActive("switchcraft")) {
                    val hint = q.removePrefix("/winget").removePrefix("/sc").trim()
                    val scScore = if (q.startsWith("/sc") || q.startsWith("/winget")) 118.0 else CusmSearchScorer.scoreNormalized(q, "SwitchCraft Packaging Studio", "package intune winget")
                    if (scScore > 0.0) {
                        out += UniversalSearchItem(
                            id = "desk:switchcraft",
                            kind = SearchResultKind.INTEGRATED_APP,
                            scope = SearchScope.INTEGRATIONS,
                            title = "SwitchCraft Packaging Studio",
                            subtitle = if (hint.isNotBlank()) "Package '$hint' or inspect installer" else "Local Companion & Cloud Studio",
                            badge = "AKTIV",
                            iconKey = "integrations",
                            baseScore = scScore,
                            onPrimaryAction = {
                                if (hint.isNotBlank()) controller.switchCraft.wingetList(hint)
                                controller.navigate(DesktopRoute.SWITCHCRAFT)
                                onDismiss()
                            },
                        )
                    }
                }
                return out
            }
        }

        val calcProvider = object : UniversalSearchProvider {
            override val id = "desktop_calc"
            override val scope = SearchScope.SYSTEM
            override val isAsync = false
            override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
                val q = query.cleanQuery.trim()
                if (q.isEmpty()) return emptyList()
                val calc = SmartCalculatorAndConverter.evaluate(q) ?: return emptyList()
                return listOf(
                    UniversalSearchItem(
                        id = "calc:${calc.expression}",
                        kind = SearchResultKind.CALCULATOR_CONVERTER,
                        scope = SearchScope.SYSTEM,
                        title = "= ${calc.formattedValue}",
                        subtitle = calc.subtitle,
                        badge = "CALC",
                        iconKey = "calc",
                        baseScore = 132.0,
                    ),
                )
            }
        }

        val cachedMediaProvider = object : UniversalSearchProvider {
            override val id = "desktop_cached_media"
            override val scope = SearchScope.MEDIA
            override val isAsync = false
            override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
                val q = query.cleanQuery.trim()
                if (q.length < 2) return emptyList()
                val st = controller.state.value
                val vidSt = controller.videoController.state.value
                val out = mutableListOf<UniversalSearchItem>()
                st.cinemaItems.forEachIndexed { idx, item ->
                    val score = MediaSearchIntelligence.rankMediaHitScore(q, item.name, mediaType = item.type, isExplicitCommand = query.isExplicitCommand, index = idx)
                    if (score <= 32.0) return@forEachIndexed
                    val badge = MediaSearchIntelligence.mediaBadge(item.type, isSeerr = false, isLiveTv = false, german = false)
                    val sub = MediaSearchIntelligence.formatCleanMediaSubtitle("Cinema", badge, mediaType = item.type, year = item.productionYear, german = false)
                    out += UniversalSearchItem(
                        id = "desk:cinema:${item.id}",
                        kind = SearchResultKind.MEDIA_ITEM,
                        scope = SearchScope.MEDIA,
                        title = item.name,
                        subtitle = sub,
                        badge = badge,
                        iconKey = "media",
                        baseScore = score,
                        onPrimaryAction = {
                            val srv = st.vault.servers.firstOrNull { it.id == item.serverId } ?: st.vault.activeServer
                            if (srv != null) controller.playVideo(item.name, buildAuthenticatedStreamUrl(srv, item.id), tokenHeader = srv.token, mediaItemId = item.id)
                            onDismiss()
                        },
                    )
                }
                (vidSt.searchResults + vidSt.feedItems).distinctBy { it.videoId }.forEach { vid ->
                    val sc = CusmSearchScorer.scoreNormalized(q, vid.title, vid.channelName)
                    if (sc <= 0.0) return@forEach
                    out += UniversalSearchItem(
                        id = "desk:video:${vid.videoId}",
                        kind = SearchResultKind.MEDIA_ITEM,
                        scope = SearchScope.MEDIA,
                        title = vid.title,
                        subtitle = vid.channelName,
                        badge = "VIDEO",
                        iconKey = "media",
                        baseScore = sc * 0.9,
                        onPrimaryAction = { controller.videoController.playItem(vid); onDismiss() },
                    )
                }
                return out.sortedByDescending { it.baseScore }.take(8)
            }
        }

        val cachedMusicProvider = object : UniversalSearchProvider {
            override val id = "desktop_cached_music"
            override val scope = SearchScope.MUSIC
            override val isAsync = false
            override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
                val q = query.cleanQuery.trim()
                if (q.length < 2) return emptyList()
                return controller.state.value.musicTracks.mapNotNull { trk ->
                    val sc = CusmSearchScorer.scoreNormalized(q, trk.title, trk.artist)
                    if (sc <= 0.0) return@mapNotNull null
                    UniversalSearchItem(
                        id = "desk:music:${trk.id}",
                        kind = SearchResultKind.MUSIC_TRACK,
                        scope = SearchScope.MUSIC,
                        title = trk.title,
                        subtitle = "${trk.artist} · ${trk.provider.label}",
                        badge = "PLAY",
                        iconKey = "music",
                        baseScore = sc,
                        onPrimaryAction = { controller.playMusicTrack(trk); onDismiss() },
                    )
                }.sortedByDescending { it.baseScore }.take(6)
            }
        }

        val liveMediaTrigger = object : UniversalSearchProvider {
            override val id = "desktop_live_media_trigger"
            override val scope = SearchScope.MEDIA
            override val isAsync = true
            override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
                val q = query.cleanQuery.trim()
                controller.searchMusic(q)
                controller.videoController.search(q)
                return emptyList()
            }
        }

        val syncAdapter = DesktopSearchPersonalizationSync(
            serverUrlProvider = { controller.state.value.vault.activeServer?.baseUrls?.firstOrNull().orEmpty() },
            authTokenProvider = { controller.state.value.vault.activeServer?.token.orEmpty() },
            scope = syncScope,
        )
        personalizer.syncAdapter = syncAdapter
        syncScope.launch { runCatching { personalizer.syncFromRemote() } }

        val openUrl: (String) -> Unit = { url ->
            runCatching { if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI(url)) }
            onDismiss()
        }
        val registry = SearchPluginRegistry()
        val instantProvider = InstantAnswersProvider(german = false, onOpenUrl = openUrl)
        val localSyncInstant = object : UniversalSearchProvider {
            override val id = "desktop_instant_local"
            override val scope = SearchScope.SYSTEM
            override val isAsync = false
            override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> =
                listOfNotNull(instantProvider.tryLocalInstantAnswer(query.cleanQuery))
        }
        registry.register(
            SearchPluginExtension(
                pluginSlug = "search-source-google",
                displayName = "Google & In-App Search",
                priority = 85,
                providers = listOf(
                    InAppDeepSearchProvider(
                        german = false,
                        onLaunchDeepSearch = { _, url -> openUrl(url) },
                        extraTargetsProvider = { registry.activeDeepSearchTargets() },
                    ),
                ),
            ),
        )
        registry.register(
            SearchPluginExtension(
                pluginSlug = "search-source-instant-answers",
                displayName = "Instant Answers",
                priority = 95,
                supportsInstantAnswers = true,
                providers = listOf(instantProvider),
            ),
        )
        registry.register(
            SearchPluginExtension(
                pluginSlug = "search-source-local-files",
                displayName = "Local Files & OS Settings",
                priority = 80,
                providers = listOf(DesktopFilesAndSettingsProvider()),
            ),
        )

        return UniversalSearchEngine(
            providers = listOf(navProvider, calcProvider, localSyncInstant, cachedMediaProvider, cachedMusicProvider, liveMediaTrigger),
            personalizer = personalizer,
            germanLabels = false,
            config = UniversalSearchEngineConfig(
                externalMinQueryLength = 4,
                externalDebounceMs = 280L,
                explicitExternalMinQueryLength = 2,
                explicitExternalDebounceMs = 200L,
                appOnlyMaxQueryLength = 2,
                maxVisibleSections = 4,
                defaultSectionCap = 4,
                appsSectionCap = 8,
            ),
            zeroQueryAppsProvider = {
                listOf(
                    Triple("Agents Super-Hub", "Fleet & Kanban", DesktopRoute.AGENTS),
                    Triple("Live TV & Cinema", "Jellyfin & Live TV", DesktopRoute.CINEMA),
                    Triple("Music Hub", "Music & Playback", DesktopRoute.MUSIC),
                    Triple("Memory & OpenWiki", "Notes & RAG", DesktopRoute.HUB),
                    Triple("OmniDesk", "Hardware & Glow", DesktopRoute.OMNIDESK),
                    Triple("Settings", "Preferences", DesktopRoute.SETTINGS),
                ).map { (title, sub, route) ->
                    UniversalSearchItem(
                        id = "desk:route:$title",
                        kind = SearchResultKind.APP,
                        scope = SearchScope.APPS,
                        title = title,
                        subtitle = sub,
                        iconKey = "apps",
                        baseScore = 50.0,
                        onPrimaryAction = { controller.navigate(route); onDismiss() },
                    )
                }
            },
            pluginRegistry = registry,
        )
    }
}
