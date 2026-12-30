// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.search

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import app.flick.tv.phone.PhoneContactMatch
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.phone.PhoneSearchIndex
import app.flick.tv.phone.PhoneShortcutMatch
import app.flick.tv.phone.search.PhoneAppsSearchProvider
import app.flick.tv.phone.search.PhoneFilesAndCalendarSearchProvider
import app.flick.tv.phone.search.PhoneFinanceSearchProvider
import app.flick.tv.phone.search.PhoneGoogleSearchProvider
import app.flick.tv.phone.search.PhoneInlineAiSearchProvider
import app.flick.tv.phone.search.PhoneLauncherSettingsSearchProvider
import app.flick.tv.phone.search.PhoneMediaSearchProvider
import app.flick.tv.phone.search.PhoneMusicSearchProvider
import app.flick.tv.phone.search.PhonePaperlessSearchProvider
import app.flick.tv.phone.search.PhonePeopleAndShortcutsProvider
import app.flick.tv.phone.search.PhoneSmartHomeSearchProvider
import app.flick.tv.phone.search.PhoneStoreSearchProvider
import app.flick.tv.phone.search.PhoneSystemAndCalcSearchProvider
import app.flick.tv.phone.search.PhoneSystemSettingsSearchProvider
import app.flick.tv.phone.search.PhoneVirtualAndroidSearchProvider
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.ecosystem.ha.HaLiveStateRepository
import de.faserf.plugin.PluginSearchHit
import de.faserf.search.ConfiguredIntegrationsSearchProvider
import de.faserf.search.HermesEcosystemSearchProvider
import de.faserf.search.HermesSearchPersonalizationSync
import de.faserf.search.InAppDeepSearchProvider
import de.faserf.search.InstantAnswersProvider
import de.faserf.search.ScrumBoardSearchProvider
import de.faserf.search.SearchPluginExtension
import de.faserf.search.SearchPluginRegistry
import de.faserf.search.SearchResultKind
import de.faserf.search.SearchScope
import de.faserf.search.UniversalSearchEngine
import de.faserf.search.UniversalSearchEngineConfig
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchPersonalizer
import de.faserf.search.UserContextMode
import kotlinx.coroutines.CoroutineScope
import java.util.Locale

/**
 * Shared modular Universal Search engine factory for both Android Phone and Android TV.
 * Single Source of Truth powering instant Apps, Smart Home, Launcher Settings,
 * System/Calculator, Finance, Paperless Docs, Music, Media (Jellyfin/Seerr/Video),
 * Play Store + Fleet catalog, Google shortcuts, and explicit Inline AI.
 */
object LauncherUniversalSearchFactory {
    fun build(
        context: Context,
        scope: CoroutineScope,
        ecosystem: FaserfEcosystemHost?,
        prefsStore: PhoneLauncherPrefsStore,
        ecoCfgProvider: () -> FaserfRuntimeConfig,
        personalizer: UniversalSearchPersonalizer,
        appsProvider: () -> List<AppEntry>,
        excludedProvider: () -> Set<String> = { emptySet() },
        indexProvider: () -> PhoneSearchIndex = { PhoneSearchIndex(emptyList()) },
        appSearchHitsProvider: () -> Set<String> = { emptySet() },
        contactsProvider: () -> List<PhoneContactMatch> = { emptyList() },
        shortcutsProvider: () -> List<PhoneShortcutMatch> = { emptyList() },
        pluginHitsProvider: () -> List<PluginSearchHit> = { emptyList() },
        haEntitiesProvider: () -> List<HaLiveEntity>,
        onLaunchApp: (AppEntry) -> Unit,
        onOpenCinemaItem: (String) -> Unit,
        onOpenMusicHub: () -> Unit,
        onOpenPluginHit: ((PluginSearchHit) -> Unit)? = null,
        onClose: () -> Unit,
    ): UniversalSearchEngine {
        val german = (context.resources.configuration.locales.get(0) ?: Locale.ENGLISH).language.startsWith("de")
        val haRepo = ecosystem?.haLiveRepo ?: HaLiveStateRepository()
        val providers = listOfNotNull(
            PhoneAppsSearchProvider(
                appsProvider = appsProvider,
                excludedProvider = excludedProvider,
                indexProvider = indexProvider,
                appSearchHitsProvider = appSearchHitsProvider,
                workProfileModeProvider = { prefsStore.state.value.workProfileMode },
                german = german,
                onLaunchApp = onLaunchApp,
            ),
            PhoneSmartHomeSearchProvider(
                haLiveRepo = haRepo,
                coroutineScope = scope,
                entitiesSnapshot = haEntitiesProvider,
                excludedPatternsProvider = {
                    val t = ecosystem?.tuning?.current
                    if (t == null) emptySet()
                    else app.flick.tv.home.HaEntityFilter.parseCsv(t.haHiddenEntities) +
                        app.flick.tv.home.HaEntityFilter.parseCsv(t.haExcludedPatterns)
                },
                showHiddenProvider = { ecosystem?.tuning?.current?.haShowHidden == true },
            ),
            ecosystem?.let { eco ->
                PhoneLauncherSettingsSearchProvider(
                    context = context,
                    prefsStore = prefsStore,
                    configStore = eco.configStore,
                    ecosystem = eco,
                    onCloseDrawer = onClose,
                )
            },
            PhoneSystemAndCalcSearchProvider(
                context = context,
                onCloseDrawer = onClose,
                onCopyText = { value ->
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("SearchResult", value))
                    Toast.makeText(context, context.getString(R.string.search_copied_value, value), Toast.LENGTH_SHORT).show()
                },
            ),
            PhonePeopleAndShortcutsProvider(
                context = context,
                contactsProvider = contactsProvider,
                shortcutsProvider = shortcutsProvider,
                pluginHitsProvider = pluginHitsProvider,
                onCloseDrawer = onClose,
                onOpenPluginHit = onOpenPluginHit,
            ),
            PhoneFinanceSearchProvider(
                cfgProvider = ecoCfgProvider,
                enabledProvider = { prefsStore.state.value.liveSearchFinance },
                ecosystem = ecosystem,
                onCloseDrawer = onClose,
            ),
            PhoneVirtualAndroidSearchProvider(
                cfgProvider = ecoCfgProvider,
                ecosystem = ecosystem,
                onCloseDrawer = onClose,
            ),
            PhonePaperlessSearchProvider(
                context = context,
                cfgProvider = ecoCfgProvider,
                enabledProvider = { prefsStore.state.value.liveSearchPaperless },
                onCloseDrawer = onClose,
            ),
            PhoneMusicSearchProvider(
                context = context,
                ecosystem = ecosystem,
                enabledProvider = { prefsStore.state.value.liveSearchMedia },
                onCloseDrawer = onClose,
                onOpenMusicHub = onOpenMusicHub,
            ),
            PhoneMediaSearchProvider(
                ecosystem = ecosystem,
                enabledProvider = { prefsStore.state.value.liveSearchMedia },
                onCloseDrawer = onClose,
                onOpenCinemaItem = onOpenCinemaItem,
            ),
            PhoneStoreSearchProvider(
                context = context,
                enabledProvider = { prefsStore.state.value.liveSearchStore },
                onCloseDrawer = onClose,
            ),
            PhoneGoogleSearchProvider(
                context = context,
                enabledProvider = { prefsStore.state.value.liveSearchGoogle },
                onCloseDrawer = onClose,
            ),
            PhoneInlineAiSearchProvider(
                context = context,
                cfgProvider = ecoCfgProvider,
                enabledProvider = { prefsStore.state.value.liveSearchInlineAi },
            ),
            ScrumBoardSearchProvider(
                clientProvider = { ecosystem?.hermesDomainClient },
                enabledProvider = { ecoCfgProvider().hermesUrl.isNotBlank() },
                germanLabels = german,
                onOpenTask = { onClose(); ecosystem?.openOverlay(app.flick.tv.EcosystemOverlay.HermesAgent) },
            ),
            HermesEcosystemSearchProvider(
                clientProvider = { ecosystem?.hermesDomainClient },
                enabledProvider = { ecoCfgProvider().hermesUrl.isNotBlank() },
                onOpenDeepLink = { uri ->
                    onClose()
                    if (ecosystem != null) app.flick.tv.dispatchPluginDeepLink(context, ecosystem, uri)
                },
            ),
            ConfiguredIntegrationsSearchProvider(
                registryProvider = {
                    val cfg = ecoCfgProvider()
                    val configs = buildMap {
                        put(de.faserf.integration.IntegrationId.TAILSCALE, de.faserf.integration.IntegrationEndpointConfig(cfg.tailscaleApiUrl, cfg.tailscaleApiKey))
                        put(de.faserf.integration.IntegrationId.SHIELD_DNS, de.faserf.integration.IntegrationEndpointConfig(cfg.shieldDnsUrl, cfg.shieldDnsToken))
                        put(de.faserf.integration.IntegrationId.AEGIS_BOT, de.faserf.integration.IntegrationEndpointConfig(cfg.aegisBotUrl, cfg.aegisBotToken))
                        put(de.faserf.integration.IntegrationId.PAPERLESS_NGX, de.faserf.integration.IntegrationEndpointConfig(cfg.paperlessUrl, cfg.paperlessToken))
                        put(de.faserf.integration.IntegrationId.SEERR, de.faserf.integration.IntegrationEndpointConfig(cfg.seerrUrl, cfg.seerrApiKey))
                        put(de.faserf.integration.IntegrationId.JELLYFIN, de.faserf.integration.IntegrationEndpointConfig(cfg.jellyfinUrl, cfg.jellyfinApiKey))
                        put(de.faserf.integration.IntegrationId.DBF, de.faserf.integration.IntegrationEndpointConfig(cfg.dbfBaseUrl.ifBlank { cfg.bahnvorhersageBaseUrl }))
                        put(de.faserf.integration.IntegrationId.VIRTUAL_ANDROID, de.faserf.integration.IntegrationEndpointConfig(cfg.virtualAndroidUrl, cfg.virtualAndroidApiToken))
                    }
                    de.faserf.integration.UnifiedIntegrationsFactory.buildRegistry(
                        configs = configs,
                        haBridge = de.faserf.integration.HaPanelAuthBridge({ cfg.haUrl }, { cfg.haToken }),
                        availableHaDomains = haEntitiesProvider().mapTo(HashSet()) { it.domain },
                    )
                },
                onOpenDeepLink = { uri ->
                    onClose()
                    if (ecosystem != null) app.flick.tv.dispatchPluginDeepLink(context, ecosystem, uri)
                },
            ),
        )
        if (ecosystem != null) {
            personalizer.syncAdapter = HermesSearchPersonalizationSync(
                clientProvider = { ecosystem.hermesDomainClient },
                scope = scope,
            )
        }
        val contextCoord = app.flick.tv.phone.search.PhoneContextAndAssistCoordinator(context, scope, ecoCfgProvider)
        val registry = SearchPluginRegistry()
        val copyFn: (String) -> Unit = { value ->
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("SearchResult", value))
            Toast.makeText(context, context.getString(R.string.search_copied_value, value), Toast.LENGTH_SHORT).show()
        }
        val openUrlFn: (String) -> Unit = { url ->
            onClose()
            runCatching {
                context.startActivity(
                    android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
        val installedPkgsProvider: () -> Set<String> = {
            appsProvider().mapTo(HashSet()) { it.packageName }
        }
        registry.register(
            SearchPluginExtension(
                pluginSlug = "search-source-google",
                displayName = "Google & In-App Search",
                priority = 85,
                providers = listOf(
                    InAppDeepSearchProvider(
                        german = german,
                        installedPackagesProvider = installedPkgsProvider,
                        onLaunchDeepSearch = { target, url ->
                            onClose()
                            val launched = runCatching {
                                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                if (target.androidPackage.isNotBlank() && target.androidPackage in installedPkgsProvider()) {
                                    intent.setPackage(target.androidPackage)
                                }
                                context.startActivity(intent)
                                true
                            }.getOrDefault(false)
                            if (!launched) openUrlFn(url)
                        },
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
                providers = listOf(
                    InstantAnswersProvider(
                        german = german,
                        onCopyText = copyFn,
                        onOpenUrl = openUrlFn,
                    ),
                ),
            ),
        )
        registry.register(
            SearchPluginExtension(
                pluginSlug = "search-source-local-files",
                displayName = "Files, Calendar & OS Settings",
                priority = 80,
                providers = listOf(
                    PhoneFilesAndCalendarSearchProvider(context = context, german = german),
                    PhoneSystemSettingsSearchProvider(context = context, german = german),
                ),
            ),
        )
        val localInstantProvider = InstantAnswersProvider(german = german, onCopyText = copyFn, onOpenUrl = openUrlFn)
        val localSyncInstant = object : de.faserf.search.UniversalSearchProvider {
            override val id: String = "instant_answers_local"
            override val scope: SearchScope = SearchScope.SYSTEM
            override val isAsync: Boolean = false
            override suspend fun search(query: de.faserf.search.ParsedSearchQuery): List<UniversalSearchItem> =
                listOfNotNull(localInstantProvider.tryLocalInstantAnswer(query.cleanQuery))
        }
        return UniversalSearchEngine(
            providers = providers + localSyncInstant,
            personalizer = personalizer,
            germanLabels = german,
            contextModeProvider = { contextCoord.detectCurrentContext(haEntitiesProvider()) },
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
                appsProvider()
                    .filter { it.packageName !in excludedProvider() }
                    .map { entry ->
                        UniversalSearchItem(
                            id = "app:${entry.packageName}",
                            kind = SearchResultKind.APP,
                            scope = SearchScope.APPS,
                            title = entry.name,
                            baseScore = 50.0,
                            payload = entry,
                            onPrimaryAction = { onLaunchApp(entry) },
                        )
                    }
            },
            pluginRegistry = registry,
        )
    }

    fun loadPersonalizer(context: Context): UniversalSearchPersonalizer {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val p = UniversalSearchPersonalizer(
            onPersist = { json -> prefs.edit().putString(KEY_JSON, json).apply() },
        )
        prefs.getString(KEY_JSON, null)?.let { p.importJson(it) }
        return p
    }

    private const val PREFS = "universal_search_personalizer_v1"
    private const val KEY_JSON = "state_json"
}
